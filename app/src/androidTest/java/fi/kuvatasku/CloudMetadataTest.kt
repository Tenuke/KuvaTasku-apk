package fi.kuvatasku

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.UUID

class CloudMetadataTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private class Server(private val file: File) : CloudGateway {
        var current = CloudItem("drive", "item", "fixture.jpg", "image/jpeg", false, "v1", file.length())
        var puts = 0
        var missing = false
        var loseResponse = false
        var failDownload = false
        override fun item(item: CloudItem): CloudItem { if(missing) throw OneDriveGraph.GraphFailure(404); return current }
        override fun download(item: CloudItem, output: File, maximum: Long, thumbnail: Boolean) { item(item); if(failDownload) { output.writeText("partial"); throw IOException("download failed") }; file.copyTo(output, true) }
        override fun replace(item: CloudItem, staged: File): CloudItem {
            if(item.eTag != current.eTag) throw OneDriveGraph.GraphFailure(412)
            item(item); puts++; staged.copyTo(file, true); current = current.copy(eTag = "v${puts+1}", size = file.length())
            if(loseResponse) throw IOException("Simulated lost response")
            return current
        }
    }
    private fun isolated(test: (CloudNotes, CloudMetadata, Server, File, File) -> Unit) {
        val id = UUID.randomUUID().toString(); val directory = File(context.cacheDir, "test-cloud-$id").apply { mkdirs() }
        val dbName = "test-cloud-$id.db"
        val source = File(directory, "server.jpg")
        val bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.CYAN) }
        source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }; bitmap.recycle()
        ExifInterface(source).apply { setLatLong(60.0, 25.0); setAttribute(ExifInterface.TAG_ARTIST, "Synthetic test artist"); saveAttributes() }
        CloudMetadata.write(source, "image/jpeg", PhotoMetadata(listOf("old"), "Title", "Description", "Shelf"))
        CloudNotes(context, dbName).use { notes ->
            val root = File(directory, "edits")
            try { test(notes, CloudMetadata(context, notes, true, root), Server(source), source, directory) }
            finally { context.deleteDatabase(dbName); directory.deleteRecursively() }
        }
    }
    @Test fun preservedMediaAndAccountScopedNotesSurviveReopen() = isolated { notes, repository, server, source, dir ->
        val before = BitmapFactory.decodeFile(source.path).let { it.getPixel(10,10).also { _ -> it.recycle() } }
        repository.local("account-A", server.current, PhotoMetadata(listOf("new")))
        repository.local("account-B", server.current, PhotoMetadata(listOf("other")))
        val saved = repository.upload("account-A", server.current, server)
        assertEquals("synced", saved.state); assertEquals(1, server.puts)
        assertEquals(PhotoMetadata(listOf("new"), "Title", "Description", "Shelf"), CloudMetadata.read(source, "image/jpeg"))
        val after = BitmapFactory.decodeFile(source.path); assertEquals(before, after.getPixel(10,10)); after.recycle()
        ExifInterface(source).let { assertEquals("Synthetic test artist", it.getAttribute(ExifInterface.TAG_ARTIST)); assertArrayEquals(doubleArrayOf(60.0,25.0), it.latLong!!, 0.00001) }
        assertEquals(listOf("other"), notes.find("account-B", server.current)!!.metadata.tags)
        CloudNotes(context, notes.databaseName).use { reopened -> assertEquals(saved, reopened.find("account-A", server.current)) }
    }
    @Test fun missingAndConcurrentChangeNeverWriteOrLoseLocalTags() = isolated { notes, repository, server, _, _ ->
        val original = server.current
        repository.local("account", original, PhotoMetadata(listOf("local")))
        server.current = original.copy(eTag="changed")
        assertTrue(runCatching { repository.upload("account", original, server) }.isFailure)
        server.missing = true
        assertTrue(runCatching { repository.upload("account", original, server) }.isFailure)
        assertEquals(0, server.puts); assertEquals(listOf("local"), notes.find("account", original)!!.metadata.tags)
    }
    @Test fun lostResponseIsVerifiedWithoutSecondWriteAndUnknownResultBlocksNewDraft() = isolated { notes, repository, server, source, _ ->
        val original = server.current
        repository.local("account", original, PhotoMetadata(listOf("local")))
        server.loseResponse = true
        assertTrue(runCatching { repository.upload("account", original, server) }.isFailure)
        val pending = notes.find("account", original)!!; assertEquals("uncertain", pending.state)
        assertTrue(runCatching { repository.local("account", original, PhotoMetadata(listOf("different"))) }.isFailure)
        val verified = repository.reconcile(pending, server)
        assertEquals("synced", verified.state); assertEquals(1, server.puts)
        repository.local("account", server.current, PhotoMetadata(listOf("another")))
        assertTrue(runCatching { repository.upload("account", server.current, server) }.isFailure)
        CloudMetadata.write(source, "image/jpeg", PhotoMetadata(listOf("remote")))
        server.current = server.current.copy(eTag="external-change")
        assertTrue(runCatching { repository.reconcile(notes.find("account", original)!!, server) }.isFailure)
        assertEquals("uncertain", notes.find("account", original)!!.state)
        val rebased = repository.rebase("account", original, server)
        assertEquals(setOf("remote", "another"), rebased.metadata.tags.toSet()); assertEquals("local", rebased.state)
        assertEquals(2, server.puts)
    }
    @Test fun failedPreparationLeavesNoCopiesAndKeepsDraft() = isolated { notes, repository, server, _, directory ->
        repository.local("account", server.current, PhotoMetadata(listOf("keep")))
        server.failDownload = true
        repeat(2) { assertTrue(runCatching { repository.upload("account", server.current, server) }.isFailure) }
        assertTrue(java.io.File(directory, "edits").listFiles().orEmpty().isEmpty())
        assertEquals(listOf("keep"), notes.find("account", server.current)!!.metadata.tags)
        assertEquals(0, server.puts)
    }

    @Test fun unverifiedCloudWritesRemainDisabled() = isolated { notes, _, server, _, dir ->
        val repository = CloudMetadata(context, notes, false, File(dir,"disabled"))
        repository.local("account", server.current, PhotoMetadata(listOf("local")))
        assertTrue(runCatching { repository.upload("account", server.current, server) }.isFailure)
        assertEquals(0, server.puts); assertEquals("local", notes.find("account", server.current)!!.state)
    }
}
