package app.trace.speech

/**
 * The exact model files this version of Trace works with: name, size and
 * SHA-256 of each. The import screen copies a file in only if it matches
 * one of these byte for byte, so a half-copied, wrong-version or tampered
 * file can never reach the speech engine.
 *
 * The hashes come from the files used in the PC test (speech-test/models) and
 * pushed to the phone for the speed test (DECISIONS.md #29).
 *
 * Updating a model = new numbers here (and, if the file names change, in
 * [SpeechModels]). ModelCatalogTest checks the two agree.
 */
object ModelCatalog {

    val hinglishSwift = ModelPack(
        folder = "hinglish-swift",
        title = "Hinglish Swift (speech to text)",
        files = listOf(
            ModelFile("encoder.int8.onnx", 29_122_029, "817f10919051ba8c784935a54da22683fceefd45a8c3547e68369204fc36c5ff"),
            ModelFile("decoder.int8.onnx", 130_781_044, "19e88530a38a00af1744bc2c9340e72d4687f017e19b37b1b6c69c2b5128fc12"),
            ModelFile("tokens.txt", 816_730, "b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126"),
        ),
    )

    val sileroVad = ModelPack(
        folder = "silero-vad",
        title = "Silero VAD (finds pauses)",
        files = listOf(
            ModelFile("silero_vad.onnx", 643_854, "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"),
        ),
    )

    // Conversation mode. Hashes and sizes of the files in speech-test/models,
    // the same files the PC test in DECISIONS.md #7 used.

    val indicConformer = ModelPack(
        folder = "indicconformer-hi",
        title = "IndicConformer Hindi (conversations)",
        files = listOf(
            ModelFile("model.int8.onnx", 197_595_593, "915c71e04dd7e5378a4057fdebb252b3a587188e4e99db6d7ce0909ad5ad05fa"),
            ModelFile("tokens.txt", 67_605, "ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2"),
        ),
    )

    val speakerSegmentation = ModelPack(
        folder = "speaker-segmentation",
        title = "Speaker segmentation (who speaks when)",
        files = listOf(
            ModelFile("model.onnx", 5_992_913, "220ad67ca923bef2fa91f2390c786097bf305bceb5e261d4af67b38e938e1079"),
        ),
    )

    val speakerEmbedding = ModelPack(
        folder = "speaker-embedding",
        title = "Speaker voiceprints (tells voices apart)",
        files = listOf(
            ModelFile("campplus_en_voxceleb.onnx", 29_596_979, "98daf9bcf1c8abf3db374fec4c27a5eda7c58705bb3f180d057b085a72a88bb5"),
        ),
    )

    /** What Note mode (voice notes) needs. */
    val noteMode: List<ModelPack> = listOf(hinglishSwift, sileroVad)

    /** What Conversation mode needs (the voice detector is shared with Note mode). */
    val conversationMode: List<ModelPack> = listOf(indicConformer, sileroVad, speakerSegmentation, speakerEmbedding)

    /** Every model Trace can import, in the order the import screen lists them. */
    val all: List<ModelPack> = (noteMode + conversationMode).distinct()
}

/**
 * One model = one folder under the models directory, installed or replaced
 * as a whole (never half old, half new).
 */
data class ModelPack(val folder: String, val title: String, val files: List<ModelFile>) {
    val totalBytes: Long get() = files.sumOf { it.sizeBytes }
}

/** One file of a model. `sha256` is lowercase hex, as `sha256sum` prints it. */
data class ModelFile(val name: String, val sizeBytes: Long, val sha256: String)
