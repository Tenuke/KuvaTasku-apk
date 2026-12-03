package fi.kuvatasku

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.Gravity
import android.view.WindowInsets
import android.widget.*
import android.window.OnBackInvokedDispatcher
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/** Vapaaehtoinen pilviselain. Paikallisen gallerian tietokantaan tai mediaan ei
 * kosketa yhdistettäessä, kansioita selattaessa tai yhteyttä katkaistaessa. */
class OneDriveActivity : ThemedActivity() {
    private lateinit var auth: OneDriveAuth
    private lateinit var body: LinearLayout
    private lateinit var status: TextView
    private val worker = Executors.newSingleThreadExecutor()
    private val thumbnails = Executors.newFixedThreadPool(2)
    private val parents = mutableListOf<CloudItem>()
    private var folder: CloudItem? = null
    private var nextPage: String? = null
    private val items = mutableListOf<CloudItem>()
    private var generation = 0
    private val selection = linkedMapOf<String, CloudItem>()
    private var busy = false
    private var message = ""
    private val preferences get() = getSharedPreferences("onedrive", Context.MODE_PRIVATE)
    private val colors get() = AppColors(this)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        auth = OneDriveAuth(this)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        busy = true; render()
        runCatching { auth.initialize { result -> runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            busy = false; message = result.exceptionOrNull()?.message.orEmpty(); render()
        } } }.onFailure { busy = false; message = getString(R.string.onedrive_kirjautumista_ei_voitu_alustaa); render() }
    }
    private fun back() {
        if (parents.isNotEmpty() && !busy) load(parents.removeAt(parents.lastIndex)) else finish()
    }
    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; isEnabled = !busy; setOnClickListener { action() }
    }
    private fun text(value: String, size: Float = 16f) = TextView(this).apply {
        text = value; textSize = size; setTextColor(colors.text); setPadding(0, dp(8), 0, dp(8))
    }
    private fun render() {
        if (isDestroyed) return
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(colors.background)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(dp(12) + bars.left, bars.top, dp(12) + bars.right, bars.bottom); insets
            }
        }
        root.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(button(getString(R.string.takaisin)) { back() })
            addView(text(getString(R.string.onedrive_yhteys), 22f))
        })
        status = text(if (busy) getString(R.string.odota) else message.ifBlank {
            auth.account?.let { getString(R.string.yhdistetty, it.username) } ?: getString(R.string.ei_yhdistetty)
        })
        status.accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        root.addView(status)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        if (!auth.configured) {
            body.addView(text(getString(R.string.onedrive_ei_ole_viela_kaytettavissa_tassa_paketissa_kuvataskun_mi)))
        } else if (auth.account == null) {
            body.addView(text(getString(R.string.yhdista_halutessasi_microsoft_tilisi_paikallinen_kaytto_toimii_il)))
            body.addView(button(getString(R.string.yhdista_onedrive)) { signIn() })
        } else {
            body.addView(button(getString(R.string.kirjaudu_uudelleen)) { signIn() })
            body.addView(button(getString(R.string.katkaise_yhteys)) { disconnect() })
            body.addView(button(getString(R.string.salli_metatietojen_pilvitallennus)) {
                val original = auth.accountKey
                busy = true; generation++; render()
                auth.grantWrite { result -> runOnUiThread {
                    if(isDestroyed) return@runOnUiThread
                    busy = false
                    message = if(result.isSuccess && auth.accountKey == original) getString(R.string.metatietojen_kirjoituslupa_saatu) else getString(R.string.kirjoituslupaa_ei_saatu_alkuperaiselle_tilille)
                    render()
                } }
            })
            body.addView(button(getString(R.string.hae_omista_pilvimerkinnoista)) { searchNotes() })
            body.addView(button("Hallitse pilvitunnisteita") {
                startActivity(Intent(this, CloudBatchActivity::class.java).putExtra("account", auth.accountKey))
            })
            if (selection.isNotEmpty()) {
                body.addView(button("Muokkaa valittujen tunnisteita (${selection.size})") {
                    startActivity(Intent(this, CloudBatchActivity::class.java).putExtra("account", auth.accountKey)
                        .putExtra("items", org.json.JSONArray().apply { selection.values.forEach { put(CloudNotes.encode(it)) } }.toString()))
                })
                body.addView(button("Peruuta valinta") { selection.clear(); render() })
            }
            val selected = preferences.getString("folder:${auth.accountKey}", null)
            if (folder == null) {
                body.addView(button(getString(R.string.valitse_kansio)) { browseRoot() })
                if (selected != null) body.addView(button(getString(R.string.avaa_valittu_kansio)) {
                    runCatching { OneDriveGraph.parseItem(JSONObject(selected), "") }.onSuccess { load(it) }
                        .onFailure { message = getString(R.string.kansiovalintaa_ei_voitu_lukea_valitse_kansio_uudelleen); render() }
                })
            } else {
                body.addView(text(folder!!.name, 20f))
                body.addView(button(getString(R.string.kayta_tata_kansiota)) {
                    val current = folder!!
                    preferences.edit().putString("folder:${auth.accountKey}", JSONObject()
                        .put("id", current.id).put("name", current.name).put("folder", JSONObject())
                        .put("parentReference", JSONObject().put("driveId", current.driveId)).toString()).apply()
                    message = getString(R.string.kansio_valittu, current.name); render()
                })
                body.addView(button(getString(R.string.oma_onedrive)) { parents.clear(); browseRoot() })
                items.filter { it.folder }.forEach { item -> body.addView(button(getString(R.string.kansio, item.name)) {
                    parents.add(folder!!); load(item)
                }) }
                val media = items.filter { !it.folder }
                media.chunked(3).forEach { row ->
                    body.addView(LinearLayout(this).apply {
                        row.forEach { item ->
                            addView(LinearLayout(this@OneDriveActivity).apply {
                                orientation = LinearLayout.VERTICAL
                                val image = ImageView(this@OneDriveActivity).apply {
                                    scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(colors.tile)
                                    contentDescription = if(item.mime.startsWith("video/")) getString(R.string.video, item.name) else item.name
                                    isEnabled = !busy
                                    alpha = if (selection.containsKey(item.driveId + "/" + item.id)) 0.45f else 1f
                                    fun toggle() { val key = item.driveId + "/" + item.id; if (selection.remove(key) == null) selection[key] = item; render() }
                                    setOnLongClickListener { toggle(); true }
                                    setOnClickListener { if (selection.isEmpty()) preview(item) else toggle() }
                                }
                                addView(image, LinearLayout.LayoutParams(-1, dp(110)))
                                addView(text(item.name, 12f).apply { maxLines = 2 })
                                thumbnail(item, image, generation)
                            }, LinearLayout.LayoutParams(0, -2, 1f))
                        }
                    })
                }
                if(items.isEmpty() && !busy) body.addView(text(getString(R.string.kansiossa_ei_ole_kuvia_videoita_tai_alikansioita)))
                if(nextPage != null) body.addView(button(getString(R.string.nayta_lisaa)) { load(folder!!, nextPage) })
                body.addView(button(getString(R.string.yrita_latausta_uudelleen)) { load(folder!!) })
            }
        }
        setContentView(root); root.requestApplyInsets()
    }
    private fun signIn() {
        busy = true; generation++; render()
        auth.signIn { result -> runOnUiThread {
            if(isDestroyed) return@runOnUiThread
            busy = false; folder = null; items.clear(); parents.clear(); selection.clear()
            message = result.exceptionOrNull()?.message.orEmpty(); render()
        } }
    }
    private fun disconnect() {
        busy = true; generation++; render()
        auth.disconnect { result -> runOnUiThread {
            if(isDestroyed) return@runOnUiThread
            busy = false; message = result.exceptionOrNull()?.message ?: getString(R.string.yhteys_katkaistu)
            if(result.isSuccess) { folder = null; items.clear(); parents.clear(); selection.clear() }
            render()
        } }
    }
    private fun <T> request(work: (OneDriveGraph) -> T, fallback: ((Throwable) -> Boolean)? = null, done: (T) -> Unit) {
        busy = true; message = ""; val request = ++generation; render()
        auth.token { token -> runOnUiThread {
            if(isDestroyed || request != generation) return@runOnUiThread
            worker.submit {
                val result = token.mapCatching { work(OneDriveGraph(it)) }
                runOnUiThread {
                    if(isDestroyed || request != generation) return@runOnUiThread
                    busy = false
                    result.onSuccess { done(it) }.onFailure { if(fallback?.invoke(it) != true) message = when(it) {
                        is OneDriveGraph.GraphFailure, is OneDriveAuth.SignInRequired -> it.message.orEmpty()
                        else -> getString(R.string.yhteys_onedriveen_epaonnistui_tarkista_verkkoyhteys_ja_yrita_uude)
                    } }
                    render()
                }
            }
        } }
    }
    private fun browseRoot() = request({ graph -> graph.root().let { it to graph.children(it) } }) { (root, page) ->
        folder = root; items.clear(); items.addAll(page.items); nextPage = page.next
    }
    private fun load(target: CloudItem, page: String? = null) = request({ it.children(target, page) }) { result ->
        folder = target; if(page == null) items.clear(); items.addAll(result.items); nextPage = result.next
    }
    private fun thumbnail(item: CloudItem, image: ImageView, request: Int) {
        if(busy) return
        auth.token { token -> runOnUiThread {
            if(isDestroyed || generation != request) return@runOnUiThread
            thumbnails.submit {
            val file = File(cacheDir, "onedrive-thumb-${UUID.randomUUID()}")
            val bitmap = runCatching {
                OneDriveGraph(token.getOrThrow()).download(item, file, 2L * 1024 * 1024, true)
                BitmapFactory.decodeFile(file.path)
            }.getOrNull()
            file.delete()
            runOnUiThread {
                if(!isDestroyed && generation == request && bitmap != null) image.setImageBitmap(bitmap)
                else bitmap?.recycle()
            }
        } } }
    }
    private fun openMedia(item: CloudItem, file: File?) {
        startActivity(Intent(this, CloudMediaActivity::class.java).putExtra("item", CloudNotes.encode(item).toString())
            .putExtra("account", auth.accountKey).putExtra("preview", file?.name.orEmpty()))
    }
    private fun searchNotes() {
        val input = EditText(this).apply { hint = getString(R.string.tunniste_otsikko_selite_tai_sijainti) }
        android.app.AlertDialog.Builder(this).setTitle(getString(R.string.hae_omista_pilvimerkinnoista)).setView(input)
            .setPositiveButton(getString(R.string.hae)) { _, _ ->
                val account = auth.accountKey ?: return@setPositiveButton
                val query = input.text.toString()
                val request = ++generation
                busy = true; render()
                worker.submit {
                    val result = runCatching { CloudNotes(this).use { it.all(account).filter { note -> note.metadata.matches(query) } } }
                    runOnUiThread {
                        if(isDestroyed || generation != request || auth.accountKey != account) return@runOnUiThread
                        busy = false
                        result.onSuccess { found ->
                            if(found.isEmpty()) { message = getString(R.string.ei_omia_pilvimerkintoja_talla_haulla); render() }
                            else {
                                render()
                                android.app.AlertDialog.Builder(this).setTitle(getString(R.string.omat_pilvimerkinnat))
                                    .setItems(found.map { it.item.name }.toTypedArray()) { _, index -> preview(found[index].item) }.setNegativeButton(getString(R.string.sulje), null).show()
                            }
                        }.onFailure { message = it.message.orEmpty(); render() }
                    }
                }
            }.setNegativeButton(getString(R.string.peruuta), null).show()
    }
    private fun preview(item: CloudItem) = request({ graph ->
        val directory = File(cacheDir, "onedrive-preview").apply { mkdirs() }
        val extension = when(item.mime) { "image/jpeg" -> ".jpg"; "image/png" -> ".png"; "image/webp" -> ".webp"; "video/mp4" -> ".mp4"; else -> "" }
        val file = File(directory, UUID.randomUUID().toString() + extension)
        try {
            val current = graph.item(item)
            PreviewFiles.trim(directory, minOf(current.size, 512L * 1024 * 1024))
            graph.download(current, file)
            check(graph.item(current).eTag == current.eTag) { getString(R.string.tiedosto_muuttui_latauksen_aikana) }
            file to current
        } catch(error: Exception) {
            file.delete()
            val local = CloudNotes(this).use { it.find(auth.accountKey ?: throw error, item) } ?: throw error
            null to local.item
        }
    }) { (file, current) -> openMedia(current, file) }
    override fun onDestroy() {
        generation++; worker.shutdownNow(); thumbnails.shutdownNow(); super.onDestroy()
    }
}

