package fi.kuvatasku

import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore as AndroidMediaStore
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Kaksi kohdennettua koetta. Vain itse luotu media ja erillinen tietokanta. */
class GalleryChangesTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as KuvaTaskuApp
    private val resolver get() = app.contentResolver

    private fun fixture(mime: String): Uri {
        val uri = resolver.insert(AndroidMediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put("_display_name", "KuvaTasku-virkistys-${UUID.randomUUID()}")
            put("mime_type", mime); put("relative_path", "Pictures/KuvaTasku-eristetty-koe"); put("is_pending", 1)
        })!!
        try {
            val bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
            resolver.openOutputStream(uri)!!.use {
                bitmap.compress(when (mime) {
                    "image/jpeg" -> Bitmap.CompressFormat.JPEG
                    "image/png" -> Bitmap.CompressFormat.PNG
                    else -> Bitmap.CompressFormat.WEBP_LOSSLESS
                }, 95, it)
            }
            bitmap.recycle()
            resolver.openFileDescriptor(uri, "rw")!!.use {
                val exif = ExifInterface(it.fileDescriptor)
                exif.setAttribute(ExifInterface.TAG_XMP, XmpMetadata.write(null,
                    PhotoMetadata(listOf("virkistyskoe"), "Tiedosto-otsikko", "Selitekoe", "Paikkakoe")))
                exif.saveAttributes()
            }
            resolver.update(uri, ContentValues().apply { put("is_pending", 0) }, null, null)
            return uri
        } catch (error: Throwable) { resolver.delete(uri, null, null); throw error }
    }

    private fun await(refresh: IndexRefresh) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (refresh.state.running && System.nanoTime() < deadline) Thread.sleep(20)
        assertFalse("Virkistys ei valmistunut", refresh.state.running)
    }

    @Test fun refreshImportsPreservesRepeatsAndCancelLeavesDatabaseUntouched() {
        val name = "test-refresh-${UUID.randomUUID()}.db"
        val uris = mutableListOf<Uri>()
        assertTrue("Kokeilu vaatii puhelimessa jo sallitun kuvaluvan", PhoneGallery(app).hasAccess())
        try {
            MediaStore(app, name).use { db ->
                val mimes = listOf("image/jpeg", "image/png", "image/webp")
                val photos = mimes.map { mime ->
                    val uri = fixture(mime).also { uris.add(it) }
                    GalleryPhoto(uri.toString(), "test", mime, 0, "test")
                }
                val bytes = uris.map { resolver.openInputStream(it)!!.use { stream -> stream.readBytes() } }
                db.save(photos[0].uri, "image/jpeg", "test", listOf("vanha"), title = "Paikallinen")
                val refresh = IndexRefresh(app, db) { photos }
                refresh.start(); await(refresh)
                assertTrue(refresh.state.message, refresh.state.message.startsWith("Virkistys valmis"))
                assertEquals(3, db.entries().size)
                assertEquals("Paikallinen", db.find(photos[0].uri)!!.title)
                assertEquals(setOf("vanha", "virkistyskoe"), db.find(photos[0].uri)!!.tags.toSet())
                listOf("virkistyskoe", "Selitekoe", "Paikkakoe").forEach { assertEquals(3, db.entries(it).size) }
                assertEquals(2, db.entries("Tiedosto-otsikko").size)
                refresh.start(); await(refresh)
                assertEquals(3, db.entries().size)
                assertTrue(refresh.state.message, refresh.state.message.contains("Päivitetty 0"))
                uris.forEachIndexed { i, uri -> assertArrayEquals(bytes[i], resolver.openInputStream(uri)!!.use { it.readBytes() }) }
                val before = db.entries()
                val entered = CountDownLatch(1); val release = CountDownLatch(1)
                val cancel = IndexRefresh(app, db) { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); photos }
                cancel.start()
                try { assertTrue(entered.await(5, TimeUnit.SECONDS)); cancel.cancel() }
                finally { release.countDown() }
                await(cancel)
                assertTrue(cancel.state.message.contains("peruttiin"))
                assertEquals(before, db.entries())
            }
            MediaStore(app, name).use { assertEquals(3, it.entries("virkistyskoe").size) }
        } finally {
            uris.forEach { resolver.delete(it, null, null) }
            app.deleteDatabase(name)
        }
    }

    @Test fun trashedSavedPhotoStaysHiddenAndRestoresWithTags() {
        val name = "test-trash-${UUID.randomUUID()}.db"
        var uri: Uri? = null
        assertTrue("Kokeilu vaatii puhelimessa jo sallitun kuvaluvan", PhoneGallery(app).hasAccess())
        try {
            uri = fixture("image/jpeg")
            MediaStore(app, name).use { db ->
                db.save(uri.toString(), "image/jpeg", "test", listOf("säilytä"))
                val gallery = PhoneGallery(app)
                val key = gallery.key(uri.toString())
                assertTrue(gallery.load(db.entries()).any { gallery.key(it.uri) == key })
                resolver.update(uri, ContentValues().apply { put("is_trashed", 1) }, null, null)
                assertFalse(gallery.load(db.entries()).any { gallery.key(it.uri) == key })
                assertEquals(listOf("säilytä"), db.find(uri.toString())!!.tags)
                resolver.update(uri, ContentValues().apply { put("is_trashed", 0) }, null, null)
                assertEquals(listOf("säilytä"), gallery.load(db.entries()).first { gallery.key(it.uri) == key }.entry!!.tags)
            }
        } finally {
            uri?.let { resolver.delete(it, null, null) }
            app.deleteDatabase(name)
        }
    }
}
