package app.trace.android.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import app.trace.android.conversation.ConversationSummaryText

/**
 * Hands [text] to another app through Android's share sheet (DECISIONS.md #116):
 * Claude, ChatGPT, Gmail, WhatsApp, Keep… whatever you pick. Trace itself sends
 * nothing anywhere and still has no INTERNET permission; the app you choose
 * receives the text and does what it does with it.
 *
 * ACTION_SEND with "text/plain" is the standard "share some text" request every
 * chat and notes app accepts. createChooser always shows the picker, so the text
 * never goes to a remembered default app by surprise.
 */
fun shareText(context: Context, text: String, title: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, ConversationSummaryText.cutForSharing(text))
        .putExtra(Intent.EXTRA_SUBJECT, title) // used by email apps as the subject
    try {
        context.startActivity(Intent.createChooser(send, title))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No app on this phone can receive text", Toast.LENGTH_SHORT).show()
    }
}
