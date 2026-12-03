package fi.kuvatasku

import android.app.AlertDialog
import android.os.Bundle
import android.widget.*
import org.json.JSONArray
import java.io.File
import java.util.UUID

/** Explicit account-scoped bulk editor. Cloud commits are individually verified, never retried blindly. */
class CloudBatchActivity : ThemedActivity() {
    private val app get() = application as KuvaTaskuApp
    private lateinit var auth: OneDriveAuth
    private lateinit var status: TextView
    private lateinit var list: ListView
    private lateinit var root: LinearLayout
    private val selected = linkedSetOf<Int>()
    private var values = emptyList<CloudItem>()
    private var account = ""
    private var busy = false
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        account = intent.getStringExtra("account").orEmpty()
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 60, 24, 40) }
        root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
            val ime = insets.getInsets(android.view.WindowInsets.Type.ime())
            view.setPadding(24 + bars.left, bars.top, 24 + bars.right, maxOf(bars.bottom, ime.bottom)); insets
        }
        fun button(label: String, action: () -> Unit) { root.addView(Button(this).apply { text = label; setOnClickListener { if (!busy) action() } }) }
        button("Takaisin") { finish() }
        status = TextView(this).apply { text = getString(R.string.cloud_batch_intro) }; root.addView(status)
        button("Lisää yhteiset tunnisteet") { edit("add") }
        button("Nimeä tunniste uudelleen") { edit("rename") }
        button("Poista tunniste") { edit("delete") }
        button("Tallenna valitut myös OneDriveen") { upload(false) }
        list = ListView(this).apply { choiceMode = ListView.CHOICE_MODE_MULTIPLE }; root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        auth = OneDriveAuth(this)
        auth.initialize { result -> runOnUiThread {
            if (!isDestroyed) { result.onFailure { status.text = it.message }; load() }
        } }
        onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { if (!busy) finish() }
    }
    private fun load() {
        app.io.execute {
            val result = runCatching { CloudNotes(this).use { notes ->
                intent.getStringExtra("items")?.let { encoded -> JSONArray(encoded).let { array -> (0 until array.length()).map { OneDriveGraph.parseItem(array.getJSONObject(it), "") } } }
                    ?: notes.all(account).map { it.item }
            } }
            runOnUiThread { if (!isDestroyed) result.onSuccess {
                values = it; selected.clear()
                list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_multiple_choice, values.map { item -> item.name })
                if (intent.hasExtra("items")) values.indices.forEach { index -> selected.add(index); list.setItemChecked(index, true) }
                list.setOnItemClickListener { _, _, index, _ -> if (!busy) { if (!selected.add(index)) selected.remove(index) } }
            }.onFailure { status.text = it.message } }
        }
    }
    private fun edit(mode: String) {
        if (selected.isEmpty()) { status.text = getString(R.string.cloud_batch_choose); return }
        val input = EditText(this).apply { hint = if (mode == "add") "Tunnisteet pilkuilla" else "Nykyinen tunniste" }
        val replacement = EditText(this).apply { hint = getString(R.string.cloud_batch_new_tag) }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(input); if (mode == "rename") addView(replacement) }
        AlertDialog.Builder(this).setTitle("Muuta valittujen pilvimerkintöjen tunnisteita").setView(box)
            .setNegativeButton(R.string.peruuta, null).setPositiveButton("Tallenna paikallisesti") { _, _ ->
                val old = input.text.toString().trim(); val new = replacement.text.toString().trim()
                if (old.isBlank() || (mode == "rename" && new.isBlank())) { status.text = getString(R.string.cloud_batch_tag_required); return@setPositiveButton }
                if (mode != "add" && (parseTags(old).size != 1 || (mode == "rename" && parseTags(new).size != 1))) { status.text = getString(R.string.cloud_batch_single_tag); return@setPositiveButton }
                val targets = selected.map { values[it] }
                busy = true
                auth.token { readToken ->
                app.io.execute {
                    val result = runCatching { CloudNotes(this).use { notes -> synchronized(CloudMetadata.lock) {
                        val changed = targets.map { item ->
                            val note = notes.find(account, item) ?: run {
                                require(auth.accountKey == account) { "Kirjaudu alkuperäiselle tilille." }
                                val graph = OneDriveGraph(readToken.getOrThrow())
                                val current = graph.item(item)
                                require(CloudMetadata.supported(current.mime)) { "Avaa ensin ${item.name} ja tallenna merkinnät paikallisesti." }
                                val temporary = File(cacheDir, "cloud-batch-${UUID.randomUUID()}")
                                try {
                                    graph.download(current, temporary, 250000000)
                                    check(graph.item(current).eTag == current.eTag) { "Tiedosto muuttui latauksen aikana." }
                                    CloudNote(account, current, CloudMetadata.read(temporary, current.mime), "local")
                                } finally { temporary.delete() }
                            }
                            require(note.state == "local" || note.state == "synced") { "Selvitä ensin tiedoston ${item.name} keskeneräinen tallennus." }
                            val tags = when (mode) {
                                "add" -> parseTags((note.metadata.tags + parseTags(old)).joinToString(","))
                                "rename" -> parseTags(note.metadata.tags.map { if (searchKey(it) == searchKey(old)) new else it }.joinToString(","))
                                else -> note.metadata.tags.filter { searchKey(it) != searchKey(old) }
                            }
                            note.copy(metadata = note.metadata.copy(tags = tags), state = "local", revision = UUID.randomUUID().toString())
                        }
                        val db = notes.writableDatabase; db.beginTransaction()
                        try { changed.forEach(notes::put); db.setTransactionSuccessful() } finally { db.endTransaction() }
                    } } }
                    runOnUiThread { if (!isDestroyed) { busy = false; status.text = result.fold({ "Valittujen tunnisteet tallennettu paikallisesti. Pilvitallennus on erillinen valinta." }, { it.message }) } }
                }
                }
            }.show()
    }
    private fun upload(consented: Boolean) {
        if (selected.isEmpty()) { status.text = getString(R.string.cloud_batch_choose); return }
        if (auth.accountKey != account) { status.text = getString(R.string.cloud_batch_original_account); return }
        if (!consented) {
            AlertDialog.Builder(this).setTitle("Päivitetäänkö valitut OneDrive-tiedostot?")
                .setMessage("Tiedostot tallennetaan yksitellen. Virhe pysäyttää erän; jo valmistuneet muutokset säilyvät. Alkuperäisten tiedostojen muut metatiedot säilytetään.")
                .setNegativeButton(R.string.peruuta, null).setPositiveButton("Jatka") { _, _ -> upload(true) }.show(); return
        }
        busy = true
        status.text = getString(R.string.cloud_batch_uploading)
        auth.token(true) { token -> runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            if (token.isFailure) { busy = false; status.text = getString(R.string.cloud_batch_permission); return@runOnUiThread }
            val targets = selected.map { values[it] }
            app.io.execute {
                var completed = 0
                val result = runCatching { CloudNotes(this).use { notes ->
                    val repository = CloudMetadata(this, notes); val graph = OneDriveGraph(token.getOrThrow())
                    targets.forEach { item ->
                        val note = notes.find(account, item) ?: error("Avaa ensin ${item.name} ja tallenna merkinnät paikallisesti.")
                        require(note.state == "local" || note.state == "synced") { "Selvitä ensin tiedoston ${item.name} keskeneräinen tallennus sen katselunäkymässä." }
                        if (note.state == "local") repository.upload(account, note.item, graph)
                        completed++
                    }
                } }
                runOnUiThread { if (!isDestroyed) { busy = false; status.text = getString(R.string.cloud_batch_result, completed, targets.size, result.exceptionOrNull()?.message ?: getString(R.string.cloud_batch_verified)) } }
            }
        } }
    }
}
