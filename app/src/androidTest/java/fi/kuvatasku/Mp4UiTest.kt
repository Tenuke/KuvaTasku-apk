package fi.kuvatasku

import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore as AndroidMediaStore
import android.view.accessibility.AccessibilityNodeInfo as Node
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer

/** Oma shellin omistama H.264/AAC-testivideo tarvitsee oikean Android-muokkausluvan.
 * save hylkää ja hyväksyy luvan, cold tarkistaa haun/toiston prosessin päätyttyä.
 */
class Mp4UiTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val app get() = context.applicationContext as KuvaTaskuApp
    private val ui get() = instrumentation.uiAutomation
    private fun <T> io(block: () -> T): T = app.io.submit<T> { block() }.get(30, java.util.concurrent.TimeUnit.SECONDS)
    private fun shell(command: String) { ui.executeShellCommand(command).use { java.io.FileInputStream(it.fileDescriptor).use { stream -> stream.readBytes() } } }
    private fun find(node: Node?, test: (Node) -> Boolean): Node? {
        if (node == null) return null
        if (test(node)) return node
        for (i in 0 until node.childCount) find(node.getChild(i), test)?.let { return it }
        return null
    }
    private fun waitFor(test: (Node) -> Boolean): Node {
        val deadline = SystemClock.uptimeMillis() + 10000
        while (SystemClock.uptimeMillis() < deadline) {
            find(ui.rootInActiveWindow, test)?.let { return it }
            SystemClock.sleep(100)
        }
        error("MP4-kokeen UI-kohdetta ei löytynyt: ${ui.rootInActiveWindow?.packageName}")
    }
    private fun click(node: Node) {
        node.performAction(Node.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
        var target = node
        while (!target.isClickable && target.parent != null) target = target.parent
        assertTrue(target.performAction(Node.ACTION_CLICK)); instrumentation.waitForIdleSync()
    }
    private fun text(value: String) = waitFor { it.text?.toString()?.equals(value, true) == true }
    private fun desc(value: String) = waitFor { it.contentDescription?.toString() == value }
    private fun set(label: String, value: String) {
        val field = waitFor { it.contentDescription?.toString() == label && it.className == "android.widget.EditText" }
        assertTrue(field.performAction(Node.ACTION_SET_TEXT, Bundle().apply { putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }))
    }
    private fun gallery() { shell("am start -W -f 0x14000000 -n fi.kuvatasku/.GalleryActivity"); desc("Lisää vaihtoehtoja") }
    private fun permissionButton(id: Int) = waitFor { it.viewIdResourceName == "android:id/button$id" && it.packageName?.toString()?.contains("providers.media") == true }
    private fun bytes(uri: Uri) = context.contentResolver.openInputStream(AndroidMediaStore.setRequireOriginal(uri))!!.use { it.readBytes() }
    private fun packet(uri: Uri): PhotoMetadata {
        val descriptor = context.contentResolver.openFileDescriptor(AndroidMediaStore.setRequireOriginal(uri), "r")!!
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { XmpMetadata.read(Mp4Metadata.read(it.channel)) }
    }
    /** Androidin riippumaton demuxeri tarkistaa molempien raitojen näytteet,
     * aikaleimat, liput ja oleelliset formaattitiedot ennen ja jälkeen tallennuksen. */
    private fun tracks(uri: Uri): List<ByteArray> {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            return (0 until extractor.trackCount).map { track ->
                val result = ByteArrayOutputStream(); val output = DataOutputStream(result)
                val format = extractor.getTrackFormat(track)
                output.writeUTF(format.getString(MediaFormat.KEY_MIME)!!)
                for (key in listOf(MediaFormat.KEY_WIDTH, MediaFormat.KEY_HEIGHT, MediaFormat.KEY_SAMPLE_RATE, MediaFormat.KEY_CHANNEL_COUNT, MediaFormat.KEY_ROTATION)) {
                    if (format.containsKey(key)) { output.writeUTF(key); output.writeInt(format.getInteger(key)) }
                }
                extractor.selectTrack(track); extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val buffer = ByteBuffer.allocate(1024 * 1024)
                while (true) {
                    buffer.clear(); val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    output.writeInt(size); output.writeLong(extractor.sampleTime); output.writeInt(extractor.sampleFlags)
                    val bytes = ByteArray(size); buffer.position(0); buffer.get(bytes); output.write(bytes)
                    extractor.advance()
                }
                extractor.unselectTrack(track); result.toByteArray()
            }
        } finally { extractor.release() }
    }
    @Test fun permissionDenialThenSaveAndColdSearchPreserveVideoAndAudio() {
        val args = InstrumentationRegistry.getArguments()
        val name = args.getString("fixtureName")
        assumeTrue(name?.matches(Regex("KuvaTasku-mp4-ui-[a-f0-9]{6}\\.mp4")) == true)
        val uri = Uri.parse(args.getString("fixtureUri")!!)
        val value = PhotoMetadata(listOf("Mp4hakukoe26"), "Mp4otsikko26", "Mp4selite26 ääkköset 🎬", "Mp4hylly26")
        if (args.getString("mp4Phase") == "save") {
            val before = bytes(uri); val beforeTracks = tracks(uri)
            assertEquals(2, beforeTracks.size)
            val old = io { app.store.find(uri.toString()) }
            gallery(); click(waitFor { it.contentDescription?.toString()?.startsWith(name!!) == true })
            desc("Toista"); shell("input keyevent 4"); click(desc("Kuvan tai videon tiedot"))
            set("Tunnisteet", value.tags.single()); set("Otsikko", value.title); set("Selite", value.description); set("Sijainti", value.location)
            click(text("Tallenna")); click(permissionButton(2))
            text("Muokkauslupaa ei annettu. Mediaa ja tallennettuja tietoja ei muutettu.")
            assertArrayEquals(before, bytes(uri)); io { assertEquals(old, app.store.find(uri.toString())) }
            click(text("Tallenna")); click(permissionButton(1))
            desc("Toista"); shell("input keyevent 4"); desc("Kuvan tai videon tiedot")
            assertEquals(value, packet(uri))
            val afterTracks = tracks(uri)
            assertEquals(beforeTracks.size, afterTracks.size)
            beforeTracks.indices.forEach { assertArrayEquals(beforeTracks[it], afterTracks[it]) }
            io { assertEquals(value, app.store.find(uri.toString())!!.metadata) }
        } else if (args.getString("mp4Phase") == "batch") {
            val imageName = args.getString("imageName")!!
            require(imageName.matches(Regex("KuvaTasku-tag-ui-kt20-[a-f0-9]{6}-1\\.png")))
            val targets = io {
                val video = app.store.find(uri.toString())!!
                listOf(video, app.store.entries().single { it.name == imageName })
            }
            val beforeTracks = tracks(uri)
            gallery()
            val tile = waitFor { it.contentDescription?.toString()?.startsWith(name!!) == true }
            assertTrue(tile.performAction(Node.ACTION_LONG_CLICK))
            click(waitFor { it.contentDescription?.toString()?.startsWith(imageName) == true })
            click(waitFor { it.contentDescription?.toString() == "Lisää tunnisteet" || it.text?.toString()?.equals("Lisää tunnisteet", true) == true })
            set("Lisättävät tunnisteet", "Mp4erä26,Mp4erä26")
            click(text("Tallenna"))
            val returned = waitFor { it.packageName?.toString()?.contains("providers.media") == true || it.contentDescription?.toString() == "Lisää vaihtoehtoja" }
            if (returned.packageName?.toString()?.contains("providers.media") == true) click(permissionButton(1))
            desc("Lisää vaihtoehtoja")
            io {
                val repo = MetadataRepository(context, app.store)
                targets.forEach { old ->
                    val entry = app.store.find(old.uri)!!
                    assertEquals(old.tags.toSet() + "Mp4erä26", entry.tags.toSet())
                    assertEquals(1, entry.tags.count { it == "Mp4erä26" })
                    val embedded = repo.read(TagTarget(entry.uri, entry.mime, entry.name))
                    assertEquals(entry.tags.toSet(), embedded.tags.toSet())
                    assertEquals(old.metadata.copy(tags = emptyList()), embedded.copy(tags = emptyList()))
                }
            }
            val afterTracks = tracks(uri)
            beforeTracks.indices.forEach { assertArrayEquals(beforeTracks[it], afterTracks[it]) }
        } else {
            gallery(); click(desc("Hae kuvien ja videoiden tiedoista"))
            for (term in listOf(value.tags.single(), value.title, "Mp4selite26", value.location)) {
                set("Hakusana", term)
                click(waitFor { it.contentDescription?.toString()?.startsWith(name!!) == true })
                click(desc("Toista")); shell("input keyevent 4"); click(desc("Takaisin galleriaan"))
            }
            assertEquals(value, packet(uri))
            io { assertEquals(value, app.store.find(uri.toString())!!.metadata) }
        }
    }
}
