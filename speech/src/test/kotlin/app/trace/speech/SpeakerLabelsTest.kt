package app.trace.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakerLabelsTest {

    // Three made-up "voices": directions in a 4-dimensional space, plus small noise.
    private val voiceA = floatArrayOf(1f, 0f, 0f, 0f)
    private val voiceB = floatArrayOf(0f, 1f, 0f, 0f)
    private val voiceC = floatArrayOf(0f, 0f, 1f, 0f)
    private fun noisy(v: FloatArray, n: Float) = floatArrayOf(v[0] + n, v[1] + n / 2, v[2] - n / 3, v[3] + n)

    @Test
    fun cosineOfSameAndOrthogonal() {
        assertEquals(1f, SpeakerLabels.cosine(voiceA, floatArrayOf(3f, 0f, 0f, 0f)), 1e-6f)
        assertEquals(0f, SpeakerLabels.cosine(voiceA, voiceB), 1e-6f)
        assertEquals(0f, SpeakerLabels.cosine(voiceA, FloatArray(4)), 1e-6f) // silence: no direction, no crash
    }

    @Test
    fun clusteringGroupsSameVoices() {
        val groups = SpeakerLabels.cluster(listOf(voiceA, noisy(voiceA, 0.1f), voiceB, noisy(voiceB, 0.2f), voiceC), 0.5f)
        assertEquals(groups[0], groups[1])
        assertEquals(groups[2], groups[3])
        assertEquals(3, groups.toSet().size)
    }

    @Test
    fun linkNumbersOthersByFirstHeardAndFindsMe() {
        val prints = mapOf(
            WindowSpeaker(0, 0) to voiceB,               // heard first
            WindowSpeaker(0, 1) to voiceA,               // my voice
            WindowSpeaker(1, 0) to noisy(voiceA, 0.1f),  // me again, next window
            WindowSpeaker(1, 1) to voiceC,               // heard last
            WindowSpeaker(1, 2) to noisy(voiceB, 0.1f),  // first speaker again
        )
        val heard = mapOf(
            WindowSpeaker(0, 0) to 1.0, WindowSpeaker(0, 1) to 5.0,
            WindowSpeaker(1, 0) to 601.0, WindowSpeaker(1, 1) to 700.0, WindowSpeaker(1, 2) to 650.0,
        )
        val labels = SpeakerLabels.link(prints, heard, me = noisy(voiceA, 0.05f))
        assertEquals(SpeakerLabels.ME, labels[WindowSpeaker(0, 1)])
        assertEquals(SpeakerLabels.ME, labels[WindowSpeaker(1, 0)])
        assertEquals(1, labels[WindowSpeaker(0, 0)])
        assertEquals(1, labels[WindowSpeaker(1, 2)])
        assertEquals(2, labels[WindowSpeaker(1, 1)])
    }

    @Test
    fun speakersSeparatedInOneWindowStayApartButLinkAcrossWindows() {
        // Like the PC measurement: two different voices with similar voiceprints (0.69).
        val similar1 = floatArrayOf(1f, 0f, 0f, 0f)
        val similar2 = floatArrayOf(0.69f, 0.724f, 0f, 0f)
        val prints = mapOf(
            WindowSpeaker(0, 0) to similar1,
            WindowSpeaker(0, 1) to similar2,
            WindowSpeaker(1, 0) to noisy(similar1, 0.05f), // the first voice in the next window
        )
        val heard = mapOf(WindowSpeaker(0, 0) to 0.0, WindowSpeaker(0, 1) to 2.0, WindowSpeaker(1, 0) to 600.0)
        val labels = SpeakerLabels.link(
            prints, heard, me = null, linkThreshold = 0.5f,
            knownDifferent = ConversationTranscriber::separatedByDiarization,
        )
        assertEquals(mapOf(WindowSpeaker(0, 0) to 1, WindowSpeaker(0, 1) to 2, WindowSpeaker(1, 0) to 1), labels)
        // Without the rule, 0.69 >= 0.5 would wrongly make them one person.
        val naive = SpeakerLabels.link(prints, heard, me = null, linkThreshold = 0.5f)
        assertEquals(naive[WindowSpeaker(0, 0)], naive[WindowSpeaker(0, 1)])
    }

    @Test
    fun oneVoiceSplitByDiarizationIsJoinedAgain() {
        // Same window, voiceprints 0.9 alike (the car recording: 0.83-0.95 for such splits).
        val main = floatArrayOf(1f, 0f, 0f, 0f)
        val split = floatArrayOf(0.9f, 0.436f, 0f, 0f)
        val other = floatArrayOf(0f, 0f, 1f, 0f)
        val prints = mapOf(WindowSpeaker(0, 0) to main, WindowSpeaker(0, 1) to split, WindowSpeaker(0, 2) to other)
        val heard = mapOf(WindowSpeaker(0, 0) to 0.0, WindowSpeaker(0, 1) to 5.0, WindowSpeaker(0, 2) to 9.0)
        val labels = SpeakerLabels.link(prints, heard, me = null, knownDifferent = ConversationTranscriber::separatedByDiarization)
        assertEquals(mapOf(WindowSpeaker(0, 0) to 1, WindowSpeaker(0, 1) to 1, WindowSpeaker(0, 2) to 2), labels)
    }

    @Test
    fun similarVoicesDiarizationSeparatedStayApart() {
        // 0.74 alike, like the pair of similar voices in the car recording: below 0.8, still two people.
        val a = floatArrayOf(1f, 0f, 0f, 0f)
        val b = floatArrayOf(0.74f, 0.673f, 0f, 0f)
        val prints = mapOf(WindowSpeaker(0, 0) to a, WindowSpeaker(0, 1) to b)
        val heard = mapOf(WindowSpeaker(0, 0) to 0.0, WindowSpeaker(0, 1) to 5.0)
        val labels = SpeakerLabels.link(prints, heard, me = null, knownDifferent = ConversationTranscriber::separatedByDiarization)
        assertNotEquals(labels[WindowSpeaker(0, 0)], labels[WindowSpeaker(0, 1)])
    }

    @Test
    fun minorSpeakerJustUnderTheFoldBarBecomesUnknown() {
        // 0.45 alike: above the old 0.4 bar, below 0.5. Different people reached 0.40 in the car recording.
        val segments = listOf(seg(0.0, 100.0, 1), seg(100.0, 105.0, 2))
        val minor = floatArrayOf(0.45f, 0.893f, 0f, 0f)
        val out = SpeakerLabels.foldMinor(segments, mapOf(1 to voiceA, 2 to minor))
        assertEquals(listOf(1, SpeakerLabels.UNKNOWN), out.map { it.speaker })
    }

    @Test
    fun nobodyIsMeWithoutEnrollmentOrWhenNoVoiceIsCloseEnough() {
        val prints = mapOf("x" to voiceA, "y" to voiceB)
        val heard = mapOf("x" to 0.0, "y" to 3.0)
        assertEquals(mapOf("x" to 1, "y" to 2), SpeakerLabels.link(prints, heard, me = null))
        assertEquals(mapOf("x" to 1, "y" to 2), SpeakerLabels.link(prints, heard, me = voiceC))
    }

    @Test
    fun onlyOneGroupBecomesMe() {
        // Two different voices both somewhat like the enrolled one: only the closer is Me.
        val me = floatArrayOf(1f, 1f, 0f, 0f)
        val labels = SpeakerLabels.link(
            // close·me 0.92, farther·me 0.77, close·farther 0.46 (so they stay two people).
            mapOf("close" to floatArrayOf(1f, 0.4f, 0f, 0f), "farther" to floatArrayOf(0.1f, 1f, 0f, 0f)),
            mapOf("close" to 0.0, "farther" to 1.0),
            me,
        )
        assertEquals(SpeakerLabels.ME, labels["close"])
        assertNotEquals(SpeakerLabels.ME, labels["farther"])
    }

    @Test
    fun mostOverlapPicksWhoTalksLongest() {
        val turns = listOf(Turn(0.0, 2.0, "a"), Turn(2.0, 5.0, "b"), Turn(5.5, 6.0, "a"))
        assertEquals("b", SpeakerLabels.mostOverlap(1.0, 6.0, turns)) // a 1.5 s, b 3 s
        assertNull(SpeakerLabels.mostOverlap(7.0, 8.0, turns))
        assertEquals("a", SpeakerLabels.nearest(7.0, 8.0, turns))     // 1 s after a's last turn
        assertNull(SpeakerLabels.nearest(20.0, 21.0, turns))
    }

    @Test
    fun mergeJoinsSameSpeakerAcrossShortPauses() {
        val merged = SpeakerLabels.merge(
            listOf(
                LabelledSegment(0.0, 2.0, 1, "namaste"),
                LabelledSegment(2.5, 4.0, 1, " kaise ho "),
                LabelledSegment(4.2, 5.0, 0, "theek"),
                LabelledSegment(5.1, 6.0, 0, "   "),       // no words: dropped
                LabelledSegment(9.0, 10.0, 0, "aur aap"),  // 4 s pause: new block
            ),
        )
        assertEquals(
            listOf(
                LabelledSegment(0.0, 4.0, 1, "namaste\nkaise ho"), // a line break where the pause was
                LabelledSegment(4.2, 5.0, 0, "theek"),
                LabelledSegment(9.0, 10.0, 0, "aur aap"),
            ),
            merged,
        )
    }

    @Test
    fun mergeCapsBlockLength() {
        val pieces = (0 until 10).map { LabelledSegment(it * 10.0, it * 10.0 + 9.5, 1, "p$it") }
        val merged = SpeakerLabels.merge(pieces, maxLength = 30.0)
        assertTrue(merged.all { it.end - it.start <= 30.0 })
        assertEquals(pieces.joinToString("\n") { it.text }, merged.joinToString("\n") { it.text })
    }

    @Test
    fun names() {
        assertEquals("Me", SpeakerLabels.name(0))
        assertEquals("Speaker 3", SpeakerLabels.name(3))
        assertEquals("?", SpeakerLabels.name(SpeakerLabels.UNKNOWN))
    }

    @Test
    fun voiceprintAudioIsCappedAndSlicesClamp() {
        val turns = listOf(Turn(0.0, 20.0, 1), Turn(30.0, 45.0, 1), Turn(50.0, 60.0, 1))
        assertEquals(2, ConversationTranscriber.takeUpTo(turns, 30.0).size) // 20 s, then 15 s reaches 30
        val samples = FloatArray(16_000) { it.toFloat() }
        assertEquals(8_000, ConversationTranscriber.slice(samples, 0.5, 2.0).size)
        assertEquals(0, ConversationTranscriber.slice(samples, 3.0, 4.0).size)
    }

    // ---- foldMinor ----

    private fun seg(start: Double, end: Double, speaker: Int) = LabelledSegment(start, end, speaker, "x")

    @Test
    fun minorSpeakerJoinsTheMostSimilarMainSpeaker() {
        val segments = listOf(seg(0.0, 100.0, 1), seg(100.0, 105.0, 2), seg(105.0, 200.0, 3))
        val prints = mapOf(1 to voiceA, 2 to noisy(voiceB, 0.1f), 3 to voiceB)
        val out = SpeakerLabels.foldMinor(segments, prints)
        // Speaker 2 (5 s) sounds like 3, so becomes 3; then 3 is renumbered to 2.
        assertEquals(listOf(1, 2, 2), out.map { it.speaker })
    }

    @Test
    fun minorSpeakerUnlikeEveryoneBecomesUnknown() {
        val segments = listOf(seg(0.0, 100.0, 1), seg(100.0, 105.0, 2), seg(105.0, 200.0, 3))
        val prints = mapOf(1 to voiceA, 2 to voiceC, 3 to voiceB)
        val out = SpeakerLabels.foldMinor(segments, prints)
        assertEquals(listOf(1, SpeakerLabels.UNKNOWN, 2), out.map { it.speaker })
    }

    @Test
    fun minorSpeakerWithoutVoiceprintBecomesUnknown() {
        val segments = listOf(seg(0.0, 100.0, 1), seg(100.0, 103.0, 2))
        val out = SpeakerLabels.foldMinor(segments, mapOf(1 to voiceA))
        assertEquals(listOf(1, SpeakerLabels.UNKNOWN), out.map { it.speaker })
    }

    @Test
    fun meIsNeverFoldedEvenIfBrief() {
        val segments = listOf(seg(0.0, 3.0, SpeakerLabels.ME), seg(3.0, 200.0, 1))
        val out = SpeakerLabels.foldMinor(segments, mapOf(SpeakerLabels.ME to voiceA, 1 to noisy(voiceA, 0.05f)))
        assertEquals(listOf(SpeakerLabels.ME, 1), out.map { it.speaker })
    }

    @Test
    fun shortRecordingKeepsItsRealSpeakers() {
        // 60 s in all: the cutoff is 10% = 6 s, not 20 s, so the 15 s speaker stays.
        val segments = listOf(seg(0.0, 45.0, 1), seg(45.0, 60.0, 2))
        val out = SpeakerLabels.foldMinor(segments, mapOf(1 to voiceA, 2 to noisy(voiceA, 0.3f)))
        assertEquals(listOf(1, 2), out.map { it.speaker })
    }

    @Test
    fun manySmallSpeakersCollapseIntoTheMainOnes() {
        // Like the real 42-minute recording: 2 main speakers and a tail of tiny ones.
        val segments = listOf(seg(0.0, 600.0, 1), seg(600.0, 1200.0, 2)) +
            (3..10).map { seg(1200.0 + it * 3, 1202.0 + it * 3, it) }
        val prints = mapOf(1 to voiceA, 2 to voiceB) + (3..10).associateWith { if (it % 2 == 0) noisy(voiceA, 0.2f) else noisy(voiceB, 0.2f) }
        val out = SpeakerLabels.foldMinor(segments, prints)
        assertEquals(setOf(1, 2), out.map { it.speaker }.toSet())
    }

    @Test
    fun mainSpeakerCutoffGrowsWithLongRecordings() {
        assertEquals(18.0, SpeakerLabels.mainSpeakerCutoff(180.0), 1e-9) // 3 min: 10 %
        assertEquals(20.0, SpeakerLabels.mainSpeakerCutoff(600.0), 1e-9) // 10 min: 20 s
        assertEquals(45.0, SpeakerLabels.mainSpeakerCutoff(2250.0), 1e-9) // the car recording: 2 %
        assertEquals(60.0, SpeakerLabels.mainSpeakerCutoff(7200.0), 1e-9) // 2 h: capped at 1 min
    }

    @Test
    fun inALongRecordingHalfMinuteFragmentsFoldIntoTheMainSpeakers() {
        // Like the car recording at diarization 0.8: 37 min of talk, two fragments of 30 and 25 s.
        val segments = listOf(seg(0.0, 1500.0, 1), seg(1500.0, 2000.0, 2), seg(2000.0, 2120.0, 3),
            seg(2120.0, 2150.0, 4), seg(2150.0, 2175.0, 5))
        val prints = mapOf(1 to voiceA, 2 to voiceB, 3 to voiceC, 4 to noisy(voiceA, 0.2f), 5 to noisy(voiceB, 0.2f))
        val out = SpeakerLabels.foldMinor(segments, prints)
        assertEquals(listOf(1, 2, 3, 1, 2), out.map { it.speaker })
    }

    @Test
    fun aShortChatKeepsTheQuieterBrother() {
        // Like the 3-min recording of two brothers: the second one talks 18 s of 146 s.
        val segments = listOf(seg(0.0, 128.0, SpeakerLabels.ME), seg(128.0, 146.0, 1))
        val out = SpeakerLabels.foldMinor(segments, mapOf(SpeakerLabels.ME to voiceA, 1 to noisy(voiceA, 0.3f)))
        assertEquals(listOf(SpeakerLabels.ME, 1), out.map { it.speaker })
    }

    // ---- splitAtSpeakerChanges ----

    @Test
    fun aShortReplyInsideALongPieceGetsItsOwnStretch() {
        // The user talks 0-20 s; the friend answers 8-10 s inside the same speech piece.
        val turns = listOf(Turn(0.0, 8.0, "me"), Turn(8.0, 10.0, "friend"), Turn(10.0, 20.0, "me"))
        val runs = SpeakerLabels.splitAtSpeakerChanges(0.0, 20.0, turns)
        assertEquals(listOf(Turn(0.0, 8.0, "me"), Turn(8.0, 10.0, "friend"), Turn(10.0, 20.0, "me")), runs)
    }

    @Test
    fun aStretchUnderOneSecondStaysWithTheOneBefore() {
        val turns = listOf(Turn(0.0, 8.0, "me"), Turn(8.0, 8.6, "friend"), Turn(8.6, 20.0, "me"))
        assertEquals(listOf(Turn(0.0, 20.0, "me")), SpeakerLabels.splitAtSpeakerChanges(0.0, 20.0, turns))
    }

    @Test
    fun aShortStartJoinsTheNextStretch() {
        val turns = listOf(Turn(0.0, 0.5, "friend"), Turn(0.5, 12.0, "me"))
        assertEquals(listOf(Turn(0.0, 12.0, "me")), SpeakerLabels.splitAtSpeakerChanges(0.0, 12.0, turns))
    }

    @Test
    fun onePersonOrNoTurnsMeansNoCut() {
        assertEquals(listOf(Turn(2.0, 9.0, "me")), SpeakerLabels.splitAtSpeakerChanges(2.0, 9.0, listOf(Turn(0.0, 30.0, "me"))))
        assertEquals(emptyList<Turn<String>>(), SpeakerLabels.splitAtSpeakerChanges(2.0, 9.0, listOf(Turn(20.0, 30.0, "me"))))
    }

    @Test
    fun gapsBetweenTurnsContinueTheStretchBefore() {
        // Diarization leaves 5-6 s uncovered: it stays with the user, and the cut is at 6 s.
        val turns = listOf(Turn(0.0, 5.0, "me"), Turn(6.0, 9.0, "friend"))
        assertEquals(listOf(Turn(0.0, 6.0, "me"), Turn(6.0, 9.0, "friend")), SpeakerLabels.splitAtSpeakerChanges(0.0, 9.0, turns))
    }

    @Test
    fun tokensBecomeWordsWithTheirStartTime() {
        val words = SpeakerLabels.wordsWithTimes(listOf(" क", "ौ", "न", " सा", " का", "म"), listOf(0.04, 0.08, 0.12, 0.2, 0.32, 0.44))
        assertEquals(listOf(0.04 to "कौन", 0.2 to "सा", 0.32 to "काम"), words)
    }

    @Test
    fun eachWordGoesToTheStretchItStartsIn() {
        // Piece starts at 100 s; the friend speaks 104-106 s.
        val runs = listOf(Turn(100.0, 104.0, "me"), Turn(104.0, 106.0, "friend"), Turn(106.0, 110.0, "me"))
        val words = listOf(0.5 to "kal", 2.0 to "chalein", 4.1 to "haan", 5.0 to "theek", 7.0 to "chalo")
        assertEquals(listOf("kal chalein", "haan theek", "chalo"), SpeakerLabels.textByRun(words, 100.0, runs))
    }
}
