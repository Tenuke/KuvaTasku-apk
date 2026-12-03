package fi.kuvatasku

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Tiedostotunnisteiden vertailu ei saa sekoittaa eri levyjä tai perustua tiedostonimeen. */
class PhoneGalleryTest {
    @Test fun mediaKeysAgreeAcrossReadInterfacesButKeepVolumesSeparate() {
        val gallery = PhoneGallery(InstrumentationRegistry.getInstrumentation().targetContext)
        assertEquals(gallery.key("content://media/external/images/media/42"), gallery.key("content://media/external_primary/downloads/42"))
        assertNotEquals(gallery.key("content://media/external_primary/images/media/42"), gallery.key("content://media/ABCD-1234/images/media/42"))
        assertNotEquals(gallery.key("content://media/external_primary/images/media/42"), gallery.key("content://media/external_primary/images/media/43"))
    }
    @Test fun browsingDoesNotRequireInsertingPhotoIntoMetadataDatabase() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-gallery-${UUID.randomUUID()}.db"
        try {
            MediaStore(context, name).use { db ->
                val photo = GalleryPhoto("content://media/external_primary/images/media/42", "test.png", "image/png", 0, "Testit")
                assertTrue(db.entries().isEmpty())
                val id = db.save(photo.storageUri, photo.mime, photo.name, listOf("Testikuva"))
                assertEquals(photo.uri, db.entries().single().uri)
                val legacy = photo.copy(entry = MediaEntry(id, "content://test/legacy/42", "image/png", "test.png", listOf("Testikuva")))
                assertEquals("content://test/legacy/42", legacy.storageUri)
            }
        } finally { context.deleteDatabase(name) }
    }
}
