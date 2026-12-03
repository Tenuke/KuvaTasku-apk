package fi.kuvatasku

import android.app.AlertDialog
import android.graphics.ImageDecoder
import android.os.Bundle
import android.view.Gravity
import android.view.WindowInsets
import android.widget.*
import android.window.OnBackInvokedDispatcher
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Pilvimedian katselu ja yhden tiedoston tunnisteet. Luonnos tallentuu ensin
 * paikallisesti; pilven onnistuminen näkyy vasta takaisinluvun tarkistuksen jälkeen. */
class CloudMediaActivity : ThemedActivity() {
    private lateinit var auth: OneDriveAuth
    private lateinit var notes: CloudNotes
    private lateinit var repository: CloudMetadata
    private lateinit var item: CloudItem
    private lateinit var account: String
    private lateinit var tags: EditText
    private lateinit var status: TextView
    private lateinit var root: LinearLayout
    private val worker = Executors.newSingleThreadExecutor()
    private var metadata = PhotoMetadata()
    private var loaded = false
    private var busy = true
    private var previewFile: File? = null
    private var video: VideoView? = null
    private val actions = mutableListOf<Button>()
    private val colors get() = AppColors(this)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        item = OneDriveGraph.parseItem(JSONObject(intent.getStringExtra("item")!!), "")
        account = intent.getStringExtra("account")!!
        notes = CloudNotes(this); repository = CloudMetadata(this, notes); auth = OneDriveAuth(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(colors.background)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars()); val keyboard = insets.getInsets(WindowInsets.Type.ime())
                view.setPadding(dp(12) + bars.left, bars.top, dp(12) + bars.right, maxOf(bars.bottom, keyboard.bottom)); insets
            }
        }
        root.addView(Button(this).apply { text = getString(R.string.takaisin); setOnClickListener { leave() } })
        root.addView(TextView(this).apply { text = item.name; textSize = 18f; setTextColor(colors.text); maxLines = 2 })
        val frame = FrameLayout(this).apply { setBackgroundColor(android.graphics.Color.BLACK) }
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        status = TextView(this).apply { setTextColor(colors.text); accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE }
        root.addView(status)
        tags = EditText(this).apply { hint = getString(R.string.tunnisteet_pilkuilla_tai_riveittain); minLines = 1; maxLines = 3; setText(state?.getString("draft", "")) }
        root.addView(tags)
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun action(label: String, callback: () -> Unit) {
            val button = Button(this).apply { text = label; isEnabled = false; setOnClickListener { callback() } }
            actions.add(button); buttons.addView(button)
        }
        action(getString(R.string.valitse_tunnisteita)) { chooseTags() }
        action(getString(R.string.tallenna_paikallisesti)) { save(false) }
        action(getString(R.string.tallenna_myos_onedriveen)) { save(true) }
        action(getString(R.string.tarkista_edellinen_pilvitallennus)) { checkPrevious() }
        action(getString(R.string.yhdista_pilven_nykyiset_tunnisteet)) { rebase() }
        root.addView(ScrollView(this).apply { addView(buttons) }, LinearLayout.LayoutParams(-1, dp(190)))
        setContentView(root); root.requestApplyInsets()
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { leave() }
        val filename = intent.getStringExtra("preview").orEmpty()
        val directory = File(cacheDir, "onedrive-preview")
        val file = File(directory, filename)
        val available = filename.isNotBlank() && file.canonicalFile.parentFile == directory.canonicalFile && file.isFile
        if (available) { previewFile = file; PreviewFiles.acquire(file) }
        worker.submit {
            val local = notes.find(account, item)
            val result = runCatching { if(available) CloudMetadata.read(file, item.mime) else local?.metadata ?: PhotoMetadata() }
            val bitmap = if(available && item.mime.startsWith("image/")) runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    val scale = minOf(1f, 2048f / maxOf(info.size.width, info.size.height))
                    decoder.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }.getOrNull() else null
            runOnUiThread {
                if(isDestroyed) { bitmap?.recycle(); return@runOnUiThread }
                val embedded = result.getOrDefault(PhotoMetadata())
                metadata = if(available && local?.state == "synced" && local.item.eTag != item.eTag)
                    embedded.copy(tags = parseTags((embedded.tags + local.metadata.tags).joinToString(","))) else local?.metadata ?: embedded
                // Säilytä keskeneräisen luonnoksen alkuperäinen versio. Uusi pilven
                // eTag ei saa hiljaisesti oikeuttaa vanhan luonnoksen ylikirjoitusta.
                if(local != null && local.state != "synced") item = local.item
                if(state == null) tags.setText(metadata.tags.joinToString(getString(R.string.tag_separator)))
                if(bitmap != null) frame.addView(ZoomImageView(this) {}.apply { contentDescription = getString(R.string.onedrive_kuva_suurenna_nipistamalla); setImageBitmap(bitmap) }, FrameLayout.LayoutParams(-1,-1))
                else if(available && item.mime.startsWith("video/")) {
                    video = VideoView(this).apply {
                        setVideoPath(file.path); setMediaController(MediaController(this@CloudMediaActivity).also { it.setAnchorView(this) })
                        setOnPreparedListener { seekTo(state?.getInt("position") ?: 1) }
                    }; frame.addView(video, FrameLayout.LayoutParams(-1,-1))
                } else frame.addView(TextView(this).apply { text = getString(R.string.media_ei_saatavilla); setTextColor(android.graphics.Color.WHITE); gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1,-1))
                loaded = true
                enable()
                status.text = when(local?.state) { "uncertain" -> getString(R.string.pilvitallennuksen_tulos_tarkistettava_paikalliset_tunnisteet_sail); "local" -> getString(R.string.tunnisteet_vain_paikallisesti); "synced" -> getString(R.string.tunnisteet_paikallisesti_ja_onedrivessa); else -> getString(R.string.tiedoston_tunnisteet) }
            }
        }
        auth.initialize { result -> runOnUiThread { if(!isDestroyed) { busy = false; enable(); if(result.isFailure) status.text = getString(R.string.kirjautuminen_ei_kaytettavissa_paikallinen_tallennus_toimii) } } }
    }
    private fun enable() { actions.forEach { it.isEnabled = !busy && loaded }; tags.isEnabled = !busy && loaded }
    private fun <T> localWork(work: () -> T, done: (T) -> Unit) {
        if(busy || !loaded) return
        busy = true; enable()
        worker.submit {
            val result = runCatching(work)
            runOnUiThread {
                if(isDestroyed) return@runOnUiThread
                busy = false; enable()
                result.onSuccess(done).onFailure { finishWork(it.message.orEmpty()) }
            }
        }
    }
    private fun chooseTags() = localWork({
        (notes.all(account).flatMap { it.metadata.tags } + (application as KuvaTaskuApp).store.tagNames()).distinctBy(::searchKey).sorted()
    }, ::showTags)
    private fun showTags(known: List<String>) {
        if(known.isEmpty()) { status.text = getString(R.string.kirjoita_uusi_tunniste_kenttaan); return }
        val selected = parseTags(tags.text.toString()).map(::searchKey).toSet()
        val checks = known.map { searchKey(it) in selected }.toBooleanArray()
        AlertDialog.Builder(this).setTitle(getString(R.string.valitse_tunnisteita)).setMultiChoiceItems(known.toTypedArray(), checks) { _, i, value -> checks[i] = value }
            .setPositiveButton(getString(R.string.valitse)) { _, _ -> tags.setText(parseTags((parseTags(tags.text.toString()).filter { old -> known.none { searchKey(it) == searchKey(old) } } + known.filterIndexed { i, _ -> checks[i] }).joinToString(",")).joinToString(getString(R.string.tag_separator))) }
            .setNegativeButton(getString(R.string.peruuta), null).show()
    }
    private fun save(cloud: Boolean) {
        if(!loaded || busy) return
        val value = metadata.copy(tags = parseTags(tags.text.toString()))
        busy = true; enable()
        worker.submit {
            val result = runCatching { repository.local(account, item, value) }
            runOnUiThread {
                if(isDestroyed) return@runOnUiThread
                if(result.isFailure) { finishWork(result.exceptionOrNull()?.message ?: getString(R.string.paikallinen_tallennus_epaonnistui)); return@runOnUiThread }
                metadata = value; finishWork(getString(R.string.tunnisteet_tallennettu_paikallisesti))
                if(cloud) {
                    if(!CloudMetadata.supported(item.mime)) status.text = getString(R.string.tunnisteet_tallennettu_paikallisesti_taman_tiedostomuodon_pilvita)
                    else upload(false)
                }
            }
        }
    }
    private fun upload(consented: Boolean) {
        busy = true; enable(); status.text = getString(R.string.paikallinen_tallennus_valmis_paivitetaan_onedrivea)
        if(auth.accountKey != account) { finishWork(getString(R.string.kirjaudu_alkuperaiselle_tilille_paikalliset_tunnisteet_sailyvat)); return }
        auth.token(true) { token -> runOnUiThread {
            if(isDestroyed) return@runOnUiThread
            if(token.isFailure && !consented) {
                auth.grantWrite { grant -> runOnUiThread {
                    if(isDestroyed) return@runOnUiThread
                    if(grant.isSuccess && auth.accountKey == account) upload(true) else finishWork(getString(R.string.pilvilupaa_ei_saatu_alkuperaiselle_tilille_tunnisteet_sailyvat_pa))
                } }; return@runOnUiThread
            }
            if(token.isFailure) { finishWork(getString(R.string.kirjautuminen_tarvitaan_tunnisteet_sailyvat_paikallisesti)); return@runOnUiThread }
            worker.submit {
                val result = runCatching { repository.upload(account, item, OneDriveGraph(token.getOrThrow())) }
                runOnUiThread { if(!isDestroyed) {
                    result.onSuccess { item = it.item; metadata = it.metadata; intent.putExtra("item", CloudNotes.encode(item).toString()) }
                    finishWork(result.exceptionOrNull()?.message ?: getString(R.string.tunnisteet_tallennettu_paikallisesti_ja_onedriveen))
                } }
            }
        } }
    }
    private fun checkPrevious() {
        busy = true; enable()
        auth.token { token -> runOnUiThread {
            if(isDestroyed) return@runOnUiThread
            worker.submit {
                val result = token.mapCatching {
                    val note = notes.find(account, item)
                    check(note?.state == "uncertain") { getString(R.string.ei_epaselvaa_pilvitallennusta) }
                    repository.reconcile(note, OneDriveGraph(it))
                }
                runOnUiThread { if(!isDestroyed) { result.onSuccess { item = it.item; metadata = it.metadata; intent.putExtra("item", CloudNotes.encode(item).toString()) }; finishWork(result.exceptionOrNull()?.message ?: getString(R.string.pilvitallennus_vahvistettu)) } }
            }
        } }
    }
    private fun finishWork(message: String) { busy = false; enable(); status.text = message }
    private fun rebase() = localWork({ notes.find(account, item) != null }) { exists ->
        if(exists) showRebase() else status.text = getString(R.string.tallenna_ensin_paikallinen_merkinta)
    }
    private fun showRebase() {
        AlertDialog.Builder(this).setMessage(getString(R.string.yhdistetaanko_paikalliset_ja_pilven_nykyiset_tunnisteet_pilvitied))
            .setNegativeButton(getString(R.string.peruuta), null).setPositiveButton(getString(R.string.yhdista)) { _, _ ->
                val draftTags = parseTags(tags.text.toString())
                busy = true; enable()
                auth.token { token -> runOnUiThread {
                    if(isDestroyed) return@runOnUiThread
                    worker.submit {
                        val result = token.mapCatching { repository.rebase(account, item, OneDriveGraph(it), draftTags) }
                        runOnUiThread { if(!isDestroyed) {
                            result.onSuccess { item = it.item; metadata = it.metadata; intent.putExtra("item", CloudNotes.encode(item).toString()); tags.setText(it.metadata.tags.joinToString(getString(R.string.tag_separator))) }
                            finishWork(result.exceptionOrNull()?.message ?: getString(R.string.yhdistetyt_tunnisteet_paikallisesti_voit_nyt_tallentaa_ne_onedriv))
                        } }
                    }
                } }
            }.show()
    }
    private fun leave() {
        if(busy) { AlertDialog.Builder(this).setMessage(getString(R.string.pilvityo_on_kesken_odota_sen_tulosta)).setPositiveButton("OK", null).show(); return }
        if(loaded && parseTags(tags.text.toString()) != metadata.tags) AlertDialog.Builder(this).setMessage(getString(R.string.poistutaanko_tallentamatta_tunnisteita)).setPositiveButton(getString(R.string.poistu)) { _, _ -> finish() }.setNegativeButton(getString(R.string.jatka), null).show() else finish()
    }
    override fun onSaveInstanceState(state: Bundle) { super.onSaveInstanceState(state); state.putString("draft", tags.text.toString()); state.putInt("position", video?.currentPosition ?: 0) }
    override fun onPause() { video?.pause(); super.onPause() }
    override fun onDestroy() {
        // Käyttäjän käynnistämä pilvityö saa kirjata lopputilan myös näkymän
        // uudelleenluonnissa. Uusi näkymä näkee tarvittaessa uncertain-tilan.
        worker.submit { notes.close() }; worker.shutdown(); video?.stopPlayback(); previewFile?.let { PreviewFiles.release(it); if(isFinishing) it.delete() }; super.onDestroy()
    }
}
