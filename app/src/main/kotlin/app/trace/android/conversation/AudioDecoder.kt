package app.trace.android.conversation

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import app.trace.android.voice.WavFileWriter
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Decodes an audio file you picked (m4a, mp3, aac, ogg/opus, flac, amr, wav,
 * the audio of an mp4...) into a 16 kHz mono WAV, the one format the speech
 * models read. DECISIONS.md #63.
 *
 * Uses Android's own decoders: MediaExtractor splits the file into compressed
 * packets, MediaCodec turns them into raw samples (often in hardware). Then
 * [Resampler] mixes to mono and converts the rate. Streamed in small pieces,
 * so a 2-hour file needs a few MB of memory, not 460.
 */
object AudioDecoder {

    /** Decodes [uri] into [target]; returns the duration in ms. Throws IOException if it isn't audio Android can decode. */
    suspend fun decodeToWav(context: Context, uri: Uri, target: File, onProgress: (Float) -> Unit = {}): Long {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("No audio in this file")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val totalUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            android.util.Log.i("Trace", "Decoding $mime, ${totalUs / 1_000_000} s, ${format.getIntegerOrNull(MediaFormat.KEY_SAMPLE_RATE)} Hz x ${format.getIntegerOrNull(MediaFormat.KEY_CHANNEL_COUNT)}")

            val codec = try {
                MediaCodec.createDecoderByType(mime)
            } catch (e: Exception) {
                throw IOException("This phone can't decode $mime audio", e)
            }
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                return WavFileWriter(target).use { writer ->
                    pump(extractor, codec, format, totalUs, writer, onProgress)
                    writer.durationMs
                }
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }

    private suspend fun pump(
        extractor: MediaExtractor,
        codec: MediaCodec,
        inputFormat: MediaFormat,
        totalUs: Long,
        writer: WavFileWriter,
        onProgress: (Float) -> Unit,
    ) {
        val info = MediaCodec.BufferInfo()
        var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var rate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var floatPcm = false
        var resampler = Resampler(rate, SAMPLE_RATE)
        var inputDone = false
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!inputDone) {
                val index = codec.dequeueInputBuffer(TIMEOUT_US)
                if (index >= 0) {
                    val buffer = codec.getInputBuffer(index)!!
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val out = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
                out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    // The real output layout, which can differ from the file's header.
                    val f = codec.outputFormat
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    resampler = Resampler(rate, SAMPLE_RATE)
                }
                out >= 0 -> {
                    val buffer = codec.getOutputBuffer(out)!!.order(ByteOrder.nativeOrder())
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val samples = if (floatPcm) {
                        FloatArray(info.size / 4).also { buffer.asFloatBuffer().get(it) }
                    } else {
                        val shorts = ShortArray(info.size / 2).also { buffer.asShortBuffer().get(it) }
                        FloatArray(shorts.size) { shorts[it] / 32768f }
                    }
                    codec.releaseOutputBuffer(out, false)
                    val mono = resampler.process(Resampler.downmix(samples, channels))
                    writer.write(Resampler.toShorts(mono))
                    if (totalUs > 0) onProgress((info.presentationTimeUs.toFloat() / totalUs).coerceIn(0f, 1f))
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    private const val SAMPLE_RATE = 16_000
    private const val TIMEOUT_US = 10_000L
}

private fun MediaFormat.getIntegerOrNull(key: String): Int? = if (containsKey(key)) getInteger(key) else null
