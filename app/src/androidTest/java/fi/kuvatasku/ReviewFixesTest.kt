package fi.kuvatasku

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class ReviewFixesTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun knownIdentitySurvivesUnavailableDocument() {
        val name = "test-unavailable-index-" + UUID.randomUUID() + ".db"
        try {
            MediaStore(context, name).use { store ->
                store.save("content://test/unavailable", "image/png", "synthetic", listOf("Keep"), "Saved title")
                store.writableDatabase.execSQL("UPDATE media SET identity_key='media/external_primary/987654321'")
            }
            MediaStore(context, name).use { store ->
                val entry = store.find("content://media/external_primary/images/media/987654321")!!
                assertEquals("content://test/unavailable", entry.uri)
                assertEquals("Saved title", entry.title)
                assertEquals(listOf("Keep"), store.find("content://test/unavailable")!!.tags)
            }
        } finally { context.deleteDatabase(name) }
    }
    @Test fun cloudLookupDoesNotReadUnrelatedNotes() {
        val name = "test-cloud-query-" + UUID.randomUUID() + ".db"
        try { CloudNotes(context, name).use { notes ->
            val item = CloudItem("drive", "one", "synthetic.png", "image/png", false, "version", 1)
            notes.put(CloudNote("account", item, PhotoMetadata(listOf("Keep")), "local"))
            notes.writableDatabase.execSQL("INSERT INTO notes VALUES('account','drive','unrelated','invalid-json')")
            assertEquals(listOf("Keep"), notes.find("account", item)!!.metadata.tags)
            assertNull(notes.find("other-account", item))
        } } finally { context.deleteDatabase(name) }
    }
    @Test fun resourceFormattingKeepsFinnishLabelsAndWhitespace() {
        assertEquals(", ", context.getString(R.string.tag_separator))
        assertEquals("  ·  ", context.getString(R.string.tag_bullet_separator))
        assertEquals("Versio 1.14 (koonti 35)", context.getString(R.string.versio_koonti, "1.14", "35"))
    }
    @Test fun versionFourUpgradeKeepsNotesAndBuildsSearchIndex() {
        val name = "test-index-" + UUID.randomUUID() + ".db"
        try {
            context.openOrCreateDatabase(name, android.content.Context.MODE_PRIVATE, null).use { db ->
                db.execSQL("CREATE TABLE media(id TEXT PRIMARY KEY,uri TEXT NOT NULL UNIQUE,mime TEXT NOT NULL,name TEXT NOT NULL,title TEXT NOT NULL DEFAULT '',description TEXT NOT NULL DEFAULT '',location TEXT NOT NULL DEFAULT '')")
                db.execSQL("CREATE TABLE tags(tag_key TEXT PRIMARY KEY,name TEXT NOT NULL)")
                db.execSQL("CREATE TABLE media_tags(media_id TEXT NOT NULL REFERENCES media(id),tag_key TEXT NOT NULL REFERENCES tags(tag_key),PRIMARY KEY(media_id,tag_key))")
                db.execSQL("CREATE TABLE instructions(id TEXT PRIMARY KEY,title TEXT NOT NULL,description TEXT NOT NULL,location TEXT NOT NULL,tags TEXT NOT NULL)")
                db.execSQL("CREATE TABLE collection_items(instruction_id TEXT NOT NULL REFERENCES instructions(id),position INTEGER NOT NULL,media_id TEXT REFERENCES media(id),body TEXT,PRIMARY KEY(instruction_id,position),UNIQUE(instruction_id,media_id))")
                db.execSQL("INSERT INTO media VALUES('kept','content://media/external/images/media/1234567','image/png','synthetic','Title','','')")
                db.execSQL("INSERT INTO tags VALUES('keep','Keep')")
                db.execSQL("INSERT INTO media_tags VALUES('kept','keep')")
                db.execSQL("INSERT INTO instructions VALUES('ordered','Title','','','')")
                db.execSQL("INSERT INTO collection_items VALUES('ordered',0,NULL,'Keep text')")
                db.version = 4
            }
            MediaStore(context, name).use { store ->
                assertEquals(7, store.readableDatabase.version)
                assertEquals("Title", store.find("content://media/external_primary/images/media/1234567")!!.title)
                assertEquals("Keep text", store.instructions().single().items.single().text)
                store.readableDatabase.rawQuery("EXPLAIN QUERY PLAN SELECT id FROM media WHERE identity_key=?", arrayOf("media/external_primary/1234567")).use { cursor ->
                    assertTrue(cursor.moveToFirst()); assertTrue(cursor.getString(3).contains("media_identity"))
                }
            }
        } finally { context.deleteDatabase(name) }
    }
    @Test fun aliasesReuseIdentityAndKeepCollectionPositions() {
        val name = "test-alias-" + UUID.randomUUID() + ".db"
        try { MediaStore(context, name).use { store ->
            val first = "content://media/external/images/media/987654321"
            val second = "content://media/external_primary/images/media/987654321"
            val id = store.save(first, "image/png", "synthetic", listOf("old"), "Title")
            store.saveCollection("collection", "Collection", "", "", emptyList(), listOf(CollectionItem(first, "image/png", "synthetic"), CollectionItem(text = "Keep order")))
            assertEquals(id, store.save(second, "image/png", "synthetic", listOf("new"), "Title"))
            assertEquals(1, store.entries(collapseAliases = false).size)
            assertEquals(listOf("new"), store.find(first)!!.tags)
            assertEquals("Keep order", store.instructions().single().items[1].text)
        } } finally { context.deleteDatabase(name) }
    }
    @Test fun targetPayloadCannotBeOverwrittenByActivityState() {
        val first = Bundle().apply { putStringArrayList("uris", arrayListOf("content://test/first")) }
        val second = Bundle().apply { putString("query", "gallery state") }
        UiDraft.save(context, first, reuse = false)
        UiDraft.save(context, second, reuse = false)
        try {
            assertNotEquals(first.getString("private_draft"), second.getString("private_draft"))
            assertEquals("content://test/first", UiDraft.restore(context, first)!!.getStringArrayList("uris")!!.single())
        } finally {
            listOf(first, second).forEach { java.io.File(context.filesDir, "ui-drafts/" + it.getString("private_draft")).delete() }
        }
    }
    @Test fun largeDraftRoundTripKeepsBinderPayloadSmall() {
        val original = "text".repeat(300000)
        val state = Bundle().apply { putString("description", original); putStringArrayList("texts", arrayListOf(original)); putIntegerArrayList("textIndices", arrayListOf(0)) }
        UiDraft.save(context, state)
        try {
            assertEquals(setOf("private_draft"), state.keySet())
            val restored = UiDraft.restore(context, state)!!
            assertEquals(original, restored.getString("description"))
            assertEquals(original, restored.getStringArrayList("texts")!!.single())
            assertEquals(listOf(0), restored.getIntegerArrayList("textIndices"))
        } finally { java.io.File(context.filesDir, "ui-drafts/" + state.getString("private_draft")).delete() }
    }
}
