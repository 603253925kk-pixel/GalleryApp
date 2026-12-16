package com.cjy.gallery.subtitle

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/**
 * Decodes a video's audio track to 16kHz mono PCM16 WAV in cache.
 * Chunk-friendly: callers read the WAV back in slices for transcription.
 */
object AudioExtractor {

    suspend fun extractToWav(
        context: Context,
        uri: Uri,
        headers: Map<String, String> = emptyMap(),
        onProgress: (Float) -> Unit = {}
    ): File? = withContext(Dispatchers.IO) {
        val outFile = File(context.cacheDir, "audio_${System.currentTimeMillis()}.wav")
        val extractor = MediaExtractor()
        try {
            if (uri.scheme == "http" || uri.scheme == "https") {
                extractor.setDataSource(uri.toString(), headers)
            } else {
                extractor.setDataSource(context, uri, null)
            }
            var audioTrack = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    format = f
                    break
                }
            }
            if (audioTrack < 0 || format == null) return@withContext null
            extractor.selectTrack(audioTrack)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else 0L

            // Hardware codec instances are globally scarce: the try
            // starts immediately after creation so configure/start/
            // stream-open failures also release the codec.
            val codec = MediaCodec.createDecoderByType(mime)
            var pcmOut: java.io.BufferedOutputStream? = null
            var totalSamples16k = 0L
            try {
            codec.configure(format, null, null, 0)
            codec.start()

            val out = java.io.BufferedOutputStream(outFile.outputStream())
            pcmOut = out
            // WAV header placeholder (44 bytes), patched at the end
            out.write(ByteArray(44))

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            // resampler state
            var resamplePos = 0.0
            var shortsBuf = ShortArray(0)
            var monoBuf = FloatArray(0)
            var resampledBuf = FloatArray(0)
            var bytesBuf = ByteArray(0)
            val step = sampleRate.toDouble() / 16000.0

            while (!outputDone) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(
                                inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(
                                inIdx, 0, size, extractor.sampleTime, 0
                            )
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                if (outIdx >= 0) {
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        outputDone = true
                    }
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        outBuf.order(ByteOrder.LITTLE_ENDIAN)
                        // Reused scratch buffers (grown on demand):
                        // allocating four arrays per codec frame
                        // churns GC thousands of times per video.
                        val shortCount = info.size / 2
                        if (shortsBuf.size < shortCount) {
                            shortsBuf = ShortArray(shortCount)
                        }
                        val shorts = shortsBuf
                        outBuf.asShortBuffer().get(shorts, 0, shortCount)
                        // downmix to mono float
                        val frames = shortCount / channels
                        if (monoBuf.size < frames) monoBuf = FloatArray(frames)
                        val mono = monoBuf
                        for (f in 0 until frames) {
                            var sum = 0f
                            for (ch in 0 until channels) {
                                sum += shorts[f * channels + ch] / 32768f
                            }
                            mono[f] = sum / channels
                        }
                        // Linear resample to 16kHz into a primitive
                        // buffer (an ArrayList<Float> here boxed
                        // millions of Float objects per video and
                        // churned GC). resamplePos carries the
                        // fractional remainder into the next buffer.
                        val outCount = ((frames - resamplePos) / step).toInt() + 1
                        if (resampledBuf.size < outCount) {
                            resampledBuf = FloatArray(outCount.coerceAtLeast(0))
                        }
                        val resampled = resampledBuf
                        var pos = resamplePos
                        var outIdx2 = 0
                        while (pos < frames && outIdx2 < resampled.size) {
                            val i = pos.toInt()
                            val frac = (pos - i).toFloat()
                            val cur = mono[i]
                            val next = if (i + 1 < frames) mono[i + 1] else cur
                            resampled[outIdx2++] = cur + (next - cur) * frac
                            pos += step
                        }
                        resamplePos = pos - frames
                        // write PCM16
                        if (bytesBuf.size < outIdx2 * 2) {
                            bytesBuf = ByteArray(outIdx2 * 2)
                        }
                        val bytes = bytesBuf
                        for (idx in 0 until outIdx2) {
                            val s = (resampled[idx].coerceIn(-1f, 1f) * 32767).toInt()
                            bytes[idx * 2] = (s and 0xFF).toByte()
                            bytes[idx * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                        }
                        out.write(bytes, 0, outIdx2 * 2)
                        totalSamples16k += outIdx2
                        if (durationUs > 0) {
                            onProgress(
                                (info.presentationTimeUs.toFloat() / durationUs)
                                    .coerceIn(0f, 1f)
                            )
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                }
            }
            } finally {
                runCatching { codec.stop() }
                runCatching { codec.release() }
                runCatching { pcmOut?.flush() }
                runCatching { pcmOut?.close() }
            }

            // patch WAV header
            val dataSize = totalSamples16k * 2
            java.io.RandomAccessFile(outFile, "rw").use { raf ->
                raf.seek(0)
                raf.writeBytes("RIFF")
                raf.writeIntLE((36 + dataSize).toInt())
                raf.writeBytes("WAVEfmt ")
                raf.writeIntLE(16)
                raf.writeShortLE(1)
                raf.writeShortLE(1)
                raf.writeIntLE(16000)
                raf.writeIntLE(16000 * 2)
                raf.writeShortLE(2)
                raf.writeShortLE(16)
                raf.writeBytes("data")
                raf.writeIntLE(dataSize.toInt())
            }
            outFile
        } catch (e: Exception) {
            outFile.delete()
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    /** Reads a slice of the 16kHz mono WAV as float samples. */
    fun readWavSlice(file: File, startMs: Long, durationMs: Long): FloatArray {
        val startSample = startMs * 16
        val count = (durationMs * 16).toInt()
        val result = FloatArray(count)
        java.io.RandomAccessFile(file, "r").use { raf ->
            raf.seek(44 + startSample * 2)
            val buf = ByteArray(count * 2)
            // read() may return short; readFully guarantees the whole
            // slice (EOF at the file tail is handled by shrinking).
            val available = (raf.length() - 44 - startSample * 2).coerceAtLeast(0)
            val toRead = minOf(buf.size.toLong(), available).toInt()
            if (toRead > 0) raf.readFully(buf, 0, toRead)
            val read = toRead
            val samples = if (read > 0) read / 2 else 0
            val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until samples) {
                result[i] = bb.getShort(i * 2) / 32768f
            }
            return if (samples == count) result else result.copyOf(samples)
        }
    }

    fun wavDurationMs(file: File): Long {
        val dataBytes = (file.length() - 44).coerceAtLeast(0)
        return dataBytes / 2 / 16
    }
}

private fun java.io.RandomAccessFile.writeIntLE(v: Int) {
    write(v and 0xFF); write((v shr 8) and 0xFF); write((v shr 16) and 0xFF); write((v shr 24) and 0xFF)
}

private fun java.io.RandomAccessFile.writeShortLE(v: Int) {
    write(v and 0xFF); write((v shr 8) and 0xFF)
}
