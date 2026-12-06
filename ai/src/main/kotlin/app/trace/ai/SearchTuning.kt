package app.trace.ai

/**
 * The numbers that decide what counts as "relevant", in one place so the
 * bench (:ai-bench) and the app use the same values. Tuned on the Pixel 9
 * with synthetic notes (decision 99; numbers in semantic-search.md).
 */
object SearchTuning {
    /**
     * Vector hits below this cosine similarity are dropped. The design's 0.3
     * (semantic-search.md §6) does nothing with EmbeddingGemma 2: measured on the
     * Pixel 9, unrelated notes score 0.55–0.73 and relevant ones 0.67–0.85, all
     * squeezed together. 0.60 only drops the clearly unrelated.
     */
    const val SIMILARITY_FLOOR = 0.60f

    /**
     * ...so the main filter is relative: keep only hits within this distance of
     * the best hit for the query. A note that clearly matches stands ~0.05–0.13
     * above the rest; this keeps it and its close neighbours.
     */
    const val RELATIVE_WINDOW = 0.10f

    /** How many vector hits (chunks) take part in the hybrid merge. */
    const val VECTOR_DEPTH = 30

    /**
     * Very short pieces of text ("documentation", "Quote to think about",
     * "(No speech heard…)") score ~0.70–0.75 against almost ANY query: with so
     * few words, their vector sits near the middle of the space, close to
     * everything (a "hub"). Phone QA saw them as "related" for nearly every
     * search, sometimes first (decision 136). So a chunk this short must reach
     * [SHORT_CHUNK_FLOOR] instead of [SIMILARITY_FLOOR]. Longer text keeps the
     * normal bar. Characters, not words: the index only knows each chunk's
     * start and end, and 24 characters is ~3–4 words in English, Hinglish or Hindi.
     */
    const val SHORT_CHUNK_MAX_CHARS = 24

    /**
     * Above the highest unrelated score measured (0.73), below what a short note
     * that really matches gets (e.g. "मम्मी का जन्मदिन" for "mom's birthday": 0.85).
     */
    const val SHORT_CHUNK_FLOOR = 0.75f

    /** The two numbers above, as VectorIndex.search takes them. */
    val SHORT_CHUNK_BAR = ShortChunkBar(SHORT_CHUNK_MAX_CHARS, SHORT_CHUNK_FLOOR)
}

/** A stricter floor for chunks of at most [maxChars] characters (see SearchTuning.SHORT_CHUNK_FLOOR). */
data class ShortChunkBar(val maxChars: Int, val floor: Float)
