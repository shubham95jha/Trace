package app.trace.probe

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Decodes any audio file Android can read (m4a, mp3, ogg...) into raw 16 kHz
 * mono 16-bit little-endian PCM: no header, just samples. That's the format we
 * then hand to the recognizer through a pipe. Same approach as Trace's
 * AudioDecoder (MediaExtractor + MediaCodec + our Resampler), streamed so a
 * 42-minute file costs a few MB of memory (and 80 MB of cache on disk).
 */
object Decoder {
    const val RATE = 16_000

    /** Returns the number of 16 kHz samples written to [target]. */
    suspend fun decode(context: Context, uri: Uri, target: File, onProgress: (Float) -> Unit): Long {
        val extractor = MediaExtractor()
        try {
            if (uri.scheme == "file") extractor.setDataSource(uri.path!!) else extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("No audio in this file")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val totalUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                BufferedOutputStream(FileOutputStream(target), 1 shl 16).use { out ->
                    return pump(extractor, codec, format, totalUs, out, onProgress)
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
        out: BufferedOutputStream,
        onProgress: (Float) -> Unit,
    ): Long {
        val info = MediaCodec.BufferInfo()
        var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var resampler = Resampler(inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE), RATE)
        var floatPcm = false
        var inputDone = false
        var written = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!inputDone) {
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val index = codec.dequeueOutputBuffer(info, 10_000)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val f = codec.outputFormat
                channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                    f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                resampler = Resampler(f.getInteger(MediaFormat.KEY_SAMPLE_RATE), RATE)
            } else if (index >= 0) {
                val buffer = codec.getOutputBuffer(index)!!.order(ByteOrder.nativeOrder())
                buffer.position(info.offset)
                buffer.limit(info.offset + info.size)
                val samples = if (floatPcm) {
                    FloatArray(info.size / 4).also { buffer.asFloatBuffer().get(it) }
                } else {
                    val s = ShortArray(info.size / 2).also { buffer.asShortBuffer().get(it) }
                    FloatArray(s.size) { s[it] / 32768f }
                }
                codec.releaseOutputBuffer(index, false)
                val shorts = Resampler.toShorts(resampler.process(Resampler.downmix(samples, channels)))
                val bytes = ByteBuffer.allocate(shorts.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                bytes.asShortBuffer().put(shorts)
                out.write(bytes.array())
                written += shorts.size
                if (totalUs > 0) onProgress((info.presentationTimeUs.toFloat() / totalUs).coerceIn(0f, 1f))
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return written
            }
        }
    }
}
