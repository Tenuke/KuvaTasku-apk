package fi.kuvatasku

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo as Node
import android.widget.LinearLayout
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

/** Yksi rajattu näyttöasetusten koe. Ei media- tai tietokantamuutoksia. */
class DisplaySettingsTest {
    @Test fun choicesApplyToGridOrderAndThemeAndSurviveRecreation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val ui = instrumentation.uiAutomation
        val settings = AppSettings(context)
        val original = Triple(settings.gridSize, settings.oldestFirst, settings.appearance)
        fun find(node: Node?, predicate: (Node) -> Boolean): Node? {
            if (node == null) return null
            if (predicate(node)) return node
            for (index in 0 until node.childCount) find(node.getChild(index), predicate)?.let { return it }
            return null
        }
        fun waitFor(predicate: (Node) -> Boolean): Node {
            val deadline = SystemClock.uptimeMillis() + 8000
            while (SystemClock.uptimeMillis() < deadline) {
                find(ui.rootInActiveWindow, predicate)?.let { return it }
                SystemClock.sleep(50)
            }
            error("Näyttöasetusten UI-kohdetta ei löytynyt: ${ui.rootInActiveWindow?.packageName}")
        }
        fun click(node: Node) {
            var target = node
            while (!target.isClickable && target.parent != null) target = target.parent
            assertTrue(target.performAction(Node.ACTION_CLICK)); instrumentation.waitForIdleSync()
        }
        fun choose(label: String, value: String) {
            click(waitFor { it.contentDescription?.toString() == label })
            click(waitFor { it.text?.toString()?.equals(value, true) == true })
            waitFor { it.text?.toString()?.equals("$label: $value", true) == true }
        }
        val monitor = instrumentation.addMonitor(SettingsActivity::class.java.name, null, false)
        try {
            ui.executeShellCommand("am start -W -f 0x14000000 -n fi.kuvatasku/.GalleryActivity").use { java.io.FileInputStream(it.fileDescriptor).use { stream -> stream.readBytes() } }
            click(waitFor { it.contentDescription?.toString() == "Lisää vaihtoehtoja" })
            click(waitFor { it.text?.toString() == "Asetukset" })
            click(waitFor { it.text?.toString() == "Näyttöasetukset" })
            waitFor { it.contentDescription?.toString() == "Ruudukon koko" }
            val photos = listOf(GalleryPhoto("content://test/settings/new", "new", "image/png", 2000, "test"), GalleryPhoto("content://test/settings/unknown", "unknown", "image/png", 0, "test"), GalleryPhoto("content://test/settings/old", "old", "image/png", 1000, "test"))
            fun checkColumns() {
                instrumentation.runOnMainSync {
                    val activity = monitor.lastActivity!!
                    val loader = ThumbnailLoader(context.contentResolver)
                    try {
                        val columns = AppSettings(activity).columns
                        val adapter = GalleryAdapter(activity, loader, {}, {})
                        adapter.submit(photos, columns)
                        val row = adapter.getView(1, null, LinearLayout(activity)) as LinearLayout
                        assertEquals(columns, row.childCount)
                    } finally { loader.close() }
                }
            }
            choose("Ruudukon koko", "Pieni"); checkColumns()
            choose("Ruudukon koko", "Suuri"); checkColumns()
            choose("Kuvien järjestys", "Vanhimmat ensin")
            assertEquals(listOf("old", "new", "unknown"), AppSettings(context).order(photos).map { it.name })
            choose("Ulkoasu", "Tumma")
            instrumentation.runOnMainSync { assertTrue(AppColors(monitor.lastActivity!!).dark) }
            if (ui.rootInActiveWindow?.packageName?.toString() == "fi.kuvatasku") ui.takeScreenshot()?.let { bitmap ->
                java.io.FileOutputStream(java.io.File(context.getExternalFilesDir(null), "display-settings-test.png")).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
            choose("Ulkoasu", "Vaalea")
            instrumentation.runOnMainSync { assertFalse(AppColors(monitor.lastActivity!!).dark) }
            choose("Ulkoasu", "Järjestelmän mukainen")
            instrumentation.runOnMainSync { assertEquals(AppColors(context).dark, AppColors(monitor.lastActivity!!).dark) }
            assertEquals(2, AppSettings(context).gridSize)
            assertTrue(AppSettings(context).oldestFirst)
        } finally {
            settings.gridSize = original.first; settings.oldestFirst = original.second; settings.appearance = original.third
            instrumentation.removeMonitor(monitor)
        }
    }
}
