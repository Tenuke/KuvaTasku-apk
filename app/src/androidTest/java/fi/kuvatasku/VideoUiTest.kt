package fi.kuvatasku

import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo as Node
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Erillinen UI-hyväksymiskoe vain nimeltä osoitetulle itse luodulle testivideolle.
 * Testi ei tyhjennä tietokantaa eikä muuta muiden medioiden merkintöjä.
 */
class VideoUiTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val ui get() = instrumentation.uiAutomation
    private fun shell(command: String) { ui.executeShellCommand(command).use { java.io.FileInputStream(it.fileDescriptor).use { stream -> stream.readBytes() } } }
    private fun find(node: Node?, predicate: (Node) -> Boolean): Node? {
        if (node == null) return null
        if (predicate(node)) return node
        for (i in 0 until node.childCount) find(node.getChild(i), predicate)?.let { return it }
        return null
    }
    private fun waitFor(predicate: (Node) -> Boolean): Node {
        val end = SystemClock.uptimeMillis() + 7000
        while (SystemClock.uptimeMillis() < end) {
            find(ui.rootInActiveWindow, predicate)?.let { return it }
            SystemClock.sleep(100)
        }
        error("Odotettua UI-kohdetta ei löytynyt")
    }
    private fun click(node: Node) {
        var target = node
        while (!target.isClickable && target.parent != null) target = target.parent
        assertTrue(target.performAction(Node.ACTION_CLICK))
    }
    private fun set(description: String, value: String) {
        val field = waitFor { it.contentDescription?.toString() == description && it.className == "android.widget.EditText" }
        assertTrue(field.performAction(Node.ACTION_SET_TEXT, Bundle().apply { putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }))
    }
    @Test fun artificialVideoAcceptance() {
        val args = InstrumentationRegistry.getArguments()
        val name = args.getString("fixtureName")
        assumeTrue(name?.startsWith("KuvaTasku-test-video-") == true)
        shell("am start -W -f 0x14000000 -n fi.kuvatasku/.GalleryActivity")
        if (args.getString("phase") == "save") {
            click(waitFor { it.contentDescription?.toString()?.startsWith(name!!) == true })
            click(waitFor { it.contentDescription?.toString() == "Toista" })
            shell("input keyevent 4")
            click(waitFor { it.contentDescription?.toString() == "Kuvan tai videon tiedot" })
            waitFor { it.text?.toString() == "Videon tiedot" }
            set("Tunnisteet", "Testivideo,hakukoe")
            set("Otsikko", "Videokoe18"); set("Selite", "Toistokoe18"); set("Sijainti", "Testihylly18")
            click(waitFor { it.text?.toString()?.equals("Tallenna", true) == true })
            waitFor { it.contentDescription?.toString() == "Toista" }
            shell("input keyevent 4")
            waitFor { it.text?.toString()?.contains("Testivideo") == true }
        } else {
            click(waitFor { it.contentDescription?.toString() == "Hae kuvien ja videoiden tiedoista" })
            for (term in listOf("Testivideo", "hakukoe", "Videokoe18", "Toistokoe18", "Testihylly18")) {
                set("Hakusana", term)
                val tile = waitFor { it.contentDescription?.toString()?.startsWith(name!!) == true }
                click(tile)
                click(waitFor { it.contentDescription?.toString() == "Toista" })
                shell("input keyevent 4")
                click(waitFor { it.contentDescription?.toString() == "Takaisin galleriaan" })
            }
        }
    }
}
