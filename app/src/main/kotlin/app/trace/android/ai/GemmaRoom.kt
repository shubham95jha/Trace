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
     * Less than Gemma takes (about 2,900 MB): Android also closes other apps and swaps while it loads. What the phone had
     * free in the background was 2,570 to 3,125 MB, and a limit inside that range would hold summaries back at random.
     * Change it here once there are readings of a load that went wrong.
     */
    const val NEEDED_BYTES = 2_500L * 1024 * 1024

    /**
     * For the summary job only, while the phone lies on the charger with its screen off (decision 958): being closed then
     * costs nothing you see, and the job tries again. On the night of 27 Dec 1,608, 2,030 and 2,224 MB were free, never
     * [NEEDED_BYTES]. The one load known to have worked below that began at 1,929 MB, but with Trace on screen.
     * Unproven: only the phone can show whether Android leaves Trace alone at this number.
     */
    const val NEEDED_AT_REST_BYTES = 1_900L * 1024 * 1024

    /**
     * [free]: what Android could hand out now. [low]: Android's own alarm. [visible]: Trace is on screen, so Android
     * closes other apps first and [free] says too little about what Trace can get.
     */
    fun enough(free: Long, low: Boolean, visible: Boolean, loaded: Boolean, needed: Long = NEEDED_BYTES): Boolean =
        loaded || (!low && (visible || free >= needed))
}
