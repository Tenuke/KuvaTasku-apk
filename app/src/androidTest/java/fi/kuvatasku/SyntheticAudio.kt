package fi.kuvatasku

import android.media.*
import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.sin

/** Lisää vain VideoTestin itse luomaan MP4:ään oman AAC-äänen, GPS:n ja kierron.
 * Tuotantokoodi ei käytä muxeria; tämä luo säilyvyyden hyväksymisaineiston.
 */
object SyntheticAudio {
    private data class Sample(val bytes: ByteArray, val time: Long, val flags: Int)
    fun addToMp4(video: File) {
        val codec = MediaCodec.createEncoderByType("audio/mp4a-latm")
        val samples = mutableListOf<Sample>()
        var format: MediaFormat? = null
        try {
            codec.configure(MediaFormat.createAudioFormat("audio/mp4a-latm", 44100, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 64000); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4096)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            var position = 0; var sentEnd = false; var ended = false
            val info = MediaCodec.BufferInfo()
            val deadline = SystemClock.elapsedRealtime() + 15000
            while (!ended && SystemClock.elapsedRealtime() < deadline) {
                if (!sentEnd) {
                    val input = codec.dequeueInputBuffer(10000)
                    if (input >= 0) {
                        val buffer = codec.getInputBuffer(input)!!; buffer.clear()
                        val count = minOf(buffer.remaining() / 2, 88200 - position)
                        repeat(count) { offset ->
                            val pcm = (sin((position + offset) * 2 * Math.PI * 440 / 44100) * 4000).toInt()
                            buffer.put((pcm and 255).toByte()); buffer.put((pcm shr 8).toByte())
                        }
                        val pts = position * 1000000L / 44100
                        codec.queueInputBuffer(input, 0, count * 2, pts, if (count == 0) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        position += count; sentEnd = count == 0
                    }
                }
                val output = codec.dequeueOutputBuffer(info, 10000)
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = codec.outputFormat
                else if (output >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val buffer = codec.getOutputBuffer(output)!!.duplicate()
                        buffer.position(info.offset); buffer.limit(info.offset + info.size)
                        val bytes = ByteArray(info.size); buffer.get(bytes)
                        samples += Sample(bytes, maxOf(0, info.presentationTimeUs), info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv())
                    }
                    ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(output, false)
                }
            }
            check(ended && samples.isNotEmpty()) { "Keinotekoisen äänen koodaus ei valmistunut" }
        } finally { codec.release() }
        val output = File(video.parentFile, video.name + ".av.mp4")
        val extractor = MediaExtractor()
        val muxer = MediaMuxer(output.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            extractor.setDataSource(video.path)
            val sourceTrack = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
            val videoTrack = muxer.addTrack(extractor.getTrackFormat(sourceTrack))
            val audioTrack = muxer.addTrack(checkNotNull(format))
            muxer.setOrientationHint(90); muxer.setLocation(60.17f, 24.94f)
            muxer.start(); started = true; extractor.selectTrack(sourceTrack)
            val buffer = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                buffer.clear(); val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.set(0, size, extractor.sampleTime, extractor.sampleFlags)
                muxer.writeSampleData(videoTrack, buffer, info); extractor.advance()
            }
            samples.forEach { sample ->
                info.set(0, sample.bytes.size, sample.time, sample.flags)
                muxer.writeSampleData(audioTrack, ByteBuffer.wrap(sample.bytes), info)
            }
        } finally {
            extractor.release()
            try { if (started) muxer.stop() } finally { muxer.release() }
        }
        try { output.copyTo(video, overwrite = true) } finally { output.delete() }
    }
}
