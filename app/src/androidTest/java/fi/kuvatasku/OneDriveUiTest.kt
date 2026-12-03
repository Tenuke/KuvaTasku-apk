package fi.kuvatasku

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo as Node
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Parametrillinen käyttöönoton koe. Ei salasanojen syöttöä tai käyttäjän median lukua. */
class OneDriveUiTest {
    @Test fun openConnectionAndOptionallyStartSignIn() {
        val arguments = InstrumentationRegistry.getArguments()
        val phase = arguments.getString("oneDrivePhase")
        assumeTrue(phase in listOf("prepare", "connect", "verify", "probe", "save", "cold"))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val ui = instrumentation.uiAutomation
        val store = (context.applicationContext as KuvaTaskuApp).store
        val before = store.entries()
        fun find(node: Node?, predicate: (Node) -> Boolean): Node? {
            if(node == null) return null
            if(predicate(node)) return node
            for(index in 0 until node.childCount) find(node.getChild(index), predicate)?.let { return it }
            return null
        }
        fun waitFor(timeout: Long = 20000, predicate: (Node) -> Boolean): Node {
            val end = SystemClock.uptimeMillis() + timeout
            while(SystemClock.uptimeMillis() < end) {
                find(ui.rootInActiveWindow, predicate)?.let { return it }
                SystemClock.sleep(100)
            }
            error("OneDrive-kokeen käyttöliittymäehtoa ei saavutettu; tilitietoja ei tulosteta.")
        }
        fun click(node: Node) {
            var current = node
            while(!current.isClickable && current.parent != null) current = current.parent
            assertTrue(current.performAction(Node.ACTION_CLICK)); instrumentation.waitForIdleSync()
        }
        ui.executeShellCommand("am start -W -f 0x14000000 -n fi.kuvatasku/.GalleryActivity").use {
            java.io.FileInputStream(it.fileDescriptor).use { stream -> stream.readBytes() }
        }
        click(waitFor { it.contentDescription?.toString() == "Lisää vaihtoehtoja" })
        click(waitFor { it.text?.toString() == "Asetukset" })
        click(waitFor { it.text?.toString() == "OneDrive-yhteys" })
        if(phase in listOf("verify", "probe", "save", "cold")) {
            waitFor { it.text?.toString()?.startsWith("Yhdistetty:") == true }
            waitFor { it.text?.toString()?.equals("Valitse kansio", true) == true && it.isEnabled }
        } else {
            waitFor { it.text?.toString() == "Ei yhdistetty" }
            val connect = waitFor { it.text?.toString()?.equals("Yhdistä OneDrive", true) == true && it.isEnabled }
            if(phase == "connect") {
                click(connect)
                waitFor { it.packageName?.toString()?.let { name -> name != "fi.kuvatasku" && name != "com.android.systemui" } == true }
                instrumentation.sendStatus(0, android.os.Bundle().apply { putString("stream", "\nMicrosoft-kirjautuminen avattu; odotetaan käyttäjää.\n") })
                waitFor(300000) { it.packageName?.toString() == "fi.kuvatasku" && it.text?.toString()?.startsWith("Yhdistetty:") == true }
            }
        }
        assertEquals("Paikalliset merkinnät eivät saa muuttua", before, store.entries())
        if(phase == "cold") {
            val account = context.getSharedPreferences("onedrive",android.content.Context.MODE_PRIVATE).getString("account",null)!!
            CloudNotes(context).use { notes ->
                val note = notes.all(account).single { it.item.name == "KuvaTasku-OneDrive-test.png" && it.metadata.tags == listOf("Testikuva","hakukoe") }
                assertEquals("synced",note.state)
            }
            val monitor = instrumentation.addMonitor(CloudMediaActivity::class.java.name,null,false)
            try {
                click(waitFor { it.text?.toString()?.equals("Hae omista pilvimerkinnöistä",true) == true && it.isEnabled })
                val input = waitFor { it.className?.toString() == "android.widget.EditText" }
                assertTrue(input.performAction(Node.ACTION_SET_TEXT,android.os.Bundle().apply { putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"hakukoe") }))
                click(waitFor { it.text?.toString()?.equals("Hae",true) == true && it.isClickable })
                click(waitFor { it.text?.toString() == "KuvaTasku-OneDrive-test.png" })
                waitFor { it.className?.toString() == "android.widget.EditText" && it.text?.toString()?.contains("Testikuva") == true && it.isEnabled }
                instrumentation.runOnMainSync { assertNotNull(monitor.lastActivity) }
            } finally { instrumentation.removeMonitor(monitor) }
        }
        if(phase == "probe" || phase == "save") probeExistingSyntheticFile(phase == "save")
    }
    private fun probeExistingSyntheticFile(saveUi: Boolean = false) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        lateinit var auth: OneDriveAuth
        val initialized = java.util.concurrent.CountDownLatch(1)
        var initialization: Result<Unit>? = null
        instrumentation.runOnMainSync {
            val activity = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).filterIsInstance<OneDriveActivity>().single()
            auth = OneDriveAuth(activity)
            auth.initialize { initialization = it; initialized.countDown() }
        }
        assertTrue(initialized.await(30, java.util.concurrent.TimeUnit.SECONDS)); initialization!!.getOrThrow()
        val acquired = java.util.concurrent.CountDownLatch(1)
        var access: Result<String>? = null
        instrumentation.runOnMainSync { auth.token(true) { access = it; acquired.countDown() } }
        assertTrue(acquired.await(60, java.util.concurrent.TimeUnit.SECONDS))
        val graph = OneDriveGraph(access!!.getOrThrow())
        val preferences = context.getSharedPreferences("onedrive", android.content.Context.MODE_PRIVATE)
        val folder = OneDriveGraph.parseItem(org.json.JSONObject(preferences.getString("folder:${auth.accountKey}", null) ?: error("Valitse ensin kansio")), "")
        // Nimeä käytetään vain erillisen testiaineiston löytämiseen. Kaikki luku-
        // ja kirjoitusoperaatiot tehdään tämän jälkeen jäädytetyillä ID:illä.
        graph.item(folder)
        var page: String? = OneDriveGraph.itemPath(folder) + "/children?\$orderby=lastModifiedDateTime%20desc&\$top=200&\$select=id,name,file,folder,parentReference,eTag,size"
        var discovered: CloudItem? = null
        var pages = 0
        while(page != null && discovered == null && pages++ < 10) {
            val data = graph.json(page)
            val values = data.getJSONArray("value")
            discovered = (0 until values.length()).map { OneDriveGraph.parseItem(values.getJSONObject(it), folder.driveId) }
                .firstOrNull { it.name == "KuvaTasku-OneDrive-test.png" && !it.folder }
            page = data.optString("@odata.nextLink").takeIf { it.isNotBlank() }
        }
        if(discovered == null) {
            val parentId = graph.json(OneDriveGraph.itemPath(folder)).optJSONObject("parentReference")?.optString("id").orEmpty()
            if(parentId.isNotBlank()) {
                val parent = folder.copy(id=parentId)
                val data = graph.json(OneDriveGraph.itemPath(parent) + "/children?\$orderby=lastModifiedDateTime%20desc&\$top=200&\$select=id,name,file,folder,parentReference,eTag,size")
                val values = data.getJSONArray("value")
                discovered = (0 until values.length()).map { OneDriveGraph.parseItem(values.getJSONObject(it),folder.driveId) }
                    .firstOrNull { it.name == "KuvaTasku-OneDrive-test.png" && !it.folder }
            }
        }
        if(discovered == null) {
            // Hakemistovalinnan ja palvelimen listauksen eroa selvitettäessä
            // haetaan vain oman testiaineiston nimeä; muita tiedostonimiä ei tulosteta.
            val matches = graph.json("drives/${android.net.Uri.encode(folder.driveId)}/root/search(q='KuvaTasku-OneDrive-test')")
                .getJSONArray("value")
            val candidates = (0 until matches.length()).map { OneDriveGraph.parseItem(matches.getJSONObject(it),folder.driveId) }
                .filter { it.name.startsWith("KuvaTasku-OneDrive-test",true) && it.mime == "image/png" }
            instrumentation.sendStatus(0, android.os.Bundle().apply { putString("stream", "\nValittu kansio: ${folder.name}; oman testikuvan hakutuloksia: ${candidates.size}.\n") })
            discovered = candidates.singleOrNull()
        }
        val fixture = discovered ?: error("Erillistä testikuvaa ei löytynyt valitun kansion listauksesta tai oman testin nimellä tehdystä hausta")
        val directory = java.io.File(context.cacheDir, "test-cloud-live-${java.util.UUID.randomUUID()}").apply { mkdirs() }
        val expected = java.io.File(context.getExternalFilesDir(null), "onedrive-test-fixtures/KuvaTasku-OneDrive-test.png")
        require(expected.isFile) { "Oma testitiedosto puuttuu laitteelta" }
        val original = java.io.File(directory, "original.png")
        val staged = java.io.File(directory, "staged.png")
        val downloaded = java.io.File(directory, "downloaded.png")
        val probeTags = if("KuvaTasku-pilvikoe" in CloudMetadata.read(expected,fixture.mime).tags) listOf("KuvaTasku-pilvikoe2") else listOf("KuvaTasku-pilvikoe")
        try {
            graph.download(fixture, original)
            val knownTagged = java.io.File(directory,"known-tagged.png")
            expected.copyTo(knownTagged)
            CloudMetadata.write(knownTagged,fixture.mime,CloudMetadata.read(expected,fixture.mime).copy(tags=probeTags))
            require(CloudMetadata.sameBytes(original, expected) || CloudMetadata.sameBytes(original,knownTagged)) { "Pilvitiedosto ei ole täsmälleen oma keinotekoinen testikuva tai sen aiempi testiversio; sitä ei muuteta" }
            val stale = fixture.copy(eTag = "\"KuvaTasku-invalid-${java.util.UUID.randomUUID()}\"")
            val rejected = runCatching { graph.replace(stale, original) }.exceptionOrNull()
            assertTrue("Palvelimen on hylättävä väärä eTag", rejected is OneDriveGraph.GraphFailure && rejected.status == 412)
            graph.download(fixture, downloaded); assertTrue(CloudMetadata.sameBytes(original, downloaded))
            original.copyTo(staged)
            CloudMetadata.write(staged, fixture.mime, CloudMetadata.read(original, fixture.mime).copy(tags = probeTags))
            val updated = graph.replace(fixture, staged)
            assertEquals(fixture.id, updated.id); assertEquals(fixture.driveId, updated.driveId)
            graph.download(updated, downloaded); assertTrue(CloudMetadata.sameBytes(staged, downloaded))
            assertEquals(probeTags, CloudMetadata.read(downloaded, fixture.mime).tags)
            val again = runCatching { graph.replace(fixture, original) }.exceptionOrNull()
            assertTrue("Vanha versio ei saa korvata uudempaa", again is OneDriveGraph.GraphFailure && again.status == 412)
            val candidateIds = if(fixture.id.contains("!")) (0..5).map { fixture.id.substringBefore("!")+"!"+(Int.MAX_VALUE-it) }
                else ('A'..'Z').map { fixture.id.dropLast(1)+it }.filter { it != fixture.id }
            val missing = candidateIds.map { fixture.copy(id=it) }.firstOrNull { candidate ->
                val failure = runCatching { graph.item(candidate) }.exceptionOrNull()
                failure is OneDriveGraph.GraphFailure && failure.status == 404
            } ?: error("Kelvollisen muotoista puuttuvaa testitunnistetta ei löytynyt")
            val absent = runCatching { graph.replace(missing, original) }.exceptionOrNull()
            assertTrue("Puuttuvan tiedoston päivityksen on palautettava 404; tulos: ${(absent as? OneDriveGraph.GraphFailure)?.status}", absent is OneDriveGraph.GraphFailure && absent.status == 404)
            graph.download(updated, downloaded); assertTrue(CloudMetadata.sameBytes(staged, downloaded))
            downloaded.copyTo(expected, overwrite=true)
            if(saveUi) {
                val preview = java.io.File(java.io.File(context.cacheDir,"onedrive-preview").apply { mkdirs() },"test-live-${java.util.UUID.randomUUID()}.png")
                downloaded.copyTo(preview)
                val account = auth.accountKey!!
                CloudNotes(context).use { notes -> CloudMetadata(context,notes).local(account,updated,CloudMetadata.read(downloaded,fixture.mime)) }
                val intent = android.content.Intent(context,CloudMediaActivity::class.java).putExtra("item",CloudNotes.encode(updated).toString())
                    .putExtra("account",account).putExtra("preview",preview.name)
                fun views(view: android.view.View): List<android.view.View> = listOf(view) + if(view is android.view.ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()
                androidx.test.core.app.ActivityScenario.launch<CloudMediaActivity>(intent).use { scenario ->
                    var ready = false
                    val loadDeadline = SystemClock.uptimeMillis()+20000
                    while(!ready && SystemClock.uptimeMillis()<loadDeadline) {
                        scenario.onActivity { activity -> ready = views(activity.window.decorView).filterIsInstance<android.widget.EditText>().single().isEnabled }
                        if(!ready) SystemClock.sleep(100)
                    }
                    assertTrue(ready)
                    scenario.onActivity { activity ->
                        val elements = views(activity.window.decorView)
                        assertEquals(1,elements.filterIsInstance<ZoomImageView>().size)
                        elements.filterIsInstance<android.widget.EditText>().single().setText("Testikuva, hakukoe, Testikuva")
                        elements.filterIsInstance<android.widget.Button>().single { it.text.toString().equals("Tallenna myös OneDriveen",true) }.performClick()
                    }
                    var saved = false
                    val saveDeadline = SystemClock.uptimeMillis()+90000
                    while(!saved && SystemClock.uptimeMillis()<saveDeadline) {
                        scenario.onActivity { activity -> saved = views(activity.window.decorView).filterIsInstance<android.widget.TextView>().any { it.text.toString() == "Tunnisteet tallennettu paikallisesti ja OneDriveen" } }
                        if(!saved) SystemClock.sleep(100)
                    }
                    assertTrue("Sovelluksen pilvitallennus ei valmistunut",saved)
                    scenario.recreate()
                    scenario.onActivity { activity -> assertEquals(listOf("Testikuva","hakukoe"), parseTags(views(activity.window.decorView).filterIsInstance<android.widget.EditText>().single().text.toString())) }
                    val note = CloudNotes(context).use { it.find(account,updated)!! }
                    assertEquals("synced",note.state); assertEquals(listOf("Testikuva","hakukoe"),note.metadata.tags)
                    graph.download(graph.item(updated),downloaded)
                    assertEquals(note.metadata.tags,CloudMetadata.read(downloaded,fixture.mime).tags)
                    val exact = java.io.File(directory,"ui-expected.png")
                    staged.copyTo(exact); CloudMetadata.write(exact,fixture.mime,CloudMetadata.read(staged,fixture.mime).copy(tags=note.metadata.tags))
                    assertTrue(CloudMetadata.sameBytes(exact,downloaded))
                    downloaded.copyTo(expected,overwrite=true)
                }
                preview.delete()
            }
            instrumentation.sendStatus(0, android.os.Bundle().apply { putString("stream", "\nOman testikuvan ID säilyi, väärä/vanha eTag ja puuttuva ID hylättiin, pilven tavut vastaavat valmisteltua tiedostoa.\n") })
        } finally { directory.deleteRecursively() }
    }
}
