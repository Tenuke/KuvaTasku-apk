package fi.kuvatasku

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo as Node
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Vaiheen 6 erilliset UI-kokeet. Vain nimetty keinotekoinen kuva ja omat merkinnät.
 * Verkkoyhteydet, päivitysasennus ja oikeuden peruminen tehdään ajurista vaiheiden välissä.
 */
class LocalAcceptanceTest {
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
        val end = SystemClock.uptimeMillis() + 10000
        while (SystemClock.uptimeMillis() < end) {
            val root = ui.rootInActiveWindow
            // Tässä testissä vain nimen perusteella avattu oma testikuva saa kirjoitusluvan.
            if (root?.packageName?.toString() == "com.google.android.providers.media.module") {
                find(root) { it.viewIdResourceName == "android:id/button1" }?.let { click(it) }
            } else find(root, test)?.let { return it }
            SystemClock.sleep(100)
        }
        error("Paikallisen hyväksymiskokeen UI-kohdetta ei löytynyt: ${ui.rootInActiveWindow?.packageName}")
    }
    private fun text(value: String) = try { waitFor { it.text?.toString()?.equals(value, true) == true } } catch (e: Exception) { error("Puuttuva teksti $value; ${e.message}") }
    private fun desc(value: String) = waitFor { it.contentDescription?.toString() == value }
    private fun click(node: Node) {
        node.performAction(Node.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
        var target = node
        while (!target.isClickable && target.parent != null) target = target.parent
        assertTrue(target.performAction(Node.ACTION_CLICK)); instrumentation.waitForIdleSync()
    }
    private fun set(label: String, value: String) {
        val field = waitFor { it.contentDescription?.toString() == label && it.className == "android.widget.EditText" }
        assertTrue(field.performAction(Node.ACTION_SET_TEXT, Bundle().apply { putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }))
    }
    private fun gallery() { shell("am start -W -f 0x14000000 -n fi.kuvatasku/.GalleryActivity"); desc("Lisää vaihtoehtoja") }
    private fun openMetadata(uri: String, name: String): android.app.Activity {
        gallery()
        val intent = Intent(context, MetadataActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
            putStringArrayListExtra("uris", arrayListOf(uri)); putStringArrayListExtra("mimes", arrayListOf("image/png")); putStringArrayListExtra("names", arrayListOf(name))
        }
        val monitor = instrumentation.addMonitor(MetadataActivity::class.java.name, null, false)
        try {
            instrumentation.runOnMainSync { context.startActivity(intent) }
            return monitor.waitForActivityWithTimeout(5000) ?: error("Tietonäkymä ei avautunut")
        } finally { instrumentation.removeMonitor(monitor) }
    }
    @Test fun cachedFieldsRemainVisibleWhenImageIsUnavailable() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("localPhase") == "missing")
        val uri = "content://fi.kuvatasku.unavailable/local-acceptance"
        val expected = PhotoMetadata(listOf("Paikallinen-hakukoe"), "Puuttuvan testikuvan otsikko", "Puuttuvan testikuvan selite", "Testihylly")
        io { app.store.save(uri, "image/png", "KuvaTasku-offline-missing.png", expected.tags, expected.title, expected.description, expected.location) }
        val activity = openMetadata(uri, "KuvaTasku-offline-missing.png")
        waitFor { it.contentDescription?.toString() == "Otsikko" && it.text?.toString() == expected.title }
        waitFor { it.contentDescription?.toString() == "Selite" && it.text?.toString() == expected.description }
        waitFor { it.contentDescription?.toString() == "Sijainti" && it.text?.toString() == expected.location }
        waitFor { it.contentDescription?.toString() == "Tunnisteet" && it.text?.toString() == expected.tags.single() }
        assertFalse(text("Tallenna").isEnabled)
        instrumentation.runOnMainSync { activity.recreate() }
        waitFor { it.contentDescription?.toString() == "Otsikko" && it.text?.toString() == expected.title }
        assertFalse(text("Tallenna").isEnabled)
        io { assertEquals(expected, app.store.find(uri)!!.metadata) }
    }

    @Test fun offlineImageAcceptanceAndPermissionLoss() {
        val args = InstrumentationRegistry.getArguments(); val phase = args.getString("localPhase")
        assumeTrue(phase in listOf("prepare", "cold", "denied", "restored"))
        val name = args.getString("imageName")!!
        require(name.startsWith("KuvaTasku-offline-"))
        val uri = args.getString("imageUri")!!
        val title = "Offlineotsikko-20261128"
        val description = "Offlineselite-20261128 " + "Pitkä suomenkielinen selite, ääkköset ja säilyvä järjestys. ".repeat(35)
        val location = "Offlinehylly-20261128"
        if (phase == "prepare") {
            val previous = io { app.store.entries().filter { it.uri != uri } }
            gallery()
            click(waitFor { it.contentDescription?.toString()?.startsWith(name) == true })
            click(desc("Kuvan tai videon tiedot"))
            set("Tunnisteet", "Testikuva,hakukoe,Offlinekoe-20261128")
            set("Otsikko", title); set("Selite", description); set("Sijainti", location)
            click(desc("Otsikko")) // Avaa oikea näppäimistö; Tallenna pysyy saavutettavana.
            click(text("Tallenna")); desc("Kuvan tai videon tiedot")
            io {
                val saved = app.store.find(uri)!!
                assertEquals(description, saved.description)
                assertEquals(previous, app.store.entries().filter { it.uri != uri })
                val embedded = MetadataRepository(context, app.store).read(TagTarget(uri, "image/png", name))
                assertEquals(saved.tags.toSet(), embedded.tags.toSet())
                assertEquals(saved.metadata.copy(tags = emptyList()), embedded.copy(tags = emptyList()))
            }
        } else if (phase == "denied") {
            assertEquals(android.content.pm.PackageManager.PERMISSION_DENIED, context.checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES))
            assertThrows(SecurityException::class.java) { context.contentResolver.openInputStream(Uri.parse(uri))?.close() }
            openMetadata(uri, name)
            waitFor { it.contentDescription?.toString() == "Otsikko" && it.text?.toString() == title }
            waitFor { it.contentDescription?.toString() == "Selite" && it.text?.toString() == description }
            assertFalse(text("Tallenna").isEnabled)
            io { assertEquals(title, app.store.find(uri)!!.title); assertEquals(description, app.store.find(uri)!!.description) }
        } else {
            gallery(); click(desc("Hae kuvien ja videoiden tiedoista"))
            for (query in listOf("Testikuva", "hakukoe", title, "Offlineselite-20261128", location)) {
                set("Hakusana", query)
                click(waitFor { it.contentDescription?.toString()?.startsWith(name) == true })
                click(desc("Takaisin galleriaan"))
            }
            set("Hakusana", "Ei-osumia-paikallinen-20261128-zzzz")
            text("Ei kuvia tällä hakusanalla")
            set("Hakusana", "")
            val before = io { app.store.entries() }
            click(desc("Lisää vaihtoehtoja")); click(text("Valitse kuva tai video tiedostosta"))
            waitFor { it.packageName?.toString()?.contains("documentsui") == true }
            shell("input keyevent 4"); desc("Lisää vaihtoehtoja")
            io { assertEquals(before, app.store.entries()); assertEquals(description, app.store.find(uri)!!.description) }
            if (phase == "restored") {
                openMetadata(uri, name)
                waitFor { it.contentDescription?.toString() == "Otsikko" && it.text?.toString() == title }
                assertTrue(text("Tallenna").isEnabled)
            }
        }
    }
}
