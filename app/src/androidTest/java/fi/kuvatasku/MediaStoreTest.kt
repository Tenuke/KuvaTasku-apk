package fi.kuvatasku

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Jokainen koe käyttää omaa tunnistettua tietokantaansa eikä koske käyttäjän kuvamuistiin. */
class MediaStoreTest {
    @Test fun tagsSurviveDatabaseReopenAndSearchIndependently() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-${UUID.randomUUID()}.db"
        try {
            MediaStore(context, name).use { db -> db.save("content://test/image/1", "image/png", "test.png", listOf(" Testikuva ", "hakukoe", "testikuva", "Ääkkönen")) }
            MediaStore(context, name).use { db ->
                assertEquals(1, db.entries("Testikuva").size)
                assertEquals(1, db.entries("hakukoe").size)
                assertEquals(1, db.entries("TESTIKUVA").size)
                assertEquals(1, db.entries("ÄÄKKÖNEN").size)
                assertEquals(3, db.entries().single().tags.size)
                assertTrue(db.entries("puuttuva").isEmpty())
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun selectingSameUriUpdatesTagsWithoutDuplicatingOrChangingOtherEntries() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-${UUID.randomUUID()}.db"
        try {
            MediaStore(context, name).use { db ->
                val first = db.save("content://test/image/1", "image/png", "one.png", listOf("yhteinen", "vanha"))
                db.save("content://test/image/2", "image/png", "two.png", listOf("yhteinen", "toinen"))
                assertEquals(first, db.save("content://test/image/1", "image/png", "one.png", listOf("uusi")))
                assertEquals(2, db.entries().size)
                assertEquals(1, db.entries("yhteinen").size)
                assertTrue(db.entries("vanha").isEmpty())
                assertEquals(1, db.entries("uusi").size)
                assertThrows(IllegalArgumentException::class.java) { db.save("content://test/image/1", "image/png", "one.png", emptyList()) }
                assertEquals(1, db.entries("uusi").size)
            }
        } finally { context.deleteDatabase(name) }
    }
}
