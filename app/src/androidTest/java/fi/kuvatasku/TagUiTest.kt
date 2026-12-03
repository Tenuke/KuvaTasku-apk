package fi.kuvatasku

import androidx.core.view.accessibility.AccessibilityNodeInfoCompat

import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore as AndroidMediaStore
import android.view.accessibility.AccessibilityNodeInfo as Node
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Erillinen hyväksymiskoe omille 2 PNG:lle ja VideoTestin luomalle MP4:lle.
 * Testi jättää nämä merkinnät kokeiltaviksi; muiden medioiden tietoja ei muuteta.
 * Suorita create, prosessin päättäminen ja verify samalla fixtureId-argumentilla.
 */
class TagUiTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val app get() = context.applicationContext as KuvaTaskuApp
    private val ui get() = instrumentation.uiAutomation
    private fun <T> io(block: () -> T): T = app.io.submit<T> { block() }.get(30, java.util.concurrent.TimeUnit.SECONDS)
    private fun shell(command: String) { ui.executeShellCommand(command).use { java.io.FileInputStream(it.fileDescriptor).use { stream -> stream.readBytes() } } }
    private fun find(node: Node?, predicate: (Node) -> Boolean): Node? {
        if (node == null) return null
        if (predicate(node)) return node
        for (i in 0 until node.childCount) find(node.getChild(i), predicate)?.let { return it }
        return null
    }
    private fun waitFor(predicate: (Node) -> Boolean): Node {
        val end = SystemClock.uptimeMillis() + 8000
        while (SystemClock.uptimeMillis() < end) {
            val root = ui.rootInActiveWindow
            // Androidin tiedostokohtainen kirjoituslupa hyväksytään vain tämän testin
            // itse luomille ja nimen perusteella avatuille kuville.
            if (root?.packageName?.toString() == "com.google.android.providers.media.module") {
                find(root) { it.viewIdResourceName == "android:id/button1" }?.let { click(it) }
            } else find(root, predicate)?.let { return it }
            SystemClock.sleep(100)
        }
        val labels = mutableListOf<String>()
        fun collect(node: Node?) {
            if (node == null) return
            val value = node.text?.toString().orEmpty()
            if (value.isNotEmpty() && (node.packageName?.toString() == "com.google.android.providers.media.module" || value.contains("tallen", true) || value.contains("lu", true) || value.contains("tied", true) || value.contains("000-"))) labels.add(value)
            for (i in 0 until node.childCount) collect(node.getChild(i))
        }
        collect(ui.rootInActiveWindow)
        error("Odotettua UI-kohdetta ei löytynyt. " + ui.rootInActiveWindow?.packageName + ": " + labels.joinToString(" / "))
    }
    private fun click(node: Node) {
        var target = node
        while (!target.isClickable && target.parent != null) target = target.parent
        assertTrue(target.performAction(Node.ACTION_CLICK))
        instrumentation.waitForIdleSync()
    }
    private fun text(value: String) = waitFor {
        var parent: Node? = it
        while (parent != null && !parent.isClickable) parent = parent.parent
        it.text?.toString()?.equals(value, true) == true && parent != null
    }
    private fun set(description: String, value: String) {
        val field = waitFor { it.contentDescription?.toString() == description && it.className == "android.widget.EditText" }
        assertTrue(field.performAction(Node.ACTION_SET_TEXT, Bundle().apply { putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }))
    }
    private fun gallery() { shell("am start -W -f 0x14000000 -n fi.kuvatasku/.GalleryActivity"); waitFor { it.contentDescription?.toString() == "Lisää vaihtoehtoja" } }
    private fun metadata(name: String, video: Boolean = false) {
        click(waitFor { it.contentDescription?.toString()?.startsWith(name) == true })
        if (video) { waitFor { it.contentDescription?.toString() == "Toista" }; shell("input keyevent 4") }
        click(waitFor { it.contentDescription?.toString() == "Kuvan tai videon tiedot" })
        waitFor { it.contentDescription?.toString() == "Tunnisteet" }
    }
    private fun selectTag(name: String) {
        click(text("Valitse tunnisteita"))
        val item = text(name); if (AccessibilityNodeInfoCompat.wrap(item).checked != AccessibilityNodeInfoCompat.CHECKED_STATE_TRUE) click(item)
        click(text("Valitse")); click(text("Tallenna"))
        waitFor { it.contentDescription?.toString() in listOf("Kuvan tai videon tiedot", "Toista") }
    }
    private fun manager() {
        gallery(); click(waitFor { it.contentDescription?.toString() == "Lisää vaihtoehtoja" }); click(text("Hallitse tunnisteita"))
    }
    private fun tag(name: String, count: Int) = text("$name ($count kohdetta)")
    private fun fixture(name: String): Uri {
        val resolver = context.contentResolver
        val uri = resolver.insert(AndroidMediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put("_display_name", name); put("mime_type", "image/png"); put("relative_path", "Pictures/KuvaTasku-tunnistekoe"); put("is_pending", 1)
        })!!
        Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.CYAN); try { resolver.openOutputStream(uri)!!.use { compress(Bitmap.CompressFormat.PNG, 100, it) } } finally { recycle() }
        }
        resolver.update(uri, ContentValues().apply { put("is_pending", 0) }, null, null); return uri
    }
    @Test fun tagSelectionRenameDetachDeleteAndColdSearch() {
        val args = InstrumentationRegistry.getArguments()
        val id = args.getString("fixtureId")
        assumeTrue(id?.matches(Regex("kt20-[a-f0-9]{6}")) == true)
        val original = "000-$id"; val renamed = "$original-uusi"
        val firstName = "KuvaTasku-tag-ui-$id-1.png"; val secondName = "KuvaTasku-tag-ui-$id-2.png"
        val repo = MetadataRepository(context, app.store)
        if (args.getString("phase") == "create") {
            val video = Uri.parse(args.getString("videoUri")!!)
            val videoName = MediaAccess(context.contentResolver).name(video)
            require(videoName.startsWith("KuvaTasku-test-video-"))
            val existing = io { app.store.entries().firstOrNull { it.name == firstName } }
            val first = existing?.let { Uri.parse(it.uri) } ?: fixture(firstName)
            if (PhoneGallery(context).load(emptyList()).none { it.name == secondName }) fixture(secondName)
            io { repo.save(listOf(MetadataTarget(first.toString(), "image/png", firstName, PhotoMetadata(listOf(original), "Tunnistehallinnan testikuva")))) }
            gallery(); metadata(secondName); selectTag(original)
            gallery(); metadata(videoName, true); selectTag(original)
            io { assertEquals(3, app.store.entries().count { entry -> entry.tags.any { it == original } }) }
            shell("input keyevent 4") // Sulje mahdolliset videon toistosäätimet.
            manager(); click(tag(original, 3)); click(text("Nimeä uudelleen"))
            set("Uusi nimi", renamed); click(text("Nimeä uudelleen")); tag(renamed, 3)
            io {
                assertEquals(3, app.store.entries().count { entry -> entry.tags.contains(renamed) })
                assertTrue(app.store.entries().none { entry -> entry.tags.contains(original) })
            }
        } else if (args.getString("phase") == "deleted") {
            // Uusi instrumentointiprosessi tarkistaa myös lopullisen poiston pysyvyyden.
            // Lukitusnäyttö ei estä tätä omiin testimerkintöihin rajattua tietokoetta.
            io {
                assertTrue(app.store.tagNames().none { it == original || it == renamed })
                val entries = listOf(firstName, secondName).map { name -> app.store.entries().single { it.name == name } } + app.store.entries().single { PhoneGallery(context).key(it.uri) == PhoneGallery(context).key(args.getString("videoUri")!!) }
                entries.forEach { entry ->
                    assertTrue(entry.tags.none { it == original || it == renamed })
                    assertTrue(repo.read(TagTarget(entry.uri, entry.mime, entry.name)).tags.none { it == original || it == renamed })
                    context.contentResolver.openAssetFileDescriptor(Uri.parse(entry.uri), "r")!!.close()
                }
                assertEquals("Tunnistehallinnan testikuva", entries.first().title)
            }
        } else {
            val entries = io { app.store.entries().filter { entry -> entry.tags.contains(renamed) } }
            assertEquals(3, entries.size)
            gallery(); click(waitFor { it.contentDescription?.toString() == "Hae kuvien ja videoiden tiedoista" }); set("Hakusana", renamed)
            entries.forEach { entry -> waitFor { it.contentDescription?.toString()?.startsWith(entry.name) == true } }
            metadata(firstName)
            click(text("Irrota tunniste tästä kohteesta")); click(text(renamed)); click(text("Tallenna"))
            waitFor { it.contentDescription?.toString() == "Kuvan tai videon tiedot" }
            io { assertEquals(2, app.store.entries().count { entry -> entry.tags.contains(renamed) }); assertTrue(app.store.entries().first { it.name == firstName }.tags.isEmpty()) }
            manager(); click(tag(renamed, 2)); click(text("Poista tunniste kaikilta")); click(text("Poista tunniste kaikilta"))
            waitFor { it.text?.toString() == "Poistetaanko tunniste kaikilta?" }; click(text("Peruuta"))
            io { assertEquals(2, app.store.entries().count { entry -> entry.tags.contains(renamed) }) }
            click(text("Poista tunniste kaikilta")); click(text("Poista tunniste"))
            waitFor { it.text?.toString() == "Hallitse tunnisteita" }
            io {
                assertTrue(app.store.tagNames().none { it == renamed || it == original })
                entries.forEach { entry ->
                    val expectedTags = entry.tags.filterNot { it == original || it == renamed }.toSet()
                    assertEquals(expectedTags, app.store.find(entry.uri)!!.tags.toSet())
                    assertEquals(expectedTags, repo.read(TagTarget(entry.uri, entry.mime, entry.name)).tags.toSet())
                    context.contentResolver.openAssetFileDescriptor(Uri.parse(entry.uri), "r")!!.close()
                }
                assertEquals("Tunnistehallinnan testikuva", app.store.entries().first { it.name == firstName }.title)
            }
        }
    }
}
