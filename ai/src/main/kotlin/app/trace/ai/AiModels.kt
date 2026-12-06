package app.trace.ai

import java.io.File

/**
 * One AI model = one `.litertlm` file (LiteRT-LM bundles the weights and the
 * tokenizer in a single file), installed into `files/models/<folder>/<fileName>`.
 *
 * `sha256` is lowercase hex, as `sha256sum` prints it. The import screen copies a
 * file in only if it matches byte for byte (decision 105).
 */
data class AiModel(
    val folder: String,
    val title: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    /** Where the file comes from, shown on the import screen and in the docs. */
    val source: String,
) {
    /**
     * A short, stable name of this exact file, stored next to every vector
     * (decision 102). If the model file ever changes, old vectors no longer
     * match and get recomputed.
     */
    val versionTag: String get() = "$folder@${sha256.take(12)}"
}

/**
 * The exact AI model files this version of Trace works with.
 * Downloaded on 2026-12-06 (decision 101); sizes and hashes verified on the PC.
 */
object AiModels {

    /** EmbeddingGemma 2, text-only 270M (decision 48): turns text into 768 numbers. */
    val embeddingGemma2Text = AiModel(
        folder = "embeddinggemma-2-text",
        title = "EmbeddingGemma 2 (smart search)",
        fileName = "embeddinggemma-2-text-270m.litertlm",
        sizeBytes = 164_626_432,
        sha256 = "2d079ee2f6f066b1f368e8d7c819f55214eaef1d0513b312321901f30ab286fb",
        source = "huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm (commit 9be6e8b), Apache 2.0",
    )

    /** Gemma 4 E2B instruction-tuned (decision 53): writes answers for "Ask your notes". */
    val gemma4E2B = AiModel(
        folder = "gemma-4-e2b",
        title = "Gemma 4 E2B (Ask your notes)",
        fileName = "gemma-4-E2B-it.litertlm",
        sizeBytes = 2_588_147_712,
        sha256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
        source = "huggingface.co/litert-community/gemma-4-E2B-it-litert-lm (commit 2e12bfd), Apache 2.0",
    )

    val all: List<AiModel> = listOf(embeddingGemma2Text, gemma4E2B)
}

/** Where the AI models live on the phone: the same `files/models/` as the speech models. */
class AiModelFiles(val root: File) {
    fun fileOf(model: AiModel) = File(File(root, model.folder), model.fileName)

    /** Installed = present with the expected size (cheap; the hash was checked at import). */
    fun isInstalled(model: AiModel): Boolean = fileOf(model).length() == model.sizeBytes
}
