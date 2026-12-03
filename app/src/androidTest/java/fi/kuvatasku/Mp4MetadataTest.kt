package fi.kuvatasku

import android.Manifest
import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore as AndroidMediaStore
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID

/** Rakenteet ovat itse tuotettuja; oikean H.264/AAC-videon toisto on VideoTestissä. */
class Mp4MetadataTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val resolver get() = context.contentResolver
    private val value = PhotoMetadata(listOf("Testivideo", "hakukoe"), "Ääkköset 🎬", "Ohjeen selite", "hylly 3")
    private val uuid = byteArrayOf(0xbe.toByte(), 0x7a, 0xcf.toByte(), 0xcb.toByte(), 0x97.toByte(), 0xa9.toByte(), 0x42, 0xe8.toByte(), 0x9c.toByte(), 0x71, 0x99.toByte(), 0x94.toByte(), 0x91.toByte(), 0xe3.toByte(), 0xaf.toByte(), 0xac.toByte())
    private fun box(type: String, data: ByteArray, extended: Boolean = false): ByteArray {
        val size = data.size + if (extended) 16 else 8
        return ByteBuffer.allocate(size).apply {
            putInt(if (extended) 1 else size); put(type.toByteArray(Charsets.ISO_8859_1))
            if (extended) putLong(size.toLong())
            put(data)
        }.array()
    }
    private fun movie(brand: String = "mp42", extended: Boolean = false) =
        box("ftyp", brand.toByteArray() + byteArrayOf(0, 0, 0, 0) + "isom".toByteArray()) +
        box("moov", "Opaque GPS/HDR/rotation/audio-track metadata".toByteArray()) +
        box("uuid", ByteArray(16) { 7 } + "unknown metadata".toByteArray()) +
        box("mdat", ByteArray(15000) { (it * 31).toByte() }, extended)
    private fun isolated(block: (File) -> Unit) {
        val root = File(context.cacheDir, "test-mp4-${UUID.randomUUID()}").apply { mkdirs() }
        try { block(root) } finally { root.deleteRecursively() }
    }
    @Test fun appendAndRepeatedEditsPreserveAllOtherBytesAndReuseSpace() = isolated { root ->
        val file = File(root, "video.mp4"); val before = movie(); file.writeBytes(before)
        Mp4Metadata.write(file, value)
        assertEquals(value, XmpMetadata.read(Mp4Metadata.read(file)))
        assertArrayEquals(before, file.readBytes().copyOf(before.size))
        val large = value.copy(description = "Suuri selite ".repeat(500))
        Mp4Metadata.write(file, large)
        assertEquals(large, XmpMetadata.read(Mp4Metadata.read(file)))
        assertArrayEquals(before, file.readBytes().copyOf(before.size))
        val length = file.length()
        Mp4Metadata.write(file, PhotoMetadata())
        assertEquals(PhotoMetadata(), XmpMetadata.read(Mp4Metadata.read(file)))
        assertEquals(length, file.length())
        assertFalse(file.readText(Charsets.ISO_8859_1).contains("hakukoe"))
        assertArrayEquals(before, file.readBytes().copyOf(before.size))
    }
    @Test fun existingXmpRightsOtherLanguagesAndUnknownFieldsAreRetained() = isolated { root ->
        val packet = """<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"><rdf:Description xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:other="urn:other"><dc:rights>Copyright test</dc:rights><other:Keep>opaque</other:Keep><dc:title><rdf:Alt><rdf:li xml:lang="fi">Vanha suomi</rdf:li></rdf:Alt></dc:title></rdf:Description></rdf:RDF></x:xmpmeta>"""
        val file = File(root, "video.mp4").apply { writeBytes(movie() + box("uuid", uuid + packet.toByteArray())) }
        Mp4Metadata.write(file, value)
        val result = Mp4Metadata.read(file)!!
        assertTrue(result.contains("Copyright test")); assertTrue(result.contains("opaque")); assertTrue(result.contains("Vanha suomi"))
        assertEquals(value, XmpMetadata.read(result))
    }
    @Test fun extendedLengthBoxesAreParsedWithoutMovingMedia() = isolated { root ->
        val before = movie(extended = true)
        val file = File(root, "extended.mp4").apply { writeBytes(before) }
        Mp4Metadata.write(file, value)
        assertArrayEquals(before, file.readBytes().copyOf(before.size))
        assertEquals(value, XmpMetadata.read(Mp4Metadata.read(file)))
    }
    @Test fun malformedUnsupportedFragmentedDuplicateAndOversizeInputsStayUnchanged() = isolated { root ->
        val packet = XmpMetadata.write(null, value).toByteArray()
        val badFiles = listOf(movie("qt  "), movie().copyOf(20), movie() + byteArrayOf(1),
            movie() + box("moof", byteArrayOf()),
            movie() + ByteBuffer.allocate(8).putInt(0).put("mdat".toByteArray()).array(),
            movie() + box("uuid", uuid + packet) + box("uuid", uuid + packet),
            movie() + ByteBuffer.allocate(16).putInt(1).put("free".toByteArray()).putLong(Long.MAX_VALUE).array(),
            movie() + box("uuid", uuid + "<!DOCTYPE x><x/>".toByteArray()))
        badFiles.forEachIndexed { index, before ->
            val file = File(root, "bad-$index.mp4").apply { writeBytes(before) }
            assertThrows(Exception::class.java) { Mp4Metadata.write(file, value) }
            assertArrayEquals(before, file.readBytes())
        }
        val before = movie(); val file = File(root, "huge-text.mp4").apply { writeBytes(before) }
        assertThrows(IllegalArgumentException::class.java) { Mp4Metadata.write(file, value.copy(description = "x".repeat(70000))) }
        assertArrayEquals(before, file.readBytes())
    }
    private fun fixture(data: ByteArray): Uri {
        val uri = resolver.insert(AndroidMediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put("_display_name", "KuvaTasku-mp4-test-${UUID.randomUUID()}.mp4"); put("mime_type", "video/mp4")
            put("relative_path", "Movies/KuvaTasku-eristetty-koe"); put("is_pending", 1)
        })!!
        try {
            resolver.openOutputStream(uri)!!.use { it.write(data) }
            resolver.update(uri, ContentValues().apply { put("is_pending", 0) }, null, null)
            return uri
        } catch (e: Throwable) { resolver.delete(uri, null, null); throw e }
    }
    private fun bytes(uri: Uri) = resolver.openInputStream(AndroidMediaStore.setRequireOriginal(uri))!!.use { it.readBytes() }
    @Test fun mixedImageVideoBatchRollsBackAndGlobalTagsPreserveFields() = isolated { root ->
        val name = "test-mp4-${UUID.randomUUID()}.db"
        val uris = mutableListOf<Uri>()
        instrumentation.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.ACCESS_MEDIA_LOCATION)
        try {
            val video = fixture(movie()).also { uris.add(it) }
            val image = resolver.insert(AndroidMediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put("_display_name", "KuvaTasku-mp4-batch-${UUID.randomUUID()}.png"); put("mime_type", "image/png")
                put("relative_path", "Pictures/KuvaTasku-eristetty-koe")
            })!!.also { uris.add(it) }
            Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888).apply {
                try { resolver.openOutputStream(image)!!.use { compress(Bitmap.CompressFormat.PNG, 100, it) } } finally { recycle() }
            }
            MediaStore(context, name).use { db ->
                val repo = MetadataRepository(context, db, root)
                val targets = listOf(MetadataTarget(video.toString(), "video/mp4", "video.mp4", value), MetadataTarget(image.toString(), "image/png", "image.png", value))
                repo.save(targets)
                val before = uris.map(::bytes)
                val entries = db.entries()
                assertThrows(IllegalStateException::class.java) { repo.save(targets.map { it.copy(metadata = PhotoMetadata(listOf("rollback"))) }) { error("simuloitu tietokantavirhe") } }
                uris.forEachIndexed { index, uri -> assertArrayEquals(before[index], bytes(uri)) }
                assertEquals(entries, db.entries())
                TagOperations(db, repo).change("hakukoe", "Uusi nimi", targets.map { it.uri }.toSet())
                assertEquals("Ääkköset 🎬", repo.read(TagTarget(video.toString(), "video/mp4", "video.mp4")).title)
                assertTrue(repo.read(TagTarget(video.toString(), "video/mp4", "video.mp4")).tags.contains("Uusi nimi"))
                val missing = targets + MetadataTarget("content://media/external/video/media/999999999", "video/mp4", "missing.mp4", value)
                val unchanged = uris.map(::bytes)
                assertThrows(Exception::class.java) { repo.save(missing) }
                uris.forEachIndexed { index, uri -> assertArrayEquals(unchanged[index], bytes(uri)) }
            }
        } finally { uris.forEach { resolver.delete(it, null, null) }; context.deleteDatabase(name); instrumentation.uiAutomation.dropShellPermissionIdentity() }
    }
    @Test fun restartRestoresPartialVideoWriteAndKeepsCachedMetadata() = isolated { root ->
        val name = "test-mp4-recover-${UUID.randomUUID()}.db"
        instrumentation.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.ACCESS_MEDIA_LOCATION)
        val uri = fixture(movie())
        try {
            val before = bytes(uri)
            MediaStore(context, name).use { db ->
                db.save(uri.toString(), "video/mp4", "test.mp4", value.tags, value.title, value.description, value.location)
                File(root, "backup.original").writeBytes(before)
                resolver.openOutputStream(uri, "wt")!!.use { it.write("keskeytynyt".toByteArray()) }
                val files = org.json.JSONArray().put(org.json.JSONObject().put("uri", uri.toString()).put("backup", "backup.original").put("staged", "unused.staged"))
                File(root, "pending.json").writeText(org.json.JSONObject().put("id", "mp4-interrupted").put("started", 1).put("files", files).toString())
            }
            MediaStore(context, name).use { db ->
                MetadataRepository(context, db, root).recover()
                assertArrayEquals(before, bytes(uri)); assertFalse(File(root, "pending.json").exists())
                assertEquals(value.title, db.find(uri.toString())!!.title)
            }
        } finally { resolver.delete(uri, null, null); context.deleteDatabase(name); instrumentation.uiAutomation.dropShellPermissionIdentity() }
    }
    @Test fun refreshReadsMp4WithoutOverwritingLocalTextOrImportingEmptyMedia() = isolated { root ->
        val name = "test-mp4-refresh-${UUID.randomUUID()}.db"
        val file = File(root, "embedded.mp4").apply { writeBytes(movie()) }
        Mp4Metadata.write(file, value)
        val uris = mutableListOf<Uri>()
        assertTrue("Virkistyskoe tarvitsee puhelimessa jo sallitun medialuvan", PhoneGallery(context).hasAccess())
        try {
            val uri = fixture(file.readBytes()).also { uris.add(it) }
            val empty = fixture(movie()).also { uris.add(it) }
            MediaStore(context, name).use { db ->
                db.save(uri.toString(), "video/mp4", "embedded.mp4", listOf("Paikallinen"), title = "Paikallinen otsikko")
                val app = context.applicationContext as KuvaTaskuApp
                val refresh = IndexRefresh(app, db) { listOf(GalleryPhoto(uri.toString(), "embedded.mp4", "video/mp4", 0, "Testi"), GalleryPhoto(empty.toString(), "empty.mp4", "video/mp4", 0, "Testi")) }
                refresh.start()
                val deadline = android.os.SystemClock.elapsedRealtime() + 10000
                while (refresh.state.running && android.os.SystemClock.elapsedRealtime() < deadline) android.os.SystemClock.sleep(30)
                assertFalse(refresh.state.running)
                assertTrue(refresh.state.message, refresh.state.message.startsWith("Virkistys valmis"))
                val entry = db.entries().single()
                assertEquals("Paikallinen otsikko", entry.title)
                assertEquals(value.description, entry.description); assertEquals(value.location, entry.location)
                assertEquals((value.tags + "Paikallinen").toSet(), entry.tags.toSet())
                assertNull(db.find(empty.toString()))
            }
        } finally { uris.forEach { resolver.delete(it, null, null) }; context.deleteDatabase(name) }
    }
}
