package fi.kuvatasku

import android.Manifest
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore as AndroidMediaStore
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

/** Vain itse luotuja kuvia, tietokantoja ja palautushakemistoja. Ei käyttäjän aineistoa. */
class MetadataTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val resolver get() = context.contentResolver
    private val sample = PhotoMetadata(listOf("Testikuva", "hakukoe", "Ääkkönen"), "Satunnainen testikuva", "Selite & <testi> 📷\nuusi rivi", "varasto / hylly 3")

    @Test fun xmpPreservesOtherPropertiesAndLanguagesAndEscapesText() {
        val packet = """<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"><rdf:Description xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:other="https://example.invalid/test" other:keep="säilytä"><dc:title><rdf:Alt><rdf:li xml:lang="fi">Vanha suomi</rdf:li><rdf:li xml:lang="x-default">Old</rdf:li></rdf:Alt></dc:title><dc:rights>Copyright test</dc:rights></rdf:Description></rdf:RDF></x:xmpmeta>"""
        val result = XmpMetadata.write(packet, sample)
        assertEquals(sample, XmpMetadata.read(result))
        val parsed = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(java.io.ByteArrayInputStream(result.toByteArray(Charsets.UTF_8)))
        val owner = parsed.getElementsByTagNameNS("http://www.w3.org/1999/02/22-rdf-syntax-ns#", "Description").item(0) as org.w3c.dom.Element
        assertEquals("säilytä", owner.getAttributeNS("https://example.invalid/test", "keep"))
        assertTrue(result.contains("Vanha suomi")); assertTrue(result.contains("Copyright test"))
        val related = packet.replace("<dc:rights>", "<other:related><rdf:Description><dc:title>Related asset title</dc:title></rdf:Description></other:related><dc:rights>")
        assertTrue(XmpMetadata.write(related, sample).contains("Related asset title"))
        assertEquals(PhotoMetadata(), XmpMetadata.read(XmpMetadata.write(result, PhotoMetadata())))
        assertThrows(Exception::class.java) { XmpMetadata.write("<!DOCTYPE x [<!ENTITY e SYSTEM 'file:///secret'>]><x>&e;</x>", sample) }
    }
    @Test fun migratesVersionOneAndSearchesEveryFieldAfterReopen() {
        val name = "test-migration-${UUID.randomUUID()}.db"
        val uri = "content://test/1"
        try {
            context.openOrCreateDatabase(name, 0, null).use { db ->
                db.execSQL("CREATE TABLE media(id TEXT PRIMARY KEY,uri TEXT NOT NULL UNIQUE,mime TEXT NOT NULL,name TEXT NOT NULL)")
                db.execSQL("CREATE TABLE tags(tag_key TEXT PRIMARY KEY,name TEXT NOT NULL)")
                db.execSQL("CREATE TABLE media_tags(media_id TEXT NOT NULL REFERENCES media(id),tag_key TEXT NOT NULL REFERENCES tags(tag_key),PRIMARY KEY(media_id,tag_key))")
                db.execSQL("INSERT INTO media VALUES('old',?,'image/png','test.png')", arrayOf(uri))
                db.execSQL("INSERT INTO tags VALUES('vanha','Vanha')"); db.execSQL("INSERT INTO media_tags VALUES('old','vanha')"); db.version = 1
            }
            MediaStore(context, name).use { db ->
                assertEquals(listOf("Vanha"), db.find(uri)!!.tags)
                assertEquals("old", db.save(uri, "image/png", "test.png", sample.tags, sample.title, sample.description, sample.location))
                db.addTagsToMany(listOf(TagTarget(uri, "image/png", "test.png")), listOf("yhteinen"))
            }
            MediaStore(context, name).use { db ->
                listOf("HAKUKOE", "satunnainen", "<testi>", "HYLLY 3").forEach { assertEquals(it, 1, db.entries(it).size) }
                assertEquals(sample.title, db.find(uri)!!.title)
                db.save(uri, "image/png", "test.png", emptyList(), "", "", "", allowEmpty = true)
                assertEquals(PhotoMetadata(), db.find(uri)!!.metadata)
            }
        } finally { context.deleteDatabase(name) }
    }

    private fun fixture(mime: String): Uri {
        val uri = resolver.insert(AndroidMediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put("_display_name", "KuvaTasku-metadata-${UUID.randomUUID()}" + if (mime == "image/jpeg") ".jpg" else if (mime == "image/png") ".png" else ".webp")
            put("mime_type", mime); put("relative_path", "Pictures/KuvaTasku-eristetty-koe"); put("is_pending", 1)
        })!!
        try {
            val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
            for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) bitmap.setPixel(x, y, Color.rgb(x * 3, y * 4, (x + y) * 2))
            resolver.openOutputStream(uri)!!.use { bitmap.compress(if (mime == "image/jpeg") Bitmap.CompressFormat.JPEG else if (mime == "image/png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.WEBP_LOSSLESS, 95, it) }; bitmap.recycle()
            resolver.update(uri, ContentValues().apply { put("is_pending", 0) }, null, null)
            return uri
        } catch (error: Throwable) { resolver.delete(uri, null, null); throw error }
    }
    private fun bytes(uri: Uri) = resolver.openInputStream(AndroidMediaStore.setRequireOriginal(uri))!!.use { it.readBytes() }
    private fun <T> isolated(test: (MediaStore, MetadataRepository, File, MutableList<Uri>) -> T): T {
        val name = "test-files-${UUID.randomUUID()}.db"
        val root = File(context.cacheDir, "test-metadata-${UUID.randomUUID()}")
        val uris = mutableListOf<Uri>()
        instrumentation.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.ACCESS_MEDIA_LOCATION)
        try { return MediaStore(context, name).use { test(it, MetadataRepository(context, it, root), root, uris) } }
        finally { uris.forEach { resolver.delete(it, null, null) }; root.deleteRecursively(); context.deleteDatabase(name); instrumentation.uiAutomation.dropShellPermissionIdentity() }
    }
    @Test fun videoMetadataIsLocalSurvivesReopenAndMissingMedia() = isolated { db, repo, root, _ ->
        // Tarkoituksella puuttuva video: hakutiedot säilyvät ilman tiedoston avausta.
        val uri = "content://test/video/1"
        val image = "content://test/image/old"
        db.save(image, "image/png", "old.png", listOf("vanha"))
        repo.save(listOf(MetadataTarget(uri, "video/webm", "test.webm", sample)))
        assertEquals(sample.copy(tags = sample.tags.sorted()), repo.read(TagTarget(uri, "video/webm", "test.webm")).let { it.copy(tags = it.tags.sorted()) })
        MediaStore(context, db.databaseName).use { reopened ->
            listOf("hakukoe", "satunnainen", "<testi>", "hylly 3").forEach { assertEquals(1, reopened.entries(it).size) }
            assertEquals(listOf("vanha"), reopened.find(image)!!.tags)
            assertTrue(PhoneGallery(context).load(reopened.entries()).any { it.storageUri == uri && it.isVideo })
        }
        assertTrue(root.listFiles().orEmpty().isEmpty())
        assertThrows(IllegalStateException::class.java) {
            repo.save(listOf(MetadataTarget(uri, "video/webm", "test.webm", PhotoMetadata(listOf("peruttuvideotunniste"))))) { error("simuloitu virhe") }
        }
        assertEquals(1, db.entries("hakukoe").size)
        assertTrue(db.entries("peruttuvideotunniste").isEmpty())
    }

    @Test fun mixedImageVideoBatchRollsBackFilesAndDatabaseTogether() = isolated { db, repo, _, uris ->
        val image = fixture("image/png").also { uris.add(it) }
        val before = bytes(image)
        val video = "content://test/video/2"
        val targets = listOf(MetadataTarget(image.toString(), "image/png", "test.png", sample), MetadataTarget(video, "video/webm", "test.webm", sample))
        assertThrows(IllegalStateException::class.java) { repo.save(targets) { error("simuloitu virhe") } }
        assertArrayEquals(before, bytes(image)); assertTrue(db.entries().isEmpty())
        repo.save(targets)
        assertEquals(2, db.entries("hakukoe").size)
        assertEquals(sample, repo.read(TagTarget(image.toString(), "image/png", "test.png")))
    }

    @Test fun jpegPngWebpRoundTripPreservesPixelsExifAndIndependentDatabaseCopy() = isolated { db, repo, _, uris ->
        listOf("image/jpeg", "image/png", "image/webp").forEach { mime ->
            val uri = fixture(mime).also { uris.add(it) }
            resolver.openFileDescriptor(uri, "rw")!!.use { fd ->
                ExifInterface(fd.fileDescriptor).apply { setAttribute(ExifInterface.TAG_MAKE, "KuvaTasku test"); setAttribute(ExifInterface.TAG_ORIENTATION, "6"); setLatLong(60.123, 25.456); saveAttributes() }
            }
            val before = bytes(uri); val bitmap = BitmapFactory.decodeByteArray(before, 0, before.size)
            repo.save(listOf(MetadataTarget(uri.toString(), mime, "test", sample)))
            assertEquals(sample, repo.read(TagTarget(uri.toString(), mime, "test")))
            assertEquals(sample.copy(tags = sample.tags.sorted()), db.find(uri.toString())!!.metadata.copy(tags = db.find(uri.toString())!!.tags.sorted()))
            val after = bytes(uri); val updated = BitmapFactory.decodeByteArray(after, 0, after.size)
            assertTrue(bitmap.sameAs(updated)); bitmap.recycle(); updated.recycle()
            resolver.openInputStream(AndroidMediaStore.setRequireOriginal(uri))!!.use { input ->
                val exif = ExifInterface(input)
                assertEquals("KuvaTasku test", exif.getAttribute(ExifInterface.TAG_MAKE)); assertEquals("6", exif.getAttribute(ExifInterface.TAG_ORIENTATION))
                assertEquals(60.123, exif.latLong!![0], 0.00001)
            }
            repo.save(listOf(MetadataTarget(uri.toString(), mime, "test", PhotoMetadata())))
            assertEquals(PhotoMetadata(), repo.read(TagTarget(uri.toString(), mime, "test")))
        }
    }
    @Test fun databaseFailureRestoresEveryOriginalByteAndExistingEntries() = isolated { db, repo, _, uris ->
        repeat(2) { uris.add(fixture("image/png")) }
        val before = uris.map(::bytes)
        uris.forEach { db.save(it.toString(), "image/png", "test", listOf("vanha"), "Vanha otsikko") }
        assertThrows(IllegalStateException::class.java) { repo.save(uris.map { MetadataTarget(it.toString(), "image/png", "test", sample) }) { error("Simuloitu tietokantavirhe") } }
        uris.forEachIndexed { index, uri -> assertArrayEquals(before[index], bytes(uri)); assertEquals(listOf("vanha"), db.find(uri.toString())!!.tags); assertEquals("Vanha otsikko", db.find(uri.toString())!!.title) }
    }
    @Test fun unsupportedOrMissingImageCannotChangeEarlierImageOrDatabase() = isolated { db, repo, _, uris ->
        val uri = fixture("image/png").also { uris.add(it) }; val before = bytes(uri)
        assertThrows(IllegalArgumentException::class.java) { repo.save(listOf(MetadataTarget(uri.toString(), "image/gif", "test", sample))) }
        val missing = fixture("image/png"); resolver.delete(missing, null, null)
        assertThrows(Exception::class.java) { repo.save(listOf(MetadataTarget(uri.toString(), "image/png", "test", sample), MetadataTarget(missing.toString(), "image/png", "missing", sample))) }
        assertArrayEquals(before, bytes(uri)); assertTrue(db.entries().isEmpty())
    }
    @Test fun batchAdditionPreservesIndependentTexts() = isolated { db, repo, _, uris ->
        val uri = fixture("image/png").also { uris.add(it) }.toString()
        repo.save(listOf(MetadataTarget(uri, "image/png", "synthetic", sample)))
        db.save(uri, "image/png", "synthetic", sample.tags, "Local title", "Local description", "Local location")
        repo.save(listOf(repo.withAddedTags(TagTarget(uri, "image/png", "synthetic"), listOf("added"))))
        assertEquals("Local title", db.find(uri)!!.title)
        assertEquals("Local description", db.find(uri)!!.description)
        assertEquals("Local location", db.find(uri)!!.location)
        assertEquals(sample.title, repo.read(TagTarget(uri, "image/png", "synthetic")).title)
        assertTrue(db.find(uri)!!.tags.contains("added"))
    }

    @Test fun interruptedCleanupNeverRestoresFromAlreadyDeletedBackup() = isolated { db, repo, root, uris ->
        val uri = fixture("image/png").also { uris.add(it) }
        val before = bytes(uri)
        root.mkdirs()
        // Palautus on valmis, mutta prosessi päättyi ensimmäisen kopion poiston
        // jälkeen. Jäljellä oleva valmistelukopio pitää voida siivota uudelleen.
        File(root, "remaining.staged").writeText("staged")
        val files = org.json.JSONArray().put(org.json.JSONObject()
            .put("uri", uri.toString()).put("backup", "deleted.original").put("staged", "remaining.staged"))
        File(root, "pending.json").writeText(org.json.JSONObject()
            .put("id", "restored-cleanup").put("started", 1).put("restored", true).put("files", files).toString())
        MetadataRepository(context, db, root).recover()
        repo.recover()
        assertArrayEquals(before, bytes(uri))
        assertFalse(File(root, "pending.json").exists())
        assertFalse(File(root, "remaining.staged").exists())
        repo.save(listOf(MetadataTarget(uri.toString(), "image/png", "test", sample)))
        assertEquals(sample, repo.read(TagTarget(uri.toString(), "image/png", "test")))
    }

    @Test fun restartRecoversInterruptedWriteButKeepsCommittedWrite() = isolated { db, repo, root, uris ->
        val uri = fixture("image/png").also { uris.add(it) }; val before = bytes(uri)
        fun interrupted(id: String) {
            root.mkdirs(); File(root, "backup.original").writeBytes(before)
            resolver.openOutputStream(uri, "wt")!!.use { it.write("kesken".toByteArray()) }
            val files = org.json.JSONArray().put(org.json.JSONObject().put("uri", uri.toString()).put("backup", "backup.original").put("staged", "unused.staged"))
            File(root, "pending.json").writeText(org.json.JSONObject().put("id", id).put("started", 1).put("files", files).toString())
        }
        interrupted("not-committed")
        MetadataRepository(context, db, root).recover()
        assertArrayEquals(before, bytes(uri)); assertFalse(File(root, "pending.json").exists())
        interrupted("committed")
        db.writableDatabase.execSQL("INSERT INTO file_commits VALUES('committed')")
        repo.recover()
        assertArrayEquals("kesken".toByteArray(), bytes(uri)); assertFalse(File(root, "backup.original").exists())
    }
}
