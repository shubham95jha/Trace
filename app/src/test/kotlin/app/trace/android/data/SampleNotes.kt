package app.trace.android.data

/**
 * Realistic notes for the upgrade and backup tests: every kind of note every
 * version of Trace could write, with the awkward cases (Devanagari, emoji with
 * joiners and flags, quotes, %, _, backslash, tab, CRLF, a 300 KB note, two
 * notes in the same millisecond, gaps in the ids, voice notes and
 * conversations still waiting for their transcript).
 */
object SampleNotes {

    // -----------------------------------------------------------------------
    // Realistic notes. `since` = the first version whose app could write it.
    // Each note lists every column it would have in the newest version; when
    // it goes into an older database, columns that don't exist yet are left
    // out (and must come back as their default after the upgrade).
    // -----------------------------------------------------------------------

    class Fixture(val since: Int, val table: String, val values: Map<String, Any?>)

    fun note(since: Int, vararg values: Pair<String, Any?>) = Fixture(since, "notes", linkedMapOf(*values))

    fun segment(since: Int, vararg values: Pair<String, Any?>) = Fixture(since, "conversation_segments", linkedMapOf(*values))

    val longText = (1..4000).joinToString("\n") { "वाक्य $it: kal subah 9 baje meeting hai, don't forget the रिपोर्ट 🙏 (₹1,250)." }

    val all = listOf(
        note(1, "id" to 1L, "text" to "Buy milk, atta and दही 🥛", "createdAt" to 1_733_290_000_000L, "type" to "TEXT"),
        note(
            1, "id" to 2L, "createdAt" to 1_733_290_100_000L, "type" to "TEXT",
            "text" to "Quotes \"double\" and 'single', backtick `x`, 50% off_code, back\\slash, tab\there\r\nWindows line\nlast line ",
        ),
        note(1, "id" to 3L, "text" to longText, "createdAt" to 1_733_290_200_000L, "type" to "TEXT"),
        note(1, "id" to 4L, "text" to "Family 👨‍👩‍👧 trip 🇮🇳 — Goa? ✈️ नमस्ते 🙏🏽", "createdAt" to 1_733_290_300_000L, "type" to "TEXT"),
        note(1, "id" to 5L, "text" to "Same millisecond as the next note", "createdAt" to 1_733_290_400_000L, "type" to "TEXT"),
        note(1, "id" to 8L, "text" to "Same millisecond as the previous note (ids 6, 7 deleted)", "createdAt" to 1_733_290_400_000L, "type" to "TEXT"),
        note(
            2, "id" to 9L, "text" to "Call Vivek sir about the Q4 report\nbring the printout", "createdAt" to 1_733_380_100_000L,
            "type" to "TEXT", "editedAt" to 1_733_383_700_000L,
        ),
        note(
            3, "id" to 10L, "text" to "Remind me to pay the electricity bill on Friday", "createdAt" to 1_733_390_000_000L,
            "type" to "VOICE", "audioFile" to "voice-1733390000000", "audioDurationMs" to 4_200L, "transcriptPending" to 0L,
        ),
        note(
            3, "id" to 11L, "text" to "", "createdAt" to 1_733_390_500_000L, "type" to "VOICE",
            "audioFile" to "voice-1733390500000", "audioDurationMs" to 1_500L, "transcriptPending" to 1L,
        ),
        note(
            3, "id" to 12L, "text" to "Edited transcript of a voice note", "createdAt" to 1_733_391_000_000L, "type" to "VOICE",
            "editedAt" to 1_733_391_100_000L, "audioFile" to "voice-1733391000000-restored-1", "audioDurationMs" to 900L,
            "transcriptPending" to 0L,
        ),
        note(
            4, "id" to 13L, "text" to "[0:05] Me: kal meeting hai\n[0:09] Speaker 2: theek hai 👍", "createdAt" to 1_733_400_000_000L,
            "type" to "CONVERSATION", "audioFile" to "conv-1733400000000.wav", "audioDurationMs" to 10_800_000L, "transcriptPending" to 0L,
        ),
        segment(4, "id" to 1L, "noteId" to 13L, "startMs" to 5_000L, "endMs" to 9_000L, "speaker" to 0L, "text" to "कल मीटिंग है"),
        segment(4, "id" to 2L, "noteId" to 13L, "startMs" to 9_000L, "endMs" to 12_500L, "speaker" to 1L, "text" to "ठीक है 👍"),
        note(
            4, "id" to 14L, "text" to "", "createdAt" to 1_733_401_000_000L, "type" to "CONVERSATION",
            "audioFile" to "conv-1733401000000.wav", "audioDurationMs" to 60_000L, "transcriptPending" to 1L,
        ),
        note(
            5, "id" to 15L, "text" to "OTP 4821 for your login. Don't share it.", "createdAt" to 1_733_410_000_000L, "type" to "SCREENSHOT",
            "imageFile" to "shot-20261206-011530-ab12cd34.webp",
            "imageHash" to "ab12cd34ef56ab12cd34ef56ab12cd34ef56ab12cd34ef56ab12cd34ef56ab12", "sourceApp" to "Chrome",
        ),
        note(
            5, "id" to 16L, "text" to "", "createdAt" to 1_733_410_100_000L, "type" to "SCREENSHOT",
            "imageFile" to "shot-20261206-011600-00ff00ff.webp",
            "imageHash" to "00ff00ff00ff00ff00ff00ff00ff00ff00ff00ff00ff00ff00ff00ff00ff00ff", "sourceApp" to null,
        ),
        note(
            6, "id" to 17L, "text" to "[0:01] Me: shaadi ki taiyari", "createdAt" to 1_733_420_000_000L, "type" to "CONVERSATION",
            "audioFile" to "conv-1733420000000.wav", "audioDurationMs" to 120_000L, "transcriptPending" to 0L,
            "summary" to "They planned the wedding hall booking.",
        ),
        segment(6, "id" to 3L, "noteId" to 17L, "startMs" to 1_000L, "endMs" to 4_000L, "speaker" to 0L, "text" to "शादी की तैयारी"),
        note(
            6, "id" to 18L, "text" to "(No speech heard in this recording)", "createdAt" to 1_733_420_100_000L, "type" to "CONVERSATION",
            "audioFile" to "conv-1733420100000.wav", "audioDurationMs" to 8_000L, "transcriptPending" to 0L, "summary" to "",
        ),
        note(
            7, "id" to 19L, "text" to "[0:00] Me: Let's ship the beta on Monday.", "createdAt" to 1_733_430_000_000L,
            "type" to "CONVERSATION", "audioFile" to "conv-1733430000000.en.wav", "audioDurationMs" to 49_000L,
            "transcriptPending" to 0L, "summary" to "The beta ships on Monday.", "language" to "en",
        ),
        // Version 8: a line you corrected, a fix-list entry and the correction's history (decisions 161-165).
        segment(
            8, "id" to 4L, "noteId" to 13L, "startMs" to 12_500L, "endMs" to 15_000L, "speaker" to 1L, "text" to "दिवाली का पेमेंट",
            "correctedText" to "mehndi ka payment", "correctedBy" to 1L, "correctedSpeaker" to 2L,
        ),
        // Version 9: only the speaker corrected ("Who said this?", decision 174).
        segment(
            9, "id" to 5L, "noteId" to 13L, "startMs" to 15_000L, "endMs" to 18_000L, "speaker" to 2L, "text" to "हाँ भैया",
            "correctedSpeaker" to 0L,
        ),
        Fixture(
            8, "fixes",
            linkedMapOf(
                "id" to 1L, "fromKey" to "divali", "fromText" to "divaali", "toText" to "mehndi", "mode" to "AUTO",
                "timesSeen" to 2L, "createdAt" to 1_733_440_000_000L,
            ),
        ),
        Fixture(
            8, "correction_events",
            linkedMapOf(
                "id" to 1L, "noteId" to 13L, "startMs" to 12_500L, "endMs" to 15_000L, "modelText" to "दिवाली का पेमेंट",
                "beforeText" to "divaali ka pement", "afterText" to "mehndi ka payment", "createdAt" to 1_733_440_000_000L,
            ),
        ),
        // Version 10: a pinned note (decision 335). Its pin is newer than the note.
        note(
            10, "id" to 20L, "text" to "Gate code 4417, Wi-Fi: chai-time", "createdAt" to 1_733_450_000_000L, "type" to "TEXT",
            "pinnedAt" to 1_733_460_000_000L,
        ),
        // Version 11: a text note with an attached image and the text read in it (decision 370).
        note(
            11, "id" to 21L, "text" to "Parking today", "createdAt" to 1_733_470_000_000L, "type" to "TEXT",
            "imageFile" to "note-20261210-221500-3f2a9c1e.webp", "imageHash" to "3f2a9c1e" + "0".repeat(56),
            "imageText" to "Level B2 · Bay 41 · ₹60",
        ),
        // Version 12: people pages (decision 390). Speaker 1 of conversation 13 named "Papa", with a
        // voiceprint (a BLOB); speaker 2 unnamed but "No" to a suggestion; a ★ moment.
        Fixture(12, "people", linkedMapOf("id" to 3L, "name" to "Papa", "nameKey" to "papa", "createdAt" to 1_733_480_000_000L)),
        Fixture(
            12, "conversation_speakers",
            linkedMapOf(
                "id" to 1L, "noteId" to 13L, "speaker" to 1L, "personId" to 3L,
                "voiceprint" to byteArrayOf(84, 86, 80, 49, 2, 0, 0, 0, 0, 0, 0x80.toByte(), 63, 0, 0, 0, 0),
                "voiceprintModel" to "3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx", "suggestDismissed" to 0L,
            ),
        ),
        Fixture(
            12, "conversation_speakers",
            linkedMapOf("id" to 2L, "noteId" to 13L, "speaker" to 2L, "personId" to null, "voiceprint" to null, "voiceprintModel" to null, "suggestDismissed" to 1L),
        ),
        Fixture(12, "bookmarks", linkedMapOf("id" to 1L, "noteId" to 13L, "atMs" to 61_000L, "createdAt" to 1_733_480_100_000L)),
        // Version 14: titles (decision 620) and several images per note (decision 624). Note 21's one image as
        // opening the database adopts it (ADOPT_ATTACHED_IMAGES_SQL); note 22 with a title and two images, the
        // note's own columns holding the first image and both texts; a screenshot whose Gemma title was cleared.
        image(14, "id" to 1L, "noteId" to 21L, "position" to 0L, "file" to "note-20261210-221500-3f2a9c1e.webp",
            "hash" to "3f2a9c1e" + "0".repeat(56), "text" to "Level B2 · Bay 41 · ₹60", "addedAt" to 1_733_470_000_000L),
        note(
            14, "id" to 22L, "text" to "Goa: hotel and taxi bills\n#trip", "createdAt" to 1_733_490_000_000L, "type" to "TEXT",
            "title" to "Goa trip 🏖️ बिल", "imageFile" to "note-20261222-101500-aa11bb22.webp", "imageHash" to "aa11bb22" + "1".repeat(56),
            "imageText" to "Image 1: Hotel Sea View ₹4,200\n\nImage 2: Taxi ₹650",
        ),
        image(14, "id" to 2L, "noteId" to 22L, "position" to 0L, "file" to "note-20261222-101500-aa11bb22.webp",
            "hash" to "aa11bb22" + "1".repeat(56), "text" to "Hotel Sea View ₹4,200", "addedAt" to 1_733_490_010_000L),
        image(14, "id" to 3L, "noteId" to 22L, "position" to 1L, "file" to "note-20261222-101600-cc33dd44.webp",
            "hash" to null, "text" to "Taxi ₹650", "addedAt" to 1_733_490_020_000L),
        note(
            14, "id" to 23L, "text" to "UPI ₹450 paid", "createdAt" to 1_733_490_100_000L, "type" to "SCREENSHOT", "title" to "",
            "imageFile" to "shot-20261222-102000-ee55ff66.webp", "imageHash" to "ee55ff66" + "2".repeat(56),
            "summary" to "Payment\n- ₹450",
        ),
        // Version 15: tasks (decision 660). One made from note 22's line, with a day and a reminder; one standalone,
        // done, in Devanagari; one standalone without a date.
        task(15, "id" to 1L, "title" to "Pay taxi bill", "done" to 0L, "doneAt" to null, "dueDay" to "2026-12-23",
            "remindAt" to 1_766_493_000_000L, "noteId" to 22L, "noteCreatedAt" to 1_733_490_000_000L, "lineText" to "Pay taxi bill",
            "createdAt" to 1_733_490_200_000L, "updatedAt" to 1_733_490_200_000L, "position" to 1L),
        task(15, "id" to 2L, "title" to "दूध लाना", "done" to 1L, "doneAt" to 1_733_490_400_000L, "dueDay" to null,
            "remindAt" to null, "noteId" to null, "noteCreatedAt" to null, "lineText" to null,
            "createdAt" to 1_733_490_300_000L, "updatedAt" to 1_733_490_400_000L, "position" to 2L),
        task(15, "id" to 3L, "title" to "Get external drive", "done" to 0L, "doneAt" to null, "dueDay" to null,
            "remindAt" to null, "noteId" to null, "noteCreatedAt" to null, "lineText" to null,
            "createdAt" to 1_733_490_500_000L, "updatedAt" to 1_733_490_500_000L, "position" to 3L),
    )

    fun task(since: Int, vararg values: Pair<String, Any?>) = Fixture(since, "tasks", linkedMapOf(*values))

    fun image(since: Int, vararg values: Pair<String, Any?>) = Fixture(since, "note_images", linkedMapOf(*values))

    /**
     * Puts the fixtures first written by apps of versions [since] into a
     * version-[version] database, with only the columns it has.
     */
    fun fill(db: TestDatabase, version: Int, since: IntRange = 1..version) {
        for (f in all.filter { it.since in since }) {
            val columns = Schemas.columns(version, f.table)
            if (columns.isEmpty()) continue // table doesn't exist yet
            val values = f.values.filterKeys { it in columns }
            db.exec(
                "INSERT INTO `${f.table}` (${values.keys.joinToString { "`$it`" }}) VALUES (${values.keys.joinToString { "?" }})",
                values.values.toList(),
            )
        }
    }

}
