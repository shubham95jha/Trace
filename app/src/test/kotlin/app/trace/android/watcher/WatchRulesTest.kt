package app.trace.android.watcher

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchRulesTest {

    private val now = 1_765_000_000_000L
    private val hour = 60L * 60 * 1000
    private val config = WatchConfig(
        enabled = true,
        enabledAt = now - 10 * hour,
        allowedApps = WatchRules.DEFAULT_APPS.keys,
        includeGroups = false,
    )
    private val ask = IncomingMessage("com.whatsapp", "Rahul", "Rahul", "can you send me the photos", isGroup = false, sentAt = now - hour)

    private fun decide(msg: IncomingMessage, cfg: WatchConfig = config) =
        WatchRules.decide(msg, cfg, ownPackage = "app.trace.android.debug", now = now)

    @Test
    fun keepsARequestFromAnAllowedApp() {
        val v = decide(ask)
        assertTrue(v is Verdict.Keep)
        assertEquals(RequestDetector.Kind.SEND, (v as Verdict.Keep).kind)
    }

    @Test
    fun skipsWhenOffOwnAppOtherAppsAndNonRequests() {
        assertEquals(Verdict.Skip("off"), decide(ask, config.copy(enabled = false)))
        assertEquals(Verdict.Skip("own"), decide(ask.copy(packageName = "app.trace.android.debug")))
        // Trace stays ignored even if it somehow ends up on the allow list.
        assertEquals(Verdict.Skip("own"), decide(ask.copy(packageName = "app.trace.android"), config.copy(allowedApps = setOf("app.trace.android"))))
        assertEquals(Verdict.Skip("app not allowed"), decide(ask.copy(packageName = "com.instagram.android")))
        assertEquals(Verdict.Skip("not a request"), decide(ask.copy(text = "ok thanks")))
    }

    @Test
    fun withTheAiFilterOrdinaryMessagesAreKeptForItButNotAdvertsOrOtps() {
        val filter = config.copy(keepAllForFilter = true)
        assertTrue(decide(ask.copy(text = "ok thanks"), filter) is Verdict.KeepForFilter)
        assertTrue(decide(ask, filter) is Verdict.Keep) // a request is still a request
        assertEquals(Verdict.Skip("not a person's message"), decide(ask.copy(text = "Your OTP is 123456. Do not share it."), filter))
        assertEquals(Verdict.Skip("not a person's message"), decide(ask.copy(text = "ok"), filter))
        // The other rules still come first.
        assertEquals(Verdict.Skip("app not allowed"), decide(ask.copy(packageName = "com.instagram.android", text = "ok thanks"), filter))
        assertEquals(Verdict.Skip("group"), decide(ask.copy(text = "ok thanks", isGroup = true), filter))
    }

    @Test
    fun groupChatsOnlyWhenSwitchedOn() {
        val inGroup = ask.copy(conversation = "Family", isGroup = true)
        assertEquals(Verdict.Skip("group"), decide(inGroup))
        assertTrue(decide(inGroup, config.copy(includeGroups = true)) is Verdict.Keep)
    }

    @Test
    fun oldAndPreEnableMessagesAreSkipped() {
        assertEquals(Verdict.Skip("before enabled"), decide(ask.copy(sentAt = now - 11 * hour)))
        val longEnabled = config.copy(enabledAt = 0)
        assertEquals(Verdict.Skip("old"), decide(ask.copy(sentAt = now - 25 * hour), longEnabled))
        // No time from the app: judged on arrival, never skipped as old.
        assertTrue(decide(ask.copy(sentAt = null)) is Verdict.Keep)
    }

    @Test
    fun repostsGetTheSameKeyAndEditsToo() {
        val k1 = WatchRules.dedupeKey(ask, now)
        // WhatsApp re-posting the same message later: same key.
        assertEquals(k1, WatchRules.dedupeKey(ask, now + 5 * hour))
        // An edited message keeps its time: same key, so its item is updated.
        assertEquals(k1, WatchRules.dedupeKey(ask.copy(text = "can you send me the videos"), now))
        // Another message (another time) or another chat: different keys.
        assertNotEquals(k1, WatchRules.dedupeKey(ask.copy(sentAt = now - 2 * hour), now))
        assertNotEquals(k1, WatchRules.dedupeKey(ask.copy(conversation = "Family"), now))
        assertEquals(64, k1.length) // a SHA-256 hash, not the text
    }

    @Test
    fun withoutMessageTimeTheSameWordsSameDayAreOneItem() {
        val plain = ask.copy(sentAt = null)
        val zone = ZoneId.systemDefault()
        val morning = LocalDateTime.of(2026, 12, 6, 9, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(WatchRules.dedupeKey(plain, morning), WatchRules.dedupeKey(plain.copy(text = "Can you  send me the photos"), morning + 3 * hour))
        assertNotEquals(WatchRules.dedupeKey(plain, morning), WatchRules.dedupeKey(plain, morning + 24 * hour))
    }

    @Test
    fun storedTextIsCut() {
        assertEquals("hi", WatchRules.storedText("  hi \n"))
        val long = WatchRules.storedText("a".repeat(2000))
        assertEquals(WatchRules.MAX_TEXT, long.length)
        assertTrue(long.endsWith("…"))
    }

    @Test
    fun cutoffs() {
        assertEquals(now - 7 * 24 * hour, WatchRules.pendingCutoff(now, 7))
        assertEquals(now - 48 * hour, WatchRules.resolvedCutoff(now))
    }

    @Test
    fun noteTextNamesSenderGroupAppAndTime() {
        val zone = ZoneId.of("Asia/Kolkata")
        val at = LocalDateTime.of(2026, 12, 6, 21, 14).atZone(zone).toInstant().toEpochMilli()
        assertEquals(
            "Request from Rahul (WhatsApp, 6 Dec, 21:14): can you send me the photos",
            WatchRules.noteText("Rahul", "Rahul", "WhatsApp", at, "can you send me the photos", zone),
        )
        assertEquals(
            "Request from Rahul in Family (WhatsApp, 6 Dec, 21:14): call me",
            WatchRules.noteText("Rahul", "Family", "WhatsApp", at, "call me", zone),
        )
    }
}
