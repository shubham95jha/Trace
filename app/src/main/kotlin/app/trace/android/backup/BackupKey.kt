package app.trace.android.backup

import app.trace.android.backup.BackupException.Reason
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.text.Normalizer
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The backup key: an RSA key pair whose private half is locked with your
 * backup password. See docs/design/backup.md for the whole picture.
 *
 *  - The PUBLIC key can only lock (encrypt). The phone keeps it in plain form,
 *    so a nightly backup runs without asking for anything.
 *  - The PRIVATE key unlocks. It is stored only encrypted with a key derived
 *    from your password (PBKDF2, deliberately slow), so neither the phone nor
 *    a backup file ever holds it in usable form.
 *
 * This "key block" (public key + locked private key + the password settings)
 * is copied into every backup file. So a backup file plus the password is
 * all a new phone needs: no other file to keep safe.
 *
 * All crypto here is Java's built-in `java.security` / `javax.crypto`, which
 * Android also provides. No library.
 */
class BackupKeyBlock(
    /** PBKDF2 rounds used for this password. Stored so it can grow over the years. */
    val iterations: Int,
    val salt: ByteArray,
    /** AES-GCM nonce used when the private key was locked. */
    val nonce: ByteArray,
    /** The private key (PKCS#8 bytes), AES-256-GCM encrypted with the password key. */
    val lockedPrivateKey: ByteArray,
    /** The public key (X.509 bytes). Not secret. */
    val publicKeyBytes: ByteArray,
) {

    val publicKey: PublicKey
        get() = try {
            KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(publicKeyBytes))
        } catch (e: GeneralSecurityException) {
            throw BackupException(Reason.DAMAGED, "Unreadable public key", e)
        }

    /**
     * Unlocks the private key with [password]. Slow on purpose (~0.5–1 s on a
     * phone): every guess costs an attacker the same time.
     *
     * @throws BackupException WRONG_PASSWORD if the password doesn't open it.
     */
    fun unlock(password: CharArray): PrivateKey {
        val passwordKey = derivePasswordKey(password, salt, iterations)
        val pkcs8 = try {
            aesGcm(Cipher.DECRYPT_MODE, passwordKey, nonce, aad()).doFinal(lockedPrivateKey)
        } catch (e: AEADBadTagException) {
            // GCM's check failed: wrong password, or these bytes were altered.
            // The two can't be told apart, by design.
            throw BackupException(Reason.WRONG_PASSWORD, "Wrong password", e)
        } catch (e: GeneralSecurityException) {
            throw BackupException(Reason.DAMAGED, "Locked private key unusable", e)
        }
        return try {
            KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8))
        } catch (e: GeneralSecurityException) {
            throw BackupException(Reason.DAMAGED, "Unreadable private key", e)
        } finally {
            pkcs8.fill(0) // best effort: don't leave the raw key lying in memory
        }
    }

    /** True if [other] is the same key (same public key). */
    fun sameKeyAs(other: BackupKeyBlock): Boolean = publicKeyBytes.contentEquals(other.publicKeyBytes)

    /**
     * Additional authenticated data: ties the locked private key to its public
     * key. Swapping in another file's public key makes unlock() fail.
     */
    private fun aad(): ByteArray = AAD_LABEL + sha256(publicKeyBytes)

    fun write(out: DataOutputStream) {
        out.writeByte(KDF_PBKDF2_HMAC_SHA256)
        out.writeInt(iterations)
        out.writeBlock(salt)
        out.writeBlock(nonce)
        out.writeBlock(lockedPrivateKey)
        out.writeBlock(publicKeyBytes)
    }

    fun toBytes(): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { write(it) }
        return bytes.toByteArray()
    }

    companion object {
        /**
         * PBKDF2-HMAC-SHA256 rounds for new passwords: OWASP's current
         * recommendation (600,000). Older files keep their own count.
         */
        const val DEFAULT_ITERATIONS = 600_000

        /** Below this a file is treated as damaged (or crafted to be weak). */
        const val MIN_ITERATIONS = 100_000

        /** Above this a file is treated as damaged (a crafted file can't freeze the phone). */
        const val MAX_ITERATIONS = 20_000_000

        /** Passwords shorter than this are refused when you set one. */
        const val MIN_PASSWORD_LENGTH = 10

        private const val KDF_PBKDF2_HMAC_SHA256 = 1
        private const val RSA_BITS = 4096
        private val AAD_LABEL = "Trace backup private key v1".toByteArray(Charsets.US_ASCII)

        /**
         * Makes a new key pair and locks its private half with [password].
         * Takes a few seconds on a phone (RSA key generation + PBKDF2): call
         * it off the main thread.
         */
        fun create(
            password: CharArray,
            iterations: Int = DEFAULT_ITERATIONS,
            random: SecureRandom = SecureRandom(),
        ): BackupKeyBlock {
            require(iterations in MIN_ITERATIONS..MAX_ITERATIONS)
            val generator = KeyPairGenerator.getInstance("RSA")
            generator.initialize(RSA_BITS, random)
            val pair = generator.generateKeyPair()

            val salt = ByteArray(16).also(random::nextBytes)
            val nonce = ByteArray(12).also(random::nextBytes)
            val publicKeyBytes = pair.public.encoded
            val pkcs8 = pair.private.encoded
            val passwordKey = derivePasswordKey(password, salt, iterations)
            val aad = AAD_LABEL + sha256(publicKeyBytes)
            val locked = aesGcm(Cipher.ENCRYPT_MODE, passwordKey, nonce, aad).doFinal(pkcs8)
            pkcs8.fill(0)
            return BackupKeyBlock(iterations, salt, nonce, locked, publicKeyBytes)
        }

        fun read(input: DataInputStream): BackupKeyBlock {
            val kdf = input.readUnsignedByte()
            if (kdf != KDF_PBKDF2_HMAC_SHA256) throw BackupException(Reason.DAMAGED, "Unknown password scheme $kdf")
            val iterations = input.readInt()
            if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
                throw BackupException(Reason.DAMAGED, "Implausible PBKDF2 rounds $iterations")
            }
            val salt = input.readBlock()
            val nonce = input.readBlock()
            if (salt.size != 16 || nonce.size != 12) throw BackupException(Reason.DAMAGED, "Bad salt or nonce size")
            return BackupKeyBlock(
                iterations = iterations,
                salt = salt,
                nonce = nonce,
                lockedPrivateKey = input.readBlock(),
                publicKeyBytes = input.readBlock(),
            )
        }

        fun fromBytes(bytes: ByteArray): BackupKeyBlock =
            DataInputStream(ByteArrayInputStream(bytes)).use { read(it) }

        /**
         * Password → 256-bit AES key with PBKDF2-HMAC-SHA256.
         *
         * The password is first put in Unicode "NFC" form: the same Hindi or
         * accented text can arrive as different code points from different
         * keyboards, and must still give the same key.
         */
        private fun derivePasswordKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
            val normalized = Normalizer.normalize(String(password), Normalizer.Form.NFC).toCharArray()
            val spec = PBEKeySpec(normalized, salt, iterations, 256)
            try {
                val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
                return SecretKeySpec(bytes, "AES")
            } finally {
                spec.clearPassword()
                normalized.fill(' ')
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Small helpers shared by the backup format code. `internal` = visible inside
// this module (the app) only, like Java's package-private but module-wide.
// ---------------------------------------------------------------------------

/** Largest length-prefixed field we accept, so a damaged length can't allocate gigabytes. */
internal const val MAX_BLOCK_SIZE = 64 * 1024

internal fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

/** "AES/GCM/NoPadding" with a 128-bit tag: authenticated encryption, built into Java and Android. */
internal fun aesGcm(mode: Int, key: SecretKeySpec, nonce: ByteArray, aad: ByteArray): Cipher =
    Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(128, nonce))
        updateAAD(aad)
    }

/** Writes a 4-byte length, then the bytes. */
internal fun DataOutputStream.writeBlock(bytes: ByteArray) {
    writeInt(bytes.size)
    write(bytes)
}

/** Reads what writeBlock wrote, refusing implausible lengths. */
internal fun DataInputStream.readBlock(): ByteArray {
    val size = readInt()
    if (size !in 0..MAX_BLOCK_SIZE) throw BackupException(Reason.DAMAGED, "Implausible field size $size")
    return ByteArray(size).also { readFully(it) }
}
