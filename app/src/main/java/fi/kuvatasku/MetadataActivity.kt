package fi.kuvatasku

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.provider.MediaStore as AndroidMediaStore
import android.view.Gravity
import android.widget.*
import android.window.OnBackInvokedDispatcher

/** Erillinen muokkausnäkymä pitää gallerian kuvapainotteisena. Luonnos säilyy kierrossa
 * ja järjestelmän lupakyselyissä. Peruuttaminen ei muuta tiedostoa eikä tietokantaa.
 */
class MetadataActivity : ThemedActivity() {
    private val app get() = application as KuvaTaskuApp
    private val repository by lazy { MetadataRepository(this, app.store) }
    private val targets by lazy {
        val saved = UiDraft.restore(this, intent.getBundleExtra("target_state"))
        val uris = saved?.getStringArrayList("uris") ?: intent.getStringArrayListExtra("uris")!!
        val mimes = saved?.getStringArrayList("mimes") ?: intent.getStringArrayListExtra("mimes")!!
        val names = saved?.getStringArrayList("names") ?: intent.getStringArrayListExtra("names")!!
        uris.indices.map { TagTarget(uris[it], mimes[it], names[it]) }
    }
    private val globalKey get() = intent.getStringExtra("tag_key")
    private val global get() = globalKey != null
    private val deleting get() = global && intent.getBooleanExtra("delete_tag", false)
    private var knownTags = emptyList<String>()
    private var deleteConfirmed = false
    private val hasImages get() = targets.any { !it.mime.startsWith("video/") }
    private val hasFiles get() = targets.any { MetadataRepository.storesInFile(it.mime) }
    private val batch get() = !global && (targets.size > 1 || intent.getBooleanExtra("batch", false))
    private val fields = linkedMapOf<String, EditText>()
    private lateinit var status: TextView
    private lateinit var save: Button
    private lateinit var cancel: Button
    private var original = PhotoMetadata()
    private var loaded = false
    private var busy = false
    private var pendingSave = false
    private var sourceUnavailable = false
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { leave() }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(AppColors(this@MetadataActivity).background)
            setPadding(dp(20), dp(8), dp(20), dp(8))
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                val ime = insets.getInsets(android.view.WindowInsets.Type.ime())
                view.setPadding(dp(20) + bars.left, dp(8) + bars.top, dp(20) + bars.right, dp(8) + maxOf(bars.bottom, ime.bottom)); insets
            }
        }
        root.addView(TextView(this).apply { text = if (global) (if (deleting) getString(R.string.poista_tunniste_kaikilta) else getString(R.string.nimea_tunniste_uudelleen)) else if (batch) getString(R.string.tunnisteet_kohteeseen, (targets.size).toString()) else if (hasImages) getString(R.string.kuvan_tiedot) else getString(R.string.videon_tiedot); textSize = 22f; setPadding(0, dp(12), 0, dp(12)) })
        status = TextView(this).apply { text = getString(R.string.jpeg_png_webp_kuvien_ja_mp4_videoiden_tiedot_tallennetaan_tiedost) }
        if (global) status.text = getString(R.string.tunniste_vaikutus_kohdetta_kuvaa_ja_videota_kuvien_ja_mp4_videoid, (intent.getStringExtra("tag_name")).toString(), (targets.size).toString(), (targets.count { it.mime.startsWith("image/") }).toString(), (targets.count { it.mime.startsWith("video/") }).toString())
        root.addView(status)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listOf("tags" to if (global) getString(R.string.uusi_nimi) else if (batch) getString(R.string.lisattavat_tunnisteet) else getString(R.string.tunnisteet), "title" to getString(R.string.otsikko), "description" to getString(R.string.selite), "location" to getString(R.string.sijainti_2)).forEach { (key, label) ->
            if (!deleting && (if (global || batch) key == "tags" else true)) {
                body.addView(TextView(this).apply { text = label; setPadding(0, dp(16), 0, 0) })
                fields[key] = EditText(this).apply {
                    contentDescription = label; hint = when (key) { "tags" -> if (global) getString(R.string.tunnisteen_nimi) else getString(R.string.pilkuilla_eroteltuina); "location" -> getString(R.string.esimerkiksi_varasto_hylly_3); else -> label }
                    minLines = if (key == "description") 3 else 1; maxLines = if (global) 1 else 6; gravity = Gravity.TOP
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or (if (global) 0 else android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE)
                    body.addView(this, LinearLayout.LayoutParams(-1, -2))
                }
                if (key == "tags" && !global) {
                    body.addView(Button(this).apply { text = getString(R.string.valitse_tunnisteita); setOnClickListener { if (loaded && !busy) chooseTags() } })
                    if (!batch) body.addView(Button(this).apply { text = getString(R.string.irrota_tunniste_tasta_kohteesta); setOnClickListener { if (loaded && !busy) detachTag() } })
                }
            }
        }
        root.addView(ScrollView(this).apply { addView(body); isFillViewport = true }, LinearLayout.LayoutParams(-1, 0, 1f))
        val buttons = LinearLayout(this).apply { gravity = Gravity.END }
        cancel = Button(this).apply { text = getString(R.string.peruuta); setOnClickListener { leave() } }; buttons.addView(cancel)
        save = Button(this).apply { text = if (deleting) getString(R.string.poista_tunniste_kaikilta) else if (global) getString(R.string.nimea_uudelleen) else getString(R.string.tallenna); isEnabled = false; setOnClickListener { requestSave() } }; buttons.addView(save); root.addView(buttons)
        setContentView(root); root.requestApplyInsets()
        deleteConfirmed = state?.getBoolean("deleteConfirmed") ?: false
        app.io.execute { val names = runCatching { app.store.tagNames() }.getOrDefault(emptyList()); runOnUiThread { if (!isDestroyed) knownTags = names } }
        if (state != null && state.getBoolean("loaded")) {
            loaded = true; original = decode(state.getBundle("original")!!)
            fields.forEach { (key, field) -> field.setText(state.getString(key, "")) }; save.isEnabled = true
            sourceUnavailable = state.getBoolean("sourceUnavailable")
            if (sourceUnavailable) showUnavailable()
            pendingSave = state.getBoolean("pending")
        } else if (!hasFiles || checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED) load()
        else requestPermissions(arrayOf(Manifest.permission.ACCESS_MEDIA_LOCATION), 30)
    }
    private fun chooseTags() {
        if (knownTags.isEmpty()) { Toast.makeText(this, getString(R.string.ei_viela_tunnisteita_kirjoita_uusi_tunniste_kenttaan), Toast.LENGTH_SHORT).show(); return }
        val draft = value().tags
        val selected = knownTags.map { name -> draft.any { searchKey(it) == searchKey(name) } }.toBooleanArray()
        AlertDialog.Builder(this).setTitle(getString(R.string.valitse_tunnisteita))
            .setMultiChoiceItems(knownTags.toTypedArray(), selected) { _, index, checked -> selected[index] = checked }
            .setNegativeButton(getString(R.string.peruuta), null).setPositiveButton(getString(R.string.valitse)) { _, _ ->
                val keys = knownTags.map(::searchKey).toSet()
                val chosen = draft.filter { searchKey(it) !in keys } + knownTags.filterIndexed { index, _ -> selected[index] }
                fields["tags"]!!.setText(parseTags(chosen.joinToString(",")).joinToString(getString(R.string.tag_separator)))
            }.show()
    }
    private fun detachTag() {
        val tags = value().tags
        if (tags.isEmpty()) { Toast.makeText(this, getString(R.string.talla_kohteella_ei_ole_tunnisteita), Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this).setTitle(getString(R.string.irrota_vain_tasta_kohteesta))
            .setItems(tags.toTypedArray()) { _, index ->
                fields["tags"]!!.setText(tags.filterIndexed { i, _ -> i != index }.joinToString(getString(R.string.tag_separator)))
                Toast.makeText(this, getString(R.string.irrotus_tulee_voimaan_painamalla_tallenna_muut_kohteet_sailyvat), Toast.LENGTH_LONG).show()
            }.setNegativeButton(getString(R.string.peruuta), null).show()
    }
    private fun encode(value: PhotoMetadata) = Bundle().apply { putString("tags", value.tags.joinToString(getString(R.string.tag_separator))); putString("title", value.title); putString("description", value.description); putString("location", value.location) }
    private fun decode(bundle: Bundle) = PhotoMetadata(parseTags(bundle.getString("tags", "")), bundle.getString("title", ""), bundle.getString("description", ""), bundle.getString("location", ""))
    private fun value() = PhotoMetadata(parseTags(fields["tags"]?.text?.toString() ?: ""), fields["title"]?.text?.toString() ?: "", fields["description"]?.text?.toString() ?: "", fields["location"]?.text?.toString() ?: "")
    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state); state.putBoolean("deleteConfirmed", deleteConfirmed); state.putBoolean("loaded", loaded); state.putBundle("original", encode(original)); state.putBoolean("pending", pendingSave)
        state.putBoolean("sourceUnavailable", sourceUnavailable)
        fields.forEach { (key, field) -> state.putString(key, field.text.toString()) }
    }
    private fun load() {
        app.io.execute {
            val result = runCatching { repository.recover(); if (global) (if (deleting) PhotoMetadata() else PhotoMetadata(listOf(intent.getStringExtra("tag_name")!!))) else if (batch) PhotoMetadata() else repository.read(targets.single()) }
            val cached = if (result.isFailure && !global && !batch) app.store.find(targets.single().uri)?.metadata else null
            val recovery = if (result.isFailure) runCatching { repository.recoveryUris() }.getOrDefault(emptyList()) else emptyList()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { data ->
                    original = data; loaded = true
                    val bundle = encode(data); fields.forEach { (key, field) -> field.setText(bundle.getString(key)) }; save.isEnabled = true
                }.onFailure {
                    status.text = getString(R.string.kuvan_tietoja_ei_voitu_lukea_tarkista_tiedosto_ja_lukuoikeus_aiem)
                    // Tiedostoluku saa epäonnistua ilman, että hakemistoon jo tallennetut
                    // tiedot katoavat näkymästä. Vain lukeminen estää vanhan välimuistin
                    // kirjoittamisen tiedoston mahdollisesti uudemman sisällön päälle.
                    if (cached != null && recovery.isEmpty()) {
                        original = cached; loaded = true; sourceUnavailable = true
                        val bundle = encode(cached); fields.forEach { (key, field) -> field.setText(bundle.getString(key)) }
                        showUnavailable()
                    }
                    if (recovery.isNotEmpty()) {
                        status.text = getString(R.string.edellinen_tallennus_keskeytyi_salli_muokkaus_alkuperaisten_tiedos)
                        save.isEnabled = true; save.text = getString(R.string.palauta_kuvat)
                        save.setOnClickListener {
                            runCatching {
                                @Suppress("DEPRECATION")
                                startIntentSenderForResult(AndroidMediaStore.createWriteRequest(contentResolver, repository.recoveryUris()).intentSender, 33, null, 0, 0, 0)
                            }.onFailure { error -> status.text = error.message }
                        }
                    }
                }
            }
        }
    }
    private fun showUnavailable() {
        status.text = getString(R.string.mediaa_ei_voida_lukea_naytetaan_paikallisesti_tallennetut_tiedot_)
        fields.values.forEach { field -> field.keyListener = null; field.isCursorVisible = false; field.setTextIsSelectable(true) }
        save.isEnabled = false
    }
    private fun requestSave() {
        if (busy || !loaded || sourceUnavailable) return
        if (batch && value().tags.isEmpty()) { fields["tags"]!!.error = getString(R.string.lisaa_vahintaan_yksi_tunniste); return }
        if (global && !deleting) {
            val checked = runCatching { TagOperations.name(fields["tags"]!!.text.toString()) }.getOrElse { fields["tags"]!!.error = it.message; return }
            if (searchKey(checked) != globalKey && knownTags.any { searchKey(it) == searchKey(checked) }) { fields["tags"]!!.error = getString(R.string.tunniste_on_jo_kaytossa_valitse_toinen_nimi); return }
        }
        if (deleting && !deleteConfirmed) {
            AlertDialog.Builder(this).setTitle(getString(R.string.poistetaanko_tunniste_kaikilta))
                .setMessage(getString(R.string.tunniste_irrotetaan_kohteesta_kuvat_videot_ja_niiden_muut_tiedot_, (intent.getStringExtra("tag_name")).toString(), (targets.size).toString()))
                .setNegativeButton(getString(R.string.peruuta), null).setPositiveButton(getString(R.string.poista_tunniste)) { _, _ -> deleteConfirmed = true; requestSave() }.show()
            return
        }
        pendingSave = true
        if (hasFiles && checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_MEDIA_LOCATION), 31); return
        }
        runCatching {
            val uris = (targets.filter { MetadataRepository.storesInFile(it.mime) }.map { repository.mediaUri(it.uri) } + repository.recoveryUris()).distinct()
            val missing = uris.filter { checkUriPermission(it, android.os.Process.myPid(), android.os.Process.myUid(), android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != PackageManager.PERMISSION_GRANTED }
            if (missing.isEmpty()) performSave()
            else {
                @Suppress("DEPRECATION")
                startIntentSenderForResult(AndroidMediaStore.createWriteRequest(contentResolver, missing).intentSender, 32, null, 0, 0, 0)
            }
        }.onFailure { pendingSave = false; status.text = it.message ?: getString(R.string.muokkauslupaa_ei_voitu_pyytaa) }
    }
    private fun performSave() {
        if (busy) return
        pendingSave = false; busy = true; save.isEnabled = false; cancel.isEnabled = false
        fields.values.forEach { it.isEnabled = false }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        val draft = value(); val fieldsName = fields["tags"]?.text?.toString(); status.text = getString(R.string.tallennetaan)
        app.io.execute {
            val result = runCatching {
                repository.recover()
                if (global) {
                    TagOperations(app.store, repository).change(globalKey!!, if (deleting) null else fieldsName, targets.map { it.uri }.toSet())
                } else {
                    val changes = targets.map { target ->
                        if (batch) repository.withAddedTags(target, draft.tags) else MetadataTarget(target.uri, target.mime, target.name, draft)
                    }
                    repository.save(changes)
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false; requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                result.onSuccess { Toast.makeText(this, if (deleting) getString(R.string.tunniste_poistettu_kaikilta_media_sailyy) else if (global) getString(R.string.tunniste_paivitetty_kaikille_kohteille) else if (targets.any { !MetadataRepository.storesInFile(it.mime) }) getString(R.string.tiedot_tallennettu_muiden_kuin_mp4_videoiden_tiedot_vain_hakuun) else getString(R.string.tiedot_tallennettu_tiedostoon_ja_hakuun), Toast.LENGTH_SHORT).show(); setResult(RESULT_OK); finish() }
                    .onFailure { save.isEnabled = true; cancel.isEnabled = true; fields.values.forEach { field -> field.isEnabled = true }; status.text = it.message ?: getString(R.string.tallennus_epaonnistui_yrita_uudelleen) }
            }
        }
    }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, grants: IntArray) {
        super.onRequestPermissionsResult(code, permissions, grants)
        if (code == 30 || code == 31) {
            if (grants.firstOrNull() == PackageManager.PERMISSION_GRANTED) { if (code == 30) load() else requestSave() }
            else { pendingSave = false; status.text = getString(R.string.median_alkuperaisten_metatietojen_kaytto_tarvitaan_niiden_sailytt) }
        }
    }
    @Deprecated("Androidin muokkausluvan tulos")
    override fun onActivityResult(code: Int, result: Int, data: android.content.Intent?) {
        super.onActivityResult(code, result, data)
        if (code == 32 && pendingSave) {
            pendingSave = false
            if (result == RESULT_OK) performSave() else status.text = getString(R.string.muokkauslupaa_ei_annettu_mediaa_ja_tallennettuja_tietoja_ei_muute)
        }
        if (code == 33 && result == RESULT_OK) {
            save.text = getString(R.string.tallenna); save.isEnabled = false; save.setOnClickListener { requestSave() }; load()
        }
    }
    private fun leave() {
        if (busy) return
        if (loaded && value() != original) AlertDialog.Builder(this).setTitle(getString(R.string.hylataanko_muutokset)).setPositiveButton(getString(R.string.hylkaa)) { _, _ -> finish() }.setNegativeButton(getString(R.string.jatka_muokkausta), null).show()
        else finish()
    }
}
