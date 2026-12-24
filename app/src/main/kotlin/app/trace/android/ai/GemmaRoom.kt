package app.trace.android.ai

/**
 * May work that nobody waits for load Gemma now (decision 920)? On 25 Dec Android closed Trace at night, for lack of
 * memory, while Gemma was loading for a summary. A load is one step of about 3 GB in native code: once begun it can't be given back
 * halfway, so the only moment to look is before it. "No" means later, never "failed".
 *
 * Ask, the chat and "Sort now" don't ask: there you're waiting for Gemma, and Android makes room for the app you look at.
 */
object GemmaRoom {
    /**
     * What Gemma takes: 3,472 MB with it answering, 587 MB after it was freed (Pixel 9). Not much more: the phone, lying
     * idle without Gemma, has about 3,100 MB, and a stricter limit would mean never.
     */
    const val NEEDED_BYTES = 3_000L * 1024 * 1024

    /**
     * [free]: what Android could hand out now. [low]: Android's own alarm. [visible]: Trace is on screen, so Android
     * closes other apps first and [free] says too little about what Trace can get.
     */
    fun enough(free: Long, low: Boolean, visible: Boolean, loaded: Boolean): Boolean =
        loaded || (!low && (visible || free >= NEEDED_BYTES))
}
