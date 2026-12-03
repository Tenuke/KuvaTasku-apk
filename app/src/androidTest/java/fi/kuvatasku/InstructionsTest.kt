package fi.kuvatasku

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class InstructionsTest {
    @Test fun optionalCoverSurvivesReopenReplacementRemovalAndFailedSave() = isolated { name ->
        val text = CollectionItem(text = "Ohje")
        MediaStore(context, name).use { db ->
            db.saveCollection("cover", "Kansi", "", "", emptyList(), listOf(text), a)
            assertTrue(db.entries().isEmpty()) // Erillinen kansi ei indeksoi mediaa.
        }
        MediaStore(context, name).use { db ->
            assertEquals(a, db.instructions().single().cover)
            db.saveCollection("cover", "Uusi", "", "", emptyList(), listOf(text), b)
            assertEquals(b, db.instructions().single().cover)
            // Tiedostoja ei tarvita tallennuksen lukemiseen tai muun tekstin muokkaukseen.
            db.saveCollection("cover", "Muokattu", "", "", emptyList(), listOf(text))
            assertEquals(b, db.instructions().single().cover)
            assertThrows(IllegalArgumentException::class.java) {
                db.saveCollection("cover", "Virhe", "", "", emptyList(), listOf(CollectionItem(text = "")), a)
            }
            assertEquals(b, db.instructions().single().cover)
            assertEquals("Muokattu", db.instructions().single().title)
            assertThrows(IllegalArgumentException::class.java) {
                db.saveCollection("cover", "Video", "", "", emptyList(), listOf(text), v)
            }
            db.saveCollection("cover", "Muokattu", "", "", emptyList(), listOf(text), null)
        }
        MediaStore(context, name).use { db ->
            assertNull(db.instructions().single().cover)
            assertEquals(listOf(text), db.instructions().single().items)
            assertTrue(db.entries().isEmpty())
        }
    }
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val a = TagTarget("content://test/instruction/a", "image/png", "a.png")
    private val b = TagTarget("content://test/instruction/b", "image/jpeg", "b.jpg")
    private val v = TagTarget("content://test/instruction/v", "video/mp4", "v.mp4")
    private fun isolated(block: (String) -> Unit) {
        val name = "test-instructions-${UUID.randomUUID()}.db"
        try { block(name) } finally { context.deleteDatabase(name) }
    }
    @Test fun orderedMediaAndAllOwnSearchFieldsSurviveReopen() = isolated { name ->
        MediaStore(context, name).use { db ->
            db.save(a.uri, a.mime, a.name, listOf("medianerillinen"), "vanha otsikko")
            db.saveInstruction("one", "Johnson", "sytytysvivut", "varasto", listOf(" Ääkkönen ", "ääkkönen"), listOf(a, b, v))
            db.saveInstruction("one", "Johnson", "sytytysvivut", "varasto", listOf("Ääkkönen"), listOf(v, a, b))
        }
        MediaStore(context, name).use { db ->
            for (query in listOf("JOHNSON", "SYTYTYSVIVUT", "varasto", "ÄÄKKÖNEN")) assertEquals("one", db.instructions(query).single().id)
            val instruction = db.instructions().single()
            assertEquals(listOf(v.uri, a.uri, b.uri), instruction.media.map { it.uri })
            assertEquals(listOf("Ääkkönen"), instruction.tags)
            assertTrue(db.instructions("medianerillinen").isEmpty())
            assertEquals("vanha otsikko", db.find(a.uri)!!.title)
        }
    }
    @Test fun detachPreservesMediaAndOtherInstructionsEvenWhenFileIsMissing() = isolated { name ->
        MediaStore(context, name).use { db ->
            db.saveInstruction("one", "Ensimmäinen", "", "", emptyList(), listOf(a, v))
            db.saveInstruction("two", "Toinen", "", "", emptyList(), listOf(a, b))
            val mediaId = db.find(a.uri)!!.id
            db.saveInstruction("one", "Ensimmäinen", "", "", emptyList(), listOf(v))
            assertEquals(mediaId, db.find(a.uri)!!.id)
            assertEquals(listOf(a.uri, b.uri), db.instructions().first { it.id == "two" }.media.map { it.uri })
            assertEquals(3, db.entries().size)
            assertEquals(listOf(v.uri), db.instructions().first { it.id == "one" }.media.map { it.uri })
        }
    }
    @Test fun failedSaveRollsBackTextsLinksAndNewIndexRows() = isolated { name ->
        MediaStore(context, name).use { db ->
            db.saveInstruction("one", "Alkuperäinen", "", "", emptyList(), listOf(a))
            assertThrows(IllegalArgumentException::class.java) {
                db.saveInstruction("one", "Muuttunut", "", "", emptyList(), listOf(v, TagTarget("file:///bad", "image/png", "bad")))
            }
            assertEquals("Alkuperäinen", db.instructions().single().title)
            assertEquals(listOf(a.uri), db.instructions().single().media.map { it.uri })
            assertNull(db.find(v.uri))
            assertThrows(IllegalArgumentException::class.java) { db.saveInstruction("empty", "", "", "", emptyList(), listOf(a)) }
            assertThrows(IllegalArgumentException::class.java) { db.saveInstruction("empty", "Tyhjä", "", "", emptyList(), emptyList()) }
            assertEquals(1, db.instructions().size)
        }
    }
    @Test fun upgradeFromVersionTwoPreservesExistingMediaAndTags() = isolated { name ->
        val file = context.getDatabasePath(name)
        file.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE media(id TEXT PRIMARY KEY,uri TEXT NOT NULL UNIQUE,mime TEXT NOT NULL,name TEXT NOT NULL,title TEXT NOT NULL DEFAULT '',description TEXT NOT NULL DEFAULT '',location TEXT NOT NULL DEFAULT '')")
            db.execSQL("CREATE TABLE tags(tag_key TEXT PRIMARY KEY,name TEXT NOT NULL)")
            db.execSQL("CREATE TABLE media_tags(media_id TEXT NOT NULL REFERENCES media(id) ON DELETE CASCADE,tag_key TEXT NOT NULL REFERENCES tags(tag_key),PRIMARY KEY(media_id,tag_key))")
            db.execSQL("INSERT INTO media VALUES('old',?,'image/png','a.png','otsikko','selite','hylly')", arrayOf(a.uri))
            db.execSQL("INSERT INTO tags VALUES('vanha','Vanha')")
            db.execSQL("INSERT INTO media_tags VALUES('old','vanha')")
            db.version = 2
        }
        MediaStore(context, name).use { db ->
            assertEquals("old", db.entries("Vanha").single().id)
            assertEquals("otsikko", db.find(a.uri)!!.title)
            assertTrue(db.instructions().isEmpty())
            db.saveInstruction("new", "Ohje", "", "", emptyList(), listOf(a, v))
            assertEquals("old", db.instructions().single().media.first().id)
            assertEquals(7, db.readableDatabase.version)
        }
    }

    @Test fun textOnlyAndMixedCollectionsSurviveReopenAndSearch() = isolated { name ->
        val text = CollectionItem(text = "Talvisäilytys\nIrrota polttoaineletku.")
        val photo = CollectionItem(a.uri, a.mime, a.name)
        MediaStore(context, name).use { db ->
            db.saveCollection("text", "Muistilista", "", "", emptyList(), listOf(text))
            assertTrue(db.entries().isEmpty())
            db.saveCollection("mixed", "Moottori", "", "", emptyList(), listOf(photo, text))
            db.saveCollection("mixed", "Moottori", "", "", emptyList(), listOf(text, photo, text.copy(text = "Öljynvaihto")))
        }
        MediaStore(context, name).use { db ->
            assertEquals(2, db.instructions("POLTTOAINELETKU").size)
            val mixed = db.instructions("ÖLJYNVAIHTO").single()
            assertEquals(listOf(text, photo, CollectionItem(text = "Öljynvaihto")), mixed.items)
            assertEquals(listOf(a.uri), mixed.media.map { it.uri })
            assertEquals(1, db.entries().size)
            db.saveCollection("mixed", "Moottori", "", "", emptyList(), listOf(text))
            assertEquals(1, db.entries().size) // Irrottaminen ei poista mediaa.
            assertEquals(listOf(text), db.instructions("Moottori").single().items)
        }
    }

    @Test fun invalidMixedSaveRestoresTextOrderAndNewMediaRows() = isolated { name ->
        MediaStore(context, name).use { db ->
            val text = CollectionItem(text = "Alkuperäinen")
            db.saveCollection("one", "Vanha", "", "", emptyList(), listOf(text))
            assertThrows(IllegalArgumentException::class.java) {
                db.saveCollection("one", "Uusi", "", "", emptyList(), listOf(CollectionItem(a.uri, a.mime, a.name), CollectionItem(text = "  ")))
            }
            assertEquals("Vanha", db.instructions().single().title)
            assertEquals(listOf(text), db.instructions().single().items)
            assertTrue(db.entries().isEmpty())
        }
    }

    @Test fun versionThreeMigrationPreservesOrderAndOwnMetadata() = isolated { name ->
        val file = context.getDatabasePath(name)
        file.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE media(id TEXT PRIMARY KEY,uri TEXT NOT NULL UNIQUE,mime TEXT NOT NULL,name TEXT NOT NULL,title TEXT NOT NULL DEFAULT '',description TEXT NOT NULL DEFAULT '',location TEXT NOT NULL DEFAULT '')")
            db.execSQL("CREATE TABLE tags(tag_key TEXT PRIMARY KEY,name TEXT NOT NULL)")
            db.execSQL("CREATE TABLE media_tags(media_id TEXT NOT NULL REFERENCES media(id) ON DELETE CASCADE,tag_key TEXT NOT NULL REFERENCES tags(tag_key),PRIMARY KEY(media_id,tag_key))")
            db.execSQL("CREATE TABLE instructions(id TEXT PRIMARY KEY,title TEXT NOT NULL,description TEXT NOT NULL,location TEXT NOT NULL,tags TEXT NOT NULL)")
            db.execSQL("CREATE TABLE instruction_media(instruction_id TEXT NOT NULL REFERENCES instructions(id),position INTEGER NOT NULL,media_id TEXT NOT NULL REFERENCES media(id),PRIMARY KEY(instruction_id,position),UNIQUE(instruction_id,media_id))")
            db.execSQL("INSERT INTO media VALUES('a',?,'image/png','a.png','Oma otsikko','','')", arrayOf(a.uri))
            db.execSQL("INSERT INTO media VALUES('v',?,'video/mp4','v.mp4','','','')", arrayOf(v.uri))
            db.execSQL("INSERT INTO instructions VALUES('old','Vanha kokoelma','Selite','Hylly','Moottori')")
            db.execSQL("INSERT INTO instruction_media VALUES('old',0,'v'),('old',1,'a')")
            db.version = 3
        }
        MediaStore(context, name).use { db ->
            val old = db.instructions("Moottori").single()
            assertEquals(listOf(v.uri, a.uri), old.items.map { it.uri })
            assertEquals("Selite", old.description)
            assertEquals("Hylly", old.location)
            assertEquals("Oma otsikko", db.find(a.uri)!!.title)
            db.saveCollection(old.id, old.title, old.description, old.location, old.tags, old.items + CollectionItem(text = "Uusi teksti"))
        }
        MediaStore(context, name).use { db -> assertEquals(3, db.instructions("Uusi teksti").single().items.size) }
    }
}
