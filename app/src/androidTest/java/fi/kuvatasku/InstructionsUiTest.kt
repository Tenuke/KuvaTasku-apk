package fi.kuvatasku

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

/** Erillinen koe luo vain omat PNG:t; MP4 tulee VideoTestin keepFixture-ajosta.
 * Aja create, päätä sovellusprosessi ja aja verify samalla fixtureId:llä.
 */
class InstructionsUiTest {
    @Test fun optionalCoverSelectRecreateReplaceRemoveAndSave() {
        val fixture = InstrumentationRegistry.getArguments().getString("collectionFixture")
        assumeTrue(fixture?.matches(Regex("[a-f0-9]{6}")) == true)
        val first = this.fixture("Kansi-a-$fixture.png")
        val second = this.fixture("Kansi-b-$fixture.png")
        val title = "Kansikoe-$fixture"
        val targets = listOf(CollectionItem(first.toString(), "image/png", "a.png"), CollectionItem(second.toString(), "image/png", "b.png"))
        val before = listOf(first, second).map { context.contentResolver.openInputStream(it)!!.use { stream -> stream.readBytes() } }
        io { app.store.saveCollection("cover-$fixture", title, "", "", emptyList(), targets, null) }
        val monitor = instrumentation.addMonitor(InstructionsActivity::class.java.name, null, false)
        try {
            gallery(); click(desc("Lisää vaihtoehtoja")); click(text("Kokoelmat"))
            val activity = monitor.waitForActivityWithTimeout(5000) ?: error("Kokoelmat eivät avautuneet")
            click(text("Kokoelma: $title (2)")); click(action("Muokkaa kokoelmaa"))
            click(action("Valitse tai vaihda kansikuva")); click(text("Kokoelman kuvista")); click(text("1. a.png"))
            instrumentation.runOnMainSync { activity.recreate() }
            desc("Kansikuva"); click(action("Tallenna kokoelma")); text(title)
            io { assertEquals(first.toString(), app.store.instructions(title).single().cover!!.uri) }
            click(action("Muokkaa kokoelmaa")); click(action("Valitse tai vaihda kansikuva")); click(text("Kokoelman kuvista")); click(text("2. b.png"))
            click(action("Tallenna kokoelma")); text(title)
            io { assertEquals(second.toString(), app.store.instructions(title).single().cover!!.uri) }
            click(action("Muokkaa kokoelmaa")); click(action("Poista kansikuva")); click(action("Tallenna kokoelma")); text(title)
            io { assertNull(app.store.instructions(title).single().cover); assertEquals(targets, app.store.instructions(title).single().items) }
            click(action("Muokkaa kokoelmaa")); click(action("Valitse tai vaihda kansikuva")); click(text("Kokoelman kuvista")); click(text("1. a.png"))
            click(action("Tallenna kokoelma")); text(title)
            click(desc("Takaisin")); text("Kokoelmat"); desc("Kansikuva")
            before.forEachIndexed { index, bytes -> assertArrayEquals(bytes, context.contentResolver.openInputStream(listOf(first, second)[index])!!.use { it.readBytes() }) }
        } finally { instrumentation.removeMonitor(monitor) }
    }

    @Test fun optionalCoverColdOpenAndMissingFile() {
        val fixture = InstrumentationRegistry.getArguments().getString("collectionFixture")
        assumeTrue(fixture?.matches(Regex("[a-f0-9]{6}")) == true && InstrumentationRegistry.getArguments().getString("phase") == "coldCover")
        val title = "Kansikoe-$fixture"
        gallery(); click(desc("Lisää vaihtoehtoja")); click(text("Kokoelmat")); click(text("Kokoelma: $title (2)")); desc("Kansikuva")
        val saved = io { app.store.instructions(title).single() }
        assertNotNull(saved.cover)
        // Poistetaan vain tämän testin itse luoma PNG, ei käyttäjän aineistoa.
        context.contentResolver.delete(Uri.parse(saved.cover!!.uri), null, null)
        click(desc("Takaisin")); click(text("Kokoelma: $title (2)"))
        text("Kansikuva puuttuu tai lukuoikeus on menetetty.")
        click(action("Muokkaa kokoelmaa")); set("Selite", "Kansi puuttuu, tiedot säilyvät")
        click(action("Tallenna kokoelma")); text(title)
        io { assertEquals(saved.cover, app.store.instructions(title).single().cover); assertEquals(saved.items, app.store.instructions(title).single().items) }
    }
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val app get() = context.applicationContext as KuvaTaskuApp
    private val ui get() = instrumentation.uiAutomation
    private fun <T> io(block: () -> T): T = app.io.submit<T> { block() }.get(30, java.util.concurrent.TimeUnit.SECONDS)
    private fun shell(value: String) { ui.executeShellCommand(value).use { java.io.FileInputStream(it.fileDescriptor).use { stream -> stream.readBytes() } } }
    private fun find(node: Node?, predicate: (Node) -> Boolean): Node? {
        if (node == null) return null
        if (predicate(node)) return node
        for (i in 0 until node.childCount) find(node.getChild(i), predicate)?.let { return it }
        return null
    }
    private fun waitFor(predicate: (Node) -> Boolean): Node {
        val deadline = SystemClock.uptimeMillis() + 10000
        while (SystemClock.uptimeMillis() < deadline) {
            find(ui.rootInActiveWindow, predicate)?.let { return it }
            SystemClock.sleep(100)
        }
        error("Ohjekokeen UI-kohdetta ei löytynyt; ikkuna=${ui.rootInActiveWindow?.packageName}")
    }
    private fun click(node: Node) {
        val description = node.contentDescription?.toString()
        val value = node.text?.toString()
        node.performAction(Node.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
        instrumentation.waitForIdleSync()
        // Lomakkeen uudelleenrakennus ja vieritys voivat vanhentaa solmun.
        // Hae sama nimetty painike uudelleen ennen painalluksen uusimista.
        repeat(3) { attempt ->
            val current = if (attempt == 0) node else waitFor {
                if (!description.isNullOrEmpty()) it.contentDescription?.toString() == description
                else it.text?.toString() == value
            }
            current.refresh()
            var target = current
            while (!target.isClickable && target.parent != null) target = target.parent
            if (target.performAction(Node.ACTION_CLICK)) { instrumentation.waitForIdleSync(); return }
            SystemClock.sleep(150)
        }
        error("Painallus epäonnistui: ${description ?: value}")
    }
    private fun text(value: String) = try { waitFor { it.text?.toString()?.equals(value, true) == true } } catch (e: Exception) { error("Puuttuva teksti: $value; ${e.message}") }
    private fun action(value: String) = waitFor { it.className == "android.widget.Button" && it.isClickable && it.text?.toString()?.equals(value, true) == true }
    private fun desc(value: String) = waitFor { it.contentDescription?.toString() == value }
    private fun set(value: String, content: String) {
        val field = waitFor { it.contentDescription?.toString() == value && it.className == "android.widget.EditText" }
        assertTrue(field.performAction(Node.ACTION_SET_TEXT, Bundle().apply { putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, content) }))
    }
    private fun gallery() { shell("am start -W -f 0x14000000 -n fi.kuvatasku/.GalleryActivity"); desc("Lisää vaihtoehtoja") }

    @Test fun textCollectionEditReorderRecreateAndDetach() {
        val fixture = InstrumentationRegistry.getArguments().getString("collectionFixture")
        assumeTrue(fixture?.matches(Regex("[a-f0-9]{6}")) == true)
        val title = "Kokoelmakoe-$fixture"
        val first = "Talvisäilytys-$fixture\nIrrota polttoaineletku."
        val second = "Varaosat-$fixture"
        val monitor = instrumentation.addMonitor(InstructionsActivity::class.java.name, null, false)
        try {
            gallery(); click(desc("Lisää vaihtoehtoja")); click(text("Kokoelmat"))
            val activity = monitor.waitForActivityWithTimeout(5000) ?: error("Kokoelmat eivät avautuneet")
            click(text("Uusi kokoelma")); set("Otsikko", title)
            click(text("Lisää teksti")); set("Tekstikohta 1", first)
            click(text("Lisää teksti")); set("Tekstikohta 2", second)
            instrumentation.runOnMainSync { activity.recreate() }
            waitFor { it.contentDescription?.toString() == "Tekstikohta 1" && it.text?.toString() == first }
            waitFor { it.contentDescription?.toString() == "Tekstikohta 2" && it.text?.toString() == second }
            click(desc("Siirrä kohta 2 ylös")); click(action("Tallenna kokoelma")); text(title)
            io { assertEquals(listOf(second, first), app.store.instructions(title).single().items.map { it.text }) }
            click(text("Avaa kohta 1")); text(second); click(text("Seuraava")); text(first)
            click(desc("Takaisin")); click(action("Muokkaa kokoelmaa"))
            set("Tekstikohta 2", "$first\nTarkista öljy.")
            click(desc("Irrota kohta 1")); click(action("Tallenna kokoelma")); text(title)
            io {
                val saved = app.store.instructions(title).single()
                assertEquals(listOf("$first\nTarkista öljy."), saved.items.map { it.text })
                assertTrue(saved.media.isEmpty())
            }
        } finally { instrumentation.removeMonitor(monitor) }
    }

    @Test fun textCollectionColdSearchAndView() {
        val fixture = InstrumentationRegistry.getArguments().getString("collectionFixture")
        assumeTrue(fixture?.matches(Regex("[a-f0-9]{6}")) == true && InstrumentationRegistry.getArguments().getString("phase") == "coldText")
        gallery(); click(desc("Hae kuvien ja videoiden tiedoista")); set("Hakusana", "Talvisäilytys-$fixture")
        click(text("Kokoelma: Kokoelmakoe-$fixture (1)")); click(text("Avaa kohta 1"))
        text("Talvisäilytys-$fixture\nIrrota polttoaineletku.\nTarkista öljy.")
    }
    private fun fixture(name: String): Uri {
        val resolver = context.contentResolver
        val uri = resolver.insert(AndroidMediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put("_display_name", name); put("mime_type", "image/png"); put("relative_path", "Pictures/KuvaTasku-ohjekoe"); put("is_pending", 1)
        })!!
        Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.MAGENTA)
            try { resolver.openOutputStream(uri)!!.use { compress(Bitmap.CompressFormat.PNG, 100, it) } } finally { recycle() }
        }
        resolver.update(uri, ContentValues().apply { put("is_pending", 0) }, null, null); return uri
    }
    @Test fun createReorderAndColdSearchDetachWithoutDeletingMedia() {
        val args = InstrumentationRegistry.getArguments(); val fixtureId = args.getString("fixtureId")
        assumeTrue(fixtureId?.matches(Regex("ohje-[a-f0-9]{6}")) == true)
        assumeTrue(args.getString("phase") in listOf("create", "verify"))
        val title = "Ohjekoe-$fixtureId"
        if (args.getString("phase") == "create") {
            val video = Uri.parse(args.getString("videoUri")!!)
            val videoName = MediaAccess(context.contentResolver).name(video)
            require(videoName.startsWith("KuvaTasku-test-video-"))
            val firstName = "$title-a.png"; val secondName = "$title-b.png"
            val photos = PhoneGallery(context).load(emptyList())
            val first = photos.firstOrNull { it.name == firstName }?.let { Uri.parse(it.uri) } ?: fixture(firstName)
            val second = photos.firstOrNull { it.name == secondName }?.let { Uri.parse(it.uri) } ?: fixture(secondName)
            val before = listOf(first, second, video).associateWith { context.contentResolver.openInputStream(it)!!.use { stream -> stream.readBytes() } }
            gallery(); click(desc("Lisää vaihtoehtoja")); click(text("Kokoelmat"))
            if (io { app.store.instructions(title).isEmpty() }) {
            click(text("Uusi kokoelma"))
            set("Otsikko", title); set("Selite", "Vivuston järjestys $fixtureId"); set("Sijainti", "Ohjehylly-$fixtureId"); set("Tunnisteet pilkuilla", "Ohjetunniste-$fixtureId")
            click(text("Liitä galleriasta"))
            for (name in listOf(firstName, secondName, videoName)) click(waitFor { it.contentDescription?.toString()?.startsWith(name) == true })
            click(text("Liitä"))
            click(desc("Siirrä kohta 1 alas")); click(action("Tallenna kokoelma")); text(title)
            } else click(text("Kokoelma: $title (3)"))
            val saved = io { app.store.instructions(title).single() }
            assertEquals(3, saved.media.size)
            assertEquals(firstName, saved.media[0].name) // Galleria: uusin b, sitten a; vaihto siirtää a:n ensimmäiseksi.
            assertEquals(secondName, saved.media[1].name)
            assertTrue(saved.media[2].mime.startsWith("video/"))
            before.forEach { (uri, bytes) -> assertArrayEquals(bytes, context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }) }
            // Toisen ohjeen jaetun median liitos on tallennustason vertailukohde.
            io { app.store.saveInstruction("shared-$fixtureId", "Jaettu-$fixtureId", "", "", emptyList(), saved.media.map { TagTarget(it.uri, it.mime, it.name) }) }
            click(text("Avaa kohta 1")); desc("Takaisin"); click(desc("Takaisin")); text(title)
            click(text("Avaa kohta 3")); click(waitFor { it.contentDescription?.toString() == "Toista" }); shell("input keyevent 4"); click(desc("Takaisin")); text(title)
        } else {
            val saved = io { app.store.instructions(title).single() }
            assertEquals(3, saved.media.size)
            gallery(); click(desc("Hae kuvien ja videoiden tiedoista")); set("Hakusana", "Ohjetunniste-$fixtureId")
            click(text("Kokoelma: $title (3)")); text(title)
            click(action("Muokkaa kokoelmaa")); click(desc("Irrota kohta 1")); click(action("Tallenna kokoelma")); text(title)
            io {
                assertEquals(saved.media.drop(1).map { it.id }, app.store.instructions(title).single().media.map { it.id })
                assertEquals(saved.media.map { it.id }, app.store.instructions("Jaettu-$fixtureId").single().media.map { it.id })
                saved.media.forEach { assertNotNull(app.store.find(it.uri)) }
            }
            saved.media.forEach { context.contentResolver.openAssetFileDescriptor(Uri.parse(it.uri), "r")!!.use { } }
        }
    }

    @Test fun missingImageKeepsOrderAndDraftSurvivesActivityRecreation() {
        val args = InstrumentationRegistry.getArguments(); val fixtureId = args.getString("fixtureId")
        assumeTrue(fixtureId?.matches(Regex("ohje-[a-f0-9]{6}")) == true && args.getString("phase") == "edge")
        val title = "Puuttuva-$fixtureId"
        val missing = TagTarget("content://fi.kuvatasku.missing/$fixtureId", "image/png", "Puuttuva testikuva")
        val shared = io { app.store.instructions("Jaettu-$fixtureId").single() }
        val real = shared.media.first()
        io { app.store.saveInstruction("missing-$fixtureId", title, "Alkuperäinen selite", "", emptyList(), listOf(missing, TagTarget(real.uri, real.mime, real.name))) }
        val monitor = instrumentation.addMonitor(InstructionsActivity::class.java.name, null, false)
        try {
            gallery(); click(desc("Lisää vaihtoehtoja")); click(text("Kokoelmat"))
            val activity = monitor.waitForActivityWithTimeout(5000) ?: error("Ohjenäkymää ei avattu")
            click(text("Kokoelma: $title (2)")); click(text("Avaa kohta 1"))
            text("Kuva puuttuu tai sen lukuoikeus on menetetty. Kokoelma säilyy.")
            click(text("Seuraava")); text("2 / 2"); click(desc("Takaisin")); text(title)
            // Kuvakaappaus sisältää vain tämän kokeen tekstit ja oman keinotekoisen PNG:n.
            SystemClock.sleep(300)
            ui.takeScreenshot()?.let { bitmap ->
                java.io.FileOutputStream(java.io.File(context.getExternalFilesDir(null), "ohjekoe-$fixtureId.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
            click(action("Muokkaa kokoelmaa")); set("Selite", "Tallentamaton-$fixtureId")
            instrumentation.runOnMainSync { activity.recreate() }
            waitFor { it.contentDescription?.toString() == "Selite" && it.text?.toString() == "Tallentamaton-$fixtureId" }
            click(desc("Takaisin")); click(text("Jatka muokkausta"))
            click(desc("Takaisin")); click(text("Hylkää")); text("Kokoelmat")
            io {
                val saved = app.store.instructions(title).single()
                assertEquals("Alkuperäinen selite", saved.description)
                assertEquals(listOf(missing.uri, real.uri), saved.media.map { it.uri })
                assertEquals(shared.media.map { it.id }, app.store.instructions("Jaettu-$fixtureId").single().media.map { it.id })
            }
        } finally { instrumentation.removeMonitor(monitor) }
    }
}
