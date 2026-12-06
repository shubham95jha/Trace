package app.trace.ai

/**
 * The numbers that decide what counts as "relevant", in one place so the
 * bench (:ai-bench) and the app use the same values. Tuned on the Pixel 9
 * with synthetic notes (decision 104; numbers in semantic-search.md).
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
}
