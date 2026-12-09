package app.trace.android.errors

/**
 * Makes an error message safe to keep in the error log (decision 452).
 *
 * An exception's message is free text: Android's file errors quote the full path ("…/Recordings/<name>.m4a:
 * open failed"), and code can put anything in it, a transcript line included. So the log never keeps a message
 * as it is. Two passes:
 *
 * 1. **Placeholders** for the things that are always private: quoted text → `"…"`, web and content addresses →
 *    `<uri>`, paths → `<path>`, file names → `<file>`, e-mail addresses → `<email>`, numbers → `#`.
 * 2. **Default deny, word by word:** a word is kept only if it is on a fixed list of technical English words
 *    ("open", "failed", "permission", "memory"…, see [WORDS]), or plainly looks like code (a class name like
 *    `java.io.IOException`, a CamelCase name, a CONSTANT_NAME, an error code like ENOENT). Every other word becomes
 *    "…". So "open failed: ENOENT (No such file or directory)" survives whole, while a Hindi or Hinglish transcript
 *    line, a person's name or a note's title turns into "…".
 *
 * The exception's class and the stack (which method, which line of Trace's code) are kept as they are: they
 * hold code names only. Pure Kotlin, so a JVM test checks it (RedactTest).
 */
object Redact {
    /** A redacted message is cut to this many characters. */
    const val MAX_MESSAGE = 200

    /** The message as it may be logged, or null when there was none. */
    fun message(raw: String?): String? {
        if (raw == null) return null
        var s = raw.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
        if (s.length > 2_000) s = s.take(2_000) // the rest would be cut anyway; keeps the regexes cheap
        s = QUOTED.replace(s, "\"…\"")
        s = URI.replace(s, "<uri>")
        s = EMAIL.replace(s, "<email>")
        s = PATH.replace(s) { m -> if (m.value.lowercase() in SLASH_WORDS) m.value else "<path>" + trailingStop(m.value) }
        s = FILE_NAME.replace(s, "<file>")
        s = NUMBER.replace(s, "#")
        s = keepKnownWords(s)
        s = s.replace(SPACES, " ").trim()
        return if (s.length <= MAX_MESSAGE) s else s.take(MAX_MESSAGE - 1).trimEnd() + "…"
    }

    /** A path match that swallowed the sentence's ":" or "." keeps it after the placeholder. */
    private fun trailingStop(path: String): String = if (path.endsWith(':') || path.endsWith('.')) path.takeLast(1) else ""

    /**
     * Pass 2: splits at spaces; each piece's leading and trailing punctuation stays, its middle (the word) is
     * kept or replaced by "…". Several removed words in a row become one "…". Everything that isn't
     * punctuation counts as the word, Devanagari vowel signs included, so no part of a Hindi word is left over.
     */
    private fun keepKnownWords(s: String): String {
        val out = StringBuilder()
        var lastWasRemoved = false
        for (piece in s.split(' ')) {
            if (piece.isEmpty()) continue
            val start = piece.indexOfFirst { it !in PUNCTUATION }
            val end = piece.indexOfLast { it !in PUNCTUATION }
            val core = if (start < 0) "" else piece.substring(start, end + 1)
            if (core.isEmpty() || isAllowed(core)) {
                if (out.isNotEmpty()) out.append(' ')
                out.append(piece)
                lastWasRemoved = false
            } else {
                val before = piece.substring(0, start)
                val after = piece.substring(end + 1)
                if (lastWasRemoved && before.isEmpty()) {
                    out.append(after) // "… …" → "…"
                } else {
                    if (out.isNotEmpty()) out.append(' ')
                    out.append(before).append('…').append(after)
                }
                lastWasRemoved = after.isEmpty()
            }
        }
        return out.toString()
    }

    /** What a word may start or end with and still be the same word: "(No", "directory):", "<path>.". */
    private const val PUNCTUATION = "()[]{}:;,.!?\"'`…«»“”‘’-"

    /** Whether one word (its punctuation already split off) may stay. */
    internal fun isAllowed(word: String): Boolean {
        if (word in PLACEHOLDERS) return true
        if (word.all { it == '#' }) return true
        // key=value pieces ("code=#", "size=#"): each side on its own.
        if ('=' in word) return word.split('=').all { it.isEmpty() || isAllowed(it) }
        if (word.length == 1 && word[0] in 'A'..'z' && word[0].isLetter()) return true // a single letter: a variable, "a", "I"
        val lower = word.lowercase()
        if (lower in WORDS) return true
        if (word in ERROR_CODES) return true
        if (CONSTANT_NAME.matches(word)) return true
        if (QUALIFIED_CLASS.matches(word)) return true
        if (CAMEL_CASE.matches(word)) return true
        return false
    }

    private val PLACEHOLDERS = setOf("<uri>", "<path>", "<file>", "<email>", "\"…\"")
    private val SPACES = Regex(" {2,}")

    // "…", '…', “…”, ‘…’, `…`, «…». Single quotes only when they wrap something that doesn't start a word
    // ("can't" and "Trace's" keep their apostrophes): an opening ' must follow a space, "(", "[", ":" or the start.
    private val QUOTED = Regex("\"[^\"]*\"|“[^”]*”|‘[^’]*’|`[^`]*`|«[^»]*»|(?:(?<=[\\s(\\[:=])|^)'[^']*'")

    // scheme://anything, and Android's content: and file: addresses (content://…, file:/…).
    private val URI = Regex("\\b[A-Za-z][A-Za-z0-9+.-]*://[^\\s\"'<>]*|\\b(?:content|file):[^\\s\"'<>]+")
    private val EMAIL = Regex("[^\\s\"'<>()]+@[^\\s\"'<>()]+")

    // Anything with a slash or backslash in it: /storage/emulated/0/…, voice/conv-1.wav, C:\…
    private val PATH = Regex("[^\\s\"'()\\[\\]{}<>,;]*[/\\\\][^\\s\"'()\\[\\]{}<>,;]*")

    /** Slash words that are plain English, not paths. */
    private val SLASH_WORDS = setOf("i/o", "and/or", "read/write", "n/a", "r/w", "w/o")

    // name.ext with a short lower-case extension, not followed by another "." or letter: catches "Ravi.m4a" and
    // "notes.txt" but not "java.io.IOException" (".io" is followed by ".") or "kotlin.Unit" (capital).
    private val FILE_NAME = Regex("[^\\s\"'()\\[\\]{}<>,;:=]+\\.[a-z0-9]{1,5}(?![\\w.])")

    // Numbers, hex and decimals: ids, sizes, times, phone numbers all become "#".
    private val NUMBER = Regex("0[xX][0-9a-fA-F]+|\\d+(?:[.,:]\\d+)*")

    // java.io.IOException, app.trace.android.Foo$Bar: lower-case package parts, a capitalised class name.
    private val QUALIFIED_CLASS = Regex("[a-z][a-z0-9_]*(?:\\.[a-z0-9_]+)*\\.[A-Z][A-Za-z0-9_$]*")

    // IllegalStateException, LiteRtLm, audioFile: two or more "humps", so a capitalised name like "Ravi" isn't one.
    private val CAMEL_CASE = Regex("(?:[A-Z][a-z0-9]+|[a-z][a-z0-9]*)(?:[A-Z][a-z0-9]*)+")

    // MAX_DURATION, BEGIN_OBJECT, SQLITE_FULL, ERROR_GPU_INIT: capitals with at least one underscore.
    private val CONSTANT_NAME = Regex("[A-Z][A-Z0-9]*(?:_[A-Z0-9#]+)+")

    /** Linux error codes, as Android prints them ("open failed: ENOENT (No such file or directory)"). */
    private val ERROR_CODES = setOf(
        "ENOENT", "EACCES", "EPERM", "ENOSPC", "EIO", "EEXIST", "EROFS", "EBADF", "EINVAL", "ENOMEM", "EBUSY",
        "EPIPE", "EAGAIN", "EINTR", "ENOTDIR", "EISDIR", "EMFILE", "ENFILE", "EFBIG", "ENODEV", "ENXIO", "ESPIPE",
        "ETIMEDOUT", "ECONNREFUSED", "ECONNRESET", "EDQUOT", "ENAMETOOLONG", "ENOTEMPTY", "EXDEV", "ELOOP", "ENOSYS",
        "EOVERFLOW", "ERANGE", "EDEADLK", "ENOTSUP", "EOPNOTSUPP",
    )

    /**
     * Technical English: the words Android, Java, Kotlin, SQLite, sherpa-onnx and LiteRT use in their error
     * messages, plus the small words that join them. Compared in lower case. A word missing here only costs
     * readability ("…"), never privacy.
     */
    private val WORDS: Set<String> = """
        a an the of to in on at for from by with without and or not no nor is are was were be been being am
        has have had having can can't cannot could couldn't did didn't does doesn't do don't done will won't
        would wouldn't should shouldn't must may might it it's its this that these those there here which what
        when where while after before during than then but if else only all any some none more less most least
        too very many much out into onto over under up down off as so yet already still again also just now
        same other another each every both either neither first last next new old own per via between within
        across through until since because due cause caused reason
        null nil true false nan empty missing found unknown unexpected invalid illegal bad wrong failed failure
        unable instantiate instantiated attempt attempted attempting send sent sending sends
        fail fails failing error errors exception exceptions crash crashed fatal abort aborted aborting
        interrupted cancelled canceled cancel closed close closing open opened opening read reading reads write
        writing written writes create created creating delete deleted deleting rename renamed copy copied move
        moved load loaded loading loader save saved saving init initialize initialized initialization
        initialise initialised initialisation uninitialized start started starting stop stopped stopping run
        running finish finished call called calling return returned returns get got set put take taken find
        decode decoded decoder decoding encode encoded encoder encoding parse parsed parsing parser format
        formatted convert converted conversion allocate allocated allocation allocator free freed release
        released bind bound binding connect connected connection disconnected permission permissions denied
        deny access accessed granted grant revoked security file files directory directories folder path paths
        uri url text name names device space left storage disk full quota memory heap oom bounds index length
        size offset position range limit limits exceeded exceeds overflow underflow capacity buffer buffers
        stream streams input output eof end timeout timed time deadline busy locked lock unlock database
        table column columns row rows constraint unique foreign key keys primary sql sqlite query transaction
        schema version versions migration migrations model models tensor tensors shape shapes dimension
        dimensions dim type types dtype backend backends gpu cpu npu delegate session engine graph op ops
        operator node kernel layer weights token tokens tokenizer vocab vocabulary sample samples rate channel
        channels audio wav codec media mime frame frames image images bitmap width height pixel pixels camera
        microphone mic recorder recording record service foreground background notification activity intent
        context worker job jobs work thread threads process main ui method function class object field value
        values argument arguments arg args parameter parameters param params state status code result results
        response request operation unsupported supported support implemented implementation available
        unavailable allowed required require requires expected expect actual given received cast instance
        reference pointer native library lib jni symbol signal killed kill died dead alive network socket host
        port address chunk chunks piece pieces segment segments vad speaker speakers diarization embedding
        embeddings vector vectors summary prompt window max min maximum minimum number count zero negative
        positive non large small long short big corrupt corrupted damaged truncated checksum mismatch match
        matches hash password wrong decrypt decryption encrypt encryption cipher tag header magic backup restore
        export import ocr recognizer recognition transcribe transcription transcript note conversation voice
        screenshot reminder alarm schedule scheduled scheduler java kotlin android io lang util os net
        internal private public static final abstract interface lambda coroutine coroutines scope child parent
        provider content resolver document documents tree scheme authority ms sec seconds bytes byte kb mb gb
        bit bits ok yes please try retry later check see already exists exist nonexistent such entry element
        item items line lines word words letter letters character characters list map collection iterator array string char int integer long float double boolean unit
        nothing unsafe safe valid handle handler callback listener observer flow receiver broadcast focus view
        surface compose composition layout measure draw render attached detached destroyed lifecycle saved
        restored bundle parcel binder remote system server client api level sdk abi dex apk package application
        app apps trace property lateinit initialized readonly read-only write-only fd descriptor pipe broken
        reset refused unreachable permission-denied identifier id ids utf json xml proto protobuf tflite
        litert onnx ort sherpa gemma mlkit opencl vulkan egl gl xnnpack npu tpu accelerator compiled compile
        compilation cache cached caching weights quantized precision float16 float32 int8 int4 bf16 fp16 fp32
        sampling sampler decode prefill kv attention context-length overflowed underflowed sequence max-tokens
        exhausted out-of-memory no-such insufficient enough left over-limit too-large large-file illegal-state
        illegal-argument unreadable unwritable writable readable executable present absent leaked leak
        concurrent concurrently modification modified modify immutable mutable sorted unsorted order
        duplicate duplicated already-exists undefined defined declared undeclared registered unregistered
        receiver-not-registered destroyed-activity not-attached detached-view window-leaked bad-token
        """.trim().split(Regex("\\s+")).toSet()
}
