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
import java.util.UUID

/** Omat PNG:t, videoiden keinotekoiset viitteet ja erillinen tietokanta. Ei käyttäjän aineistoa. */
class TagManagementTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val resolver get() = context.contentResolver
    private val old = PhotoMetadata(listOf("Yhteinen", "Säilytä"), "Otsikko", "Selite", "hylly 3")
    private fun image(): Uri {
        val uri = resolver.insert(AndroidMediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put("_display_name", "KuvaTasku-tag-test-${UUID.randomUUID()}.png"); put("mime_type", "image/png")
            put("relative_path", "Pictures/KuvaTasku-eristetty-koe"); put("is_pending", 1)
        })!!
        try {
            Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888).apply {
                eraseColor(android.graphics.Color.GREEN)
                try { resolver.openOutputStream(uri)!!.use { compress(Bitmap.CompressFormat.PNG, 100, it) } } finally { recycle() }
            }
            resolver.update(uri, ContentValues().apply { put("is_pending", 0) }, null, null)
            return uri
        } catch (error: Throwable) { resolver.delete(uri, null, null); throw error }
    }
    private fun bytes(uri: String) = resolver.openInputStream(AndroidMediaStore.setRequireOriginal(Uri.parse(uri)))!!.use { it.readBytes() }
    private fun isolated(test: (MediaStore, MetadataRepository, TagOperations, List<MetadataTarget>) -> Unit) {
        val name = "test-tag-${UUID.randomUUID()}.db"
        val root = File(context.cacheDir, "test-tag-${UUID.randomUUID()}")
        val images = mutableListOf<Uri>()
        instrumentation.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.ACCESS_MEDIA_LOCATION)
        try {
            MediaStore(context, name).use { store ->
                val repo = MetadataRepository(context, store, root)
                val targets = List(2) { val uri = image().also { images.add(it) }; MetadataTarget(uri.toString(), "image/png", "test.png", old) } +
                    MetadataTarget("content://test/video/tag-management", "video/webm", "test.webm", old)
                repo.save(targets)
                test(store, repo, TagOperations(store, repo), targets)
            }
        } finally {
            images.forEach { resolver.delete(it, null, null) }; root.deleteRecursively(); context.deleteDatabase(name)
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }
    @Test fun renameMixedGroupSurvivesReopenAndPreservesFieldsAndIdentity() = isolated { db, repo, tags, targets ->
        val ids = db.entries().associate { it.uri to it.id }
        tags.change("yhteinen", " Uudistettu ", targets.map { it.uri }.toSet())
        MediaStore(context, db.databaseName).use { reopened ->
            assertEquals(listOf("Säilytä", "Uudistettu"), reopened.tagNames())
            assertEquals(3, reopened.entries("uudistettu").size); assertTrue(reopened.entries("Yhteinen").isEmpty())
            targets.forEach { target ->
                val entry = reopened.find(target.uri)!!
                assertEquals(ids[target.uri], entry.id)
                assertEquals(old.copy(tags = listOf("Säilytä", "Uudistettu")), entry.metadata.copy(tags = entry.tags.sorted()))
                assertEquals(setOf("Säilytä", "Uudistettu"), repo.read(TagTarget(target.uri, target.mime, target.name)).tags.toSet())
            }
        }
    }
    @Test fun detachOneThenDeleteEverywhereKeepsMediaAndOtherMetadata() = isolated { db, repo, tags, targets ->
        val first = targets.first()
        repo.save(listOf(first.copy(metadata = old.copy(tags = listOf("Säilytä")))))
        assertEquals(2, tags.affected("yhteinen").size)
        assertTrue(db.find(targets[1].uri)!!.tags.contains("Yhteinen"))
        tags.change("yhteinen", null, targets.drop(1).map { it.uri }.toSet())
        assertEquals(3, db.entries().size)
        assertEquals(listOf("Säilytä"), db.tagNames())
        targets.forEach { assertEquals(old.copy(tags = listOf("Säilytä")), repo.read(TagTarget(it.uri, it.mime, it.name))) }
        targets.take(2).forEach { assertTrue(bytes(it.uri).isNotEmpty()) }
    }
    @Test fun collisionsAndInvalidNamesDoNotChangeDatabaseOrFiles() = isolated { db, _, tags, targets ->
        val original = bytes(targets[0].uri)
        listOf("SÄILYTÄ", " ", "a,b", "a\nb").forEach { replacement ->
            assertThrows(IllegalArgumentException::class.java) { tags.change("yhteinen", replacement, targets.map { it.uri }.toSet()) }
        }
        assertEquals(3, db.entries("yhteinen").size); assertArrayEquals(original, bytes(targets[0].uri))
    }
    @Test fun failedCommitRestoresImagesCatalogAndVideoTogether() = isolated { db, _, tags, targets ->
        val before = targets.take(2).map { bytes(it.uri) }
        assertThrows(IllegalStateException::class.java) {
            tags.change("yhteinen", "Peruttava", targets.map { it.uri }.toSet()) { error("simuloitu virhe") }
        }
        assertEquals(3, db.entries("yhteinen").size); assertTrue(db.entries("peruttava").isEmpty())
        assertFalse(db.tagNames().contains("Peruttava"))
        targets.take(2).forEachIndexed { i, target -> assertArrayEquals(before[i], bytes(target.uri)) }
    }
    @Test fun missingImageAndStaleScopeAbortEntireChange() = isolated { db, _, tags, targets ->
        val before = bytes(targets[0].uri)
        assertThrows(IllegalArgumentException::class.java) { tags.change("yhteinen", null, setOf(targets[0].uri)) }
        val missing = "content://media/external/images/media/9223372036854775806"
        db.save(missing, "image/png", "missing.png", listOf("Yhteinen"))
        val scope = targets.map { it.uri }.toSet() + missing
        assertThrows(Exception::class.java) { tags.change("yhteinen", null, scope) }
        assertEquals(4, db.entries("yhteinen").size); assertArrayEquals(before, bytes(targets[0].uri))
    }
    @Test fun tagChangePreservesConflictingDatabaseAndFileTextsIndependently() = isolated { db, repo, tags, targets ->
        val first = targets.first()
        db.save(first.uri, first.mime, first.name, old.tags, "Paikallinen otsikko", "Paikallinen selite", "Paikallinen sijainti")
        tags.change("yhteinen", "Uusittu", targets.map { it.uri }.toSet())
        val cached = db.find(first.uri)!!
        assertEquals("Paikallinen otsikko", cached.title); assertEquals("Paikallinen selite", cached.description); assertEquals("Paikallinen sijainti", cached.location)
        val embedded = repo.read(TagTarget(first.uri, first.mime, first.name))
        assertEquals(old.title, embedded.title); assertEquals(old.description, embedded.description); assertEquals(old.location, embedded.location)
        assertTrue(cached.tags.contains("Uusittu")); assertTrue(embedded.tags.contains("Uusittu"))
    }
    @Test fun caseOnlyRenameUpdatesBothFilesAndCatalogWithoutDuplicates() = isolated { db, repo, tags, targets ->
        tags.change("yhteinen", "YHTEINEN", targets.map { it.uri }.toSet())
        assertEquals(1, db.tagNames().count { searchKey(it) == "yhteinen" })
        targets.forEach {
            assertTrue(db.find(it.uri)!!.tags.contains("YHTEINEN"))
            assertTrue(repo.read(TagTarget(it.uri, it.mime, it.name)).tags.contains("YHTEINEN"))
        }
    }
}
