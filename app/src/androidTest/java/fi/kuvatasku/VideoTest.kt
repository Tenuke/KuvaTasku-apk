package fi.kuvatasku

import android.content.ContentValues
import android.media.*
import android.provider.MediaStore as AndroidMediaStore
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

/** Luo oman H.264/AAC-MP4:n. Koe ei käytä käyttäjän videoita tai hakutietokantaa. */
class VideoTest {
    @Test fun generatedVideoOpensAndMp4MetadataPreservesOriginalMediaBytes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        val id = UUID.randomUUID().toString()
        val file = File(context.cacheDir, "test-video-$id.mp4")
        val dbName = "test-video-$id.db"
        var uri: android.net.Uri? = null
        InstrumentationRegistry.getInstrumentation().uiAutomation.adoptShellPermissionIdentity(android.Manifest.permission.ACCESS_MEDIA_LOCATION)
        try {
            val codec = MediaCodec.createByCodecName(MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.first { it.isEncoder && it.isSoftwareOnly && it.supportedTypes.any { type -> type == "video/avc" } }.name)
            val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var started = false
            try {
                codec.configure(MediaFormat.createVideoFormat("video/avc", 128, 128).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                    setInteger(MediaFormat.KEY_BIT_RATE, 64000); setInteger(MediaFormat.KEY_FRAME_RATE, 10)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var frame = 0; var track = -1; var ended = false
                val deadline = android.os.SystemClock.elapsedRealtime() + 15000
                while (!ended && android.os.SystemClock.elapsedRealtime() < deadline) {
                    if (frame <= 20) {
                        val input = codec.dequeueInputBuffer(10000)
                        if (input >= 0) {
                            val buffer = codec.getInputBuffer(input)!!; buffer.clear()
                            if (frame == 20) codec.queueInputBuffer(input, 0, 0, frame * 100000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            else {
                                buffer.put(ByteArray(128 * 128) { (40 + frame * 5).toByte() })
                                buffer.put(ByteArray(128 * 128 / 2) { 128.toByte() })
                                codec.queueInputBuffer(input, 0, 128 * 128 * 3 / 2, frame * 100000L, 0)
                            }
                            frame++
                        }
                    }
                    val output = codec.dequeueOutputBuffer(info, 10000)
                    if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = muxer.addTrack(codec.outputFormat); muxer.start(); started = true
                    } else if (output >= 0) {
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                            assertTrue(started); muxer.writeSampleData(track, codec.getOutputBuffer(output)!!, info)
                        }
                        ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        codec.releaseOutputBuffer(output, false)
                    }
                }
                assertTrue("Videokoodaus valmistui", ended)
            } finally { codec.release(); if (started) muxer.stop(); muxer.release() }
            SyntheticAudio.addToMp4(file)
            val before = file.readBytes()
            uri = resolver.insert(AndroidMediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put("_display_name", "KuvaTasku-test-video-$id.mp4"); put("mime_type", "video/mp4")
                put("relative_path", "Movies/KuvaTasku-eristetty-koe"); put("is_pending", 1)
            })!!
            resolver.openOutputStream(uri)!!.use { it.write(before) }
            resolver.update(uri, ContentValues().apply { put("is_pending", 0) }, null, null)
            MediaStore(context, dbName).use { db ->
                val repo = MetadataRepository(context, db, File(context.cacheDir, "test-video-recovery-$id"))
                repo.save(listOf(MetadataTarget(uri.toString(), "video/mp4", "test.mp4", PhotoMetadata(listOf("Testivideo", "hakukoe"), "videon otsikko", "videon selite", "hylly 3"))))
            }
            MediaStore(context, dbName).use { db ->
                listOf("Testivideo", "hakukoe", "otsikko", "selite", "hylly 3").forEach { assertEquals(1, db.entries(it).size) }
                val photo = PhoneGallery(context).load(db.entries()).single { it.storageUri == uri.toString() }
                assertTrue(photo.isVideo)
                assertTrue(tagGroups(listOf(photo)).any { it.key == "hakukoe" && it.photos.size == 1 })
            }
            val after = resolver.openInputStream(uri)!!.use { it.readBytes() }
            assertTrue(after.size > before.size)
            assertArrayEquals(before, after.copyOf(before.size))
            MediaMetadataRetriever().apply {
                try {
                    setDataSource(context, uri)
                    assertEquals("yes", extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                    assertEquals("90", extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION))
                    assertTrue(extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)!!.contains("60.17"))
                } finally { release() }
            }
            val packetFile = File(context.cacheDir, "test-video-read-$id.mp4")
            try {
                packetFile.writeBytes(after)
                assertEquals("videon otsikko", XmpMetadata.read(Mp4Metadata.read(packetFile)).title)
            } finally { packetFile.delete() }
            val frames = android.media.ImageReader.newInstance(128, 128, android.graphics.ImageFormat.PRIVATE, 3)
            val worker = android.os.HandlerThread("test-video-frames").apply { start() }
            val decoded = java.util.concurrent.CountDownLatch(1)
            frames.setOnImageAvailableListener({ reader -> reader.acquireLatestImage()?.use { decoded.countDown() } }, android.os.Handler(worker.looper))
            MediaPlayer().apply {
                try {
                    setVolume(0f, 0f); setSurface(frames.surface); setDataSource(context, uri); prepare(); assertTrue("Videolla on kesto", duration > 0); start()
                    assertTrue("Videon kuvakehys purettiin", decoded.await(5, java.util.concurrent.TimeUnit.SECONDS))
                } finally { release(); frames.close(); worker.quitSafely() }
            }
        } finally {
            // Valinnainen erillinen UI-koe käyttää vain tätä itse luotua videota.
            if (InstrumentationRegistry.getArguments().getString("keepFixture") == "true" && uri != null) {
                InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply {
                    putString("stream", "\nUI-fixture: $uri, KuvaTasku-test-video-$id.mp4\n")
                })
            } else uri?.let { resolver.delete(it, null, null) }
            file.delete(); context.deleteDatabase(dbName)
            File(context.cacheDir, "test-video-recovery-$id").deleteRecursively()
            InstrumentationRegistry.getInstrumentation().uiAutomation.dropShellPermissionIdentity()
        }
    }
}
