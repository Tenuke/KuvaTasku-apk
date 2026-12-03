package fi.kuvatasku

import android.database.sqlite.SQLiteException
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Jokainen koe käyttää omaa tietokantaa; käyttäjän merkintöihin tai mediaan ei kosketa. */
class BatchTagTest {
    @Test fun batchPreservesIndividualTagsAndIsIdempotentAfterReopen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-batch-${UUID.randomUUID()}.db"
        val a = TagTarget("content://test/a", "image/png", "a.png")
        val b = TagTarget("content://test/b", "image/png", "b.png")
        val c = TagTarget("content://test/c", "image/png", "c.png")
        try {
            var id = ""
            MediaStore(context, name).use { db ->
                id = db.save(a.uri, a.mime, a.name, listOf("oma-a"))
                db.save(b.uri, b.mime, b.name, listOf("oma-b"))
                db.save("content://test/unselected", "image/png", "unselected.png", listOf("koskematon"))
                assertEquals(3, db.addTagsToMany(listOf(a, b, c, a), listOf("Yhteinen", " yhteinen ", "Ääkkönen")))
                assertEquals(3, db.addTagsToMany(listOf(a, b, c), listOf("yhteinen")))
            }
            MediaStore(context, name).use { db ->
                assertEquals(id, db.find(a.uri)!!.id)
                assertEquals(setOf("oma-a", "Yhteinen", "Ääkkönen"), db.find(a.uri)!!.tags.toSet())
                assertEquals(setOf("oma-b", "Yhteinen", "Ääkkönen"), db.find(b.uri)!!.tags.toSet())
                assertEquals(2, db.find(c.uri)!!.tags.size)
                assertEquals(3, db.entries("YHTEINEN").size)
                assertEquals(listOf("koskematon"), db.find("content://test/unselected")!!.tags)
                assertEquals(4, db.entries().size)
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun failureOnSecondPhotoRollsBackWholeBatch() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-rollback-${UUID.randomUUID()}.db"
        try {
            MediaStore(context, name).use { db ->
                db.save("content://test/a", "image/png", "a.png", listOf("vanha"))
                db.writableDatabase.execSQL("CREATE TRIGGER fail_test BEFORE INSERT ON media WHEN NEW.name='break.png' BEGIN SELECT RAISE(ABORT, 'test failure'); END")
                assertThrows(SQLiteException::class.java) {
                    db.addTagsToMany(listOf(TagTarget("content://test/a", "image/png", "a.png"), TagTarget("content://test/b", "image/png", "break.png")), listOf("uusi"))
                }
                assertEquals(listOf("vanha"), db.find("content://test/a")!!.tags)
                assertTrue(db.entries("uusi").isEmpty())
                assertNull(db.find("content://test/b"))
                assertEquals(1, db.entries().size)
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun invalidOrEmptyBatchCannotChangeExistingMetadata() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-invalid-${UUID.randomUUID()}.db"
        try {
            MediaStore(context, name).use { db ->
                val a = TagTarget("content://test/a", "image/png", "a.png")
                db.save(a.uri, a.mime, a.name, listOf("vanha"))
                assertThrows(IllegalArgumentException::class.java) { db.addTagsToMany(listOf(a), listOf(" ")) }
                assertThrows(IllegalArgumentException::class.java) { db.addTagsToMany(emptyList(), listOf("uusi")) }
                assertThrows(IllegalArgumentException::class.java) { db.addTagsToMany(listOf(a, TagTarget("file:///test", "image/png", "bad.png")), listOf("uusi")) }
                assertEquals(listOf("vanha"), db.find(a.uri)!!.tags)
                assertEquals(1, db.entries().size)
            }
        } finally { context.deleteDatabase(name) }
    }
}
