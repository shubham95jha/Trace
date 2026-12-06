package app.trace.speech

import java.io.File

/**
 * Where the speech models' files live. Each model has its own folder under one
 * models directory (in the app: `filesDir/models`, the app's private storage),
 * so a model can be checked, replaced or deleted as a unit.
 *
 * This module never cares HOW the files got there: pushed over USB during
 * development (scripts/push-speech-models.sh), or imported by the user later.
 * It only reads them.
 *
 * `class SpeechModels(val root: File)`: `val` in the constructor makes `root`
 * a read-only property too.
 */
class SpeechModels(val root: File) {

    /** Hinglish Swift (Oriserve, Whisper-base fine-tune, ~160 MB). Note mode; DECISIONS.md #7. */
    val hinglishSwift = WhisperModel(
        dir = File(root, "hinglish-swift"),
        // Told "Hindi", this fine-tune writes Roman Hinglish ("kal meeting hai"),
        // and English stays English. Same setting as the PC test.
        language = "hi",
    )

    /** Silero voice-activity detector (~0.6 MB): finds where speech starts and stops. */
    val sileroVad = File(root, "silero-vad/silero_vad.onnx")

    /** Files Note mode needs that aren't there yet. Empty list = ready to load. */
    fun missingForNoteMode(): List<File> = (hinglishSwift.files + sileroVad).filterNot { it.isFile }

    // ---- Conversation mode (Hindi with people, speaker labels; DECISIONS.md #57-#66) ----

    /**
     * IndicConformer Hindi (AI4Bharat, NeMo CTC, ~200 MB): the most accurate on
     * spoken Hindi in the PC test (DECISIONS.md #7). Writes Devanagari.
     */
    val indicConformer = CtcModel(File(root, "indicconformer-hi"))

    /** pyannote segmentation 3.0 (~6 MB): finds who speaks when inside a stretch of audio. */
    val speakerSegmentation = File(root, "speaker-segmentation/model.onnx")

    /**
     * CAM++ trained on VoxCeleb (~30 MB): turns a few seconds of someone's voice
     * into a "voiceprint" (512 numbers). Two voiceprints of the same person point
     * in nearly the same direction; that's how speakers are told apart and how
     * "Me" is recognised.
     */
    val speakerEmbedding = File(root, "speaker-embedding/campplus_en_voxceleb.onnx")

    /**
     * Files Conversation mode needs for [language] that aren't there yet. Empty = ready.
     * Hindi conversations need IndicConformer, English meetings Hinglish Swift;
     * both need the voice detector and the two speaker models.
     */
    fun missingForConversationMode(language: ConversationLanguage = ConversationLanguage.HINDI): List<File> {
        val words = when (language) {
            ConversationLanguage.HINDI -> indicConformer.files
            ConversationLanguage.ENGLISH -> hinglishSwift.files
        }
        return (words + sileroVad + speakerSegmentation + speakerEmbedding).filterNot { it.isFile }
    }

    /** Files voice enrollment ("this is my voice") needs: the voiceprint model only. */
    fun missingForEnrollment(): List<File> = listOf(speakerEmbedding).filterNot { it.isFile }
}

/** A NeMo CTC model exported for sherpa-onnx: one model file and its token list. */
class CtcModel(val dir: File) {
    val model = File(dir, "model.int8.onnx")
    val tokens = File(dir, "tokens.txt")
    val files: List<File> get() = listOf(model, tokens)
}

/** A Whisper-family model exported for sherpa-onnx: three files in one folder. */
class WhisperModel(val dir: File, val language: String) {
    val encoder = File(dir, "encoder.int8.onnx") // audio -> features (int8 = 8-bit weights, 4x smaller)
    val decoder = File(dir, "decoder.int8.onnx") // features -> text, one token at a time
    val tokens = File(dir, "tokens.txt")         // token number -> piece of text

    // A property with a getter and no stored value, recomputed on each read.
    // Like a Java getFiles() method.
    val files: List<File> get() = listOf(encoder, decoder, tokens)
}
