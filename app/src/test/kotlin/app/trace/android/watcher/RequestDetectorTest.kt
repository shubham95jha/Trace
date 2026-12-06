package app.trace.android.watcher

import app.trace.android.watcher.RequestDetector.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The request detector on real-looking WhatsApp / SMS messages, English and
 * Hinglish (Roman and a little Devanagari). Each list is checked as a whole, so
 * a failure prints every sentence that went wrong, not just the first.
 */
class RequestDetectorTest {

    private val requests = mapOf(
        // English
        "can you send me the photos" to Kind.SEND,
        "Could you send me the photos from yesterday?" to Kind.SEND,
        "call me tomorrow" to Kind.CALL,
        "Call me when you're free" to Kind.CALL,
        "pls call back" to Kind.CALL,
        "Give me a call tonight" to Kind.CALL,
        "Please share the PDF" to Kind.SEND,
        "send the address" to Kind.SEND,
        "Hey, forward me that email" to Kind.SEND,
        "remind me to pay rent" to Kind.REMIND,
        "Don't forget the cake!" to Kind.REMIND,
        "let me know when you reach" to Kind.ASK,
        "Are you coming tomorrow?" to Kind.ASK,
        "Can you pick me up at 6pm?" to Kind.TASK,
        "pls check the report by evening" to Kind.TASK,
        "Bring milk on your way back please" to Kind.TASK,
        "I need you to sign the form" to Kind.TASK,
        "Book the tickets for Saturday" to Kind.TASK,
        "Can u pay the electricity bill today" to Kind.SEND,
        // Hinglish, Roman script
        "photos bhej do" to Kind.SEND,
        "Bhai woh pdf bhejna" to Kind.SEND,
        "kal call karna" to Kind.CALL,
        "Mummy ko call kar lena" to Kind.CALL,
        "mujhe call karo jab free ho" to Kind.CALL,
        "mujhe bata dena" to Kind.ASK,
        "kitne baje aaoge batao" to Kind.ASK,
        "doodh le aana shaam ko" to Kind.TASK,
        "aate time sabzi lete aana" to Kind.TASK,
        "please ye form fill kar dena" to Kind.TASK,
        "zara report check kar lo" to Kind.TASK,
        "yaad dila dena kal meeting hai" to Kind.REMIND,
        "bhool mat jana dawai lena" to Kind.REMIND,
        "aaj raat tak paise bhej dena" to Kind.SEND,
        "kya tum kal aa sakte ho?" to Kind.ASK,
        "location bhejo" to Kind.SEND,
        // Hindi, Devanagari
        "फोटो भेज दो" to Kind.SEND,
        "कल कॉल करना" to Kind.CALL,
        "मुझे बता देना" to Kind.ASK,
    )

    private val notRequests = listOf(
        "ok",
        "Thanks!",
        "ok thanks bhai",
        "Good morning",
        "Happy birthday!! 🎉",
        "haha",
        "I'll send the photos tomorrow",
        "Sent you the file",
        "maine photos bhej diye",
        "Done, thank you",
        "ho gaya",
        "main kal call karunga",
        "Did you eat?",
        "Can you believe it?",
        "mujhe kaam karna hai",
        "Your OTP is 482913. Do not share it with anyone.",
        "482913 is your verification code",
        "Flat 50% off! Recharge now",
        "This message was deleted",
        "Missed voice call",
        "kal milte hain",
        "Reached home",
    )

    @Test
    fun findsRequestsWithTheRightKind() {
        val wrong = requests.mapNotNull { (text, kind) ->
            val match = RequestDetector.detect(text)
            when {
                match == null -> "MISSED: \"$text\""
                match.kind != kind -> "KIND ${match.kind} (want $kind): \"$text\""
                else -> null
            }
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test
    fun leavesOrdinaryMessagesAlone() {
        val wrong = notRequests.mapNotNull { text ->
            RequestDetector.detect(text)?.let { "FALSE ALARM ${it.kind} (score ${it.score}): \"$text\"" }
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test
    fun caseQuotesAndSpacesDontMatter() {
        assertEquals(RequestDetector.detect("can you send me the photos"), RequestDetector.detect("  CAN   YOU\nSEND ME the photos "))
        assertEquals(Kind.REMIND, RequestDetector.detect("Don’t forget the cake")?.kind)
    }
}
