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

    /** What Note mode (voice notes) needs. */
    val noteMode: List<ModelPack> = listOf(hinglishSwift, sileroVad)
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
