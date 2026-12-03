package fi.kuvatasku

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.WindowInsets
import android.widget.*
import android.window.OnBackInvokedDispatcher
import java.util.UUID

/** Luonnos säilyy kierrossa, mutta tietokantaan kirjoitetaan vasta Tallenna-painikkeesta. */
@android.annotation.SuppressLint("Overdraw") // AGP 9.5.3:n OverdrawDetector kaatuu tämän näkymän FIR-analyysissä.
class InstructionsActivity : ThemedActivity() {
    private val app get() = application as KuvaTaskuApp
    private val access by lazy { MediaAccess(contentResolver) }
    private val thumbnails by lazy { ThumbnailLoader(contentResolver) }
    private lateinit var body: LinearLayout
    private var id: String? = null
    private var editing = false
    private var title = ""
    private var description = ""
    private var location = ""
    private var tags = ""
    private var query = ""
    private var targets = mutableListOf<CollectionItem>()
    private var cover: TagTarget? = null
    private var fields = emptyList<EditText>()
    private var busy = false
    private var generation = 0
    private var viewing = -1
    private var video: VideoView? = null
    private var videoPosition = 0
    private var restoreViewing = -1
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val restoredState = UiDraft.restore(this, state)
        id = restoredState?.getString("id") ?: intent.getStringExtra("instruction")
        query = restoredState?.getString("query") ?: intent.getStringExtra("query").orEmpty()
        restoreViewing = restoredState?.getInt("viewing", -1) ?: -1
        videoPosition = restoredState?.getInt("videoPosition") ?: 0
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        if (restoredState?.getBoolean("editing") == true) {
            editing = true; title = restoredState.getString("title").orEmpty(); description = restoredState.getString("description").orEmpty()
            location = restoredState.getString("location").orEmpty(); tags = restoredState.getString("tags").orEmpty()
            cover = restoredState.getString("coverUri")?.let { TagTarget(it, restoredState.getString("coverMime").orEmpty(), restoredState.getString("coverName").orEmpty()) }
            val uris = restoredState.getStringArrayList("uris").orEmpty(); val mimes = restoredState.getStringArrayList("mimes").orEmpty(); val names = restoredState.getStringArrayList("names").orEmpty()
            val texts = restoredState.getStringArrayList("texts").orEmpty()
            val textIndices = restoredState.getIntegerArrayList("textIndices").orEmpty().toSet()
            targets = uris.indices.map { index ->
                if (index in textIndices) CollectionItem(text = texts.getOrElse(index) { "" })
                else CollectionItem(uris[index], mimes[index], names[index])
            }.toMutableList()
            editor()
        } else if (id != null) open(id!!) else overview()
    }
    override fun onPause() { videoPosition = video?.currentPosition ?: videoPosition; video?.pause(); super.onPause() }
    override fun onResume() { super.onResume(); video?.seekTo(videoPosition) }
    override fun onDestroy() { generation++; video?.stopPlayback(); thumbnails.close(); super.onDestroy() }
    override fun onSaveInstanceState(out: Bundle) {
        capture(); super.onSaveInstanceState(out)
        out.putString("id", id); out.putBoolean("editing", editing); out.putString("query", query)
        out.putInt("viewing", viewing); out.putInt("videoPosition", video?.currentPosition ?: videoPosition)
        out.putString("title", title); out.putString("description", description); out.putString("location", location); out.putString("tags", tags)
        out.putString("coverUri", cover?.uri); out.putString("coverMime", cover?.mime); out.putString("coverName", cover?.name)
        out.putStringArrayList("uris", ArrayList(targets.map { it.uri })); out.putStringArrayList("mimes", ArrayList(targets.map { it.mime })); out.putStringArrayList("names", ArrayList(targets.map { it.name }))
        out.putStringArrayList("texts", ArrayList(targets.map { it.text.orEmpty() }))
        out.putIntegerArrayList("textIndices", ArrayList(targets.indices.filter { targets[it].isText }))
        UiDraft.save(this, out)
    }
    private fun capture() {
        if (fields.size == 4) { title = fields[0].text.toString(); description = fields[1].text.toString(); location = fields[2].text.toString(); tags = fields[3].text.toString() }
    }
    private fun surface(heading: String) {
        generation++; thumbnails.clear(); video?.stopPlayback(); video = null; fields = emptyList()
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(AppColors(this@InstructionsActivity).background)
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars()); val ime = insets.getInsets(WindowInsets.Type.ime())
                v.setPadding(dp(12) + bars.left, bars.top, dp(12) + bars.right, maxOf(bars.bottom, ime.bottom)); insets
            }
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(ImageButton(this).apply { setImageResource(R.drawable.ic_back); setColorFilter(AppColors(context).text); contentDescription = getString(R.string.takaisin); setOnClickListener { back() } }, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(label(heading, 22f)); body.addView(header)
        setContentView(body); body.requestApplyInsets()
    }
    private fun label(value: String, size: Float = 16f) = TextView(this).apply { text = value; textSize = size; setTextColor(AppColors(this@InstructionsActivity).text); setPadding(dp(4), dp(6), dp(4), dp(6)) }
    private fun button(parent: LinearLayout, value: String, action: () -> Unit) { parent.addView(Button(this).apply { text = value; setOnClickListener { if (!busy) action() } }) }
    private fun toast(value: String) { Toast.makeText(this, value, Toast.LENGTH_LONG).show() }
    private fun <T> load(work: () -> T, done: (T) -> Unit) {
        val request = generation
        app.io.execute {
            val result = runCatching(work)
            runOnUiThread {
                if (isDestroyed || request != generation) return@runOnUiThread
                result.onSuccess(done).onFailure { toast(getString(R.string.toiminto_epaonnistui, it.message ?: "tarkista tiedostot ja käyttöoikeus")) }
            }
        }
    }
    private fun overview() {
        editing = false; viewing = -1; id = null
        surface(getString(R.string.kokoelmat))
        button(body, getString(R.string.uusi_kokoelma)) { title = ""; description = ""; location = ""; tags = ""; cover = null; targets.clear(); id = UUID.randomUUID().toString(); editing = true; editor() }
        val search = EditText(this).apply { isSaveEnabled = false; hint = getString(R.string.hae_kokoelman_tiedoista); setSingleLine(); setText(query) }; body.addView(search)
        val list = ListView(this); body.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        load({ app.store.instructions() }) { all ->
            query = search.text.toString()
            fun filter() {
                val found = all.filter { it.matches(query) }
                list.adapter = object : BaseAdapter() {
                    override fun getCount() = found.size
                    override fun getItem(position: Int) = found[position]
                    override fun getItemId(position: Int) = position.toLong()
                    override fun getView(position: Int, recycled: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                        val row = recycled as? LinearLayout ?: LinearLayout(this@InstructionsActivity).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            minimumHeight = dp(56)
                            setPadding(dp(4), dp(4), dp(4), dp(4))
                            addView(FrameLayout(context), LinearLayout.LayoutParams(dp(88), dp(88)))
                            addView(label(""), LinearLayout.LayoutParams(0, -2, 1f))
                        }
                        val item = found[position]
                        val frame = row.getChildAt(0) as FrameLayout
                        (frame.getChildAt(0) as? ImageView)?.let { thumbnails.unbind(it) }
                        frame.removeAllViews()
                        frame.visibility = if (item.cover == null) android.view.View.GONE else android.view.View.VISIBLE
                        item.cover?.let { showCover(frame, it) }
                        (row.getChildAt(1) as TextView).text = getString(R.string.kokoelma, item.title, item.items.size.toString())
                        return row
                    }
                }
                list.setOnItemClickListener { _, _, p, _ -> open(found[p].id) }
            }
            filter()
            search.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun afterTextChanged(s: Editable?) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { query = s.toString(); filter() }
            })
        }
    }
    private fun open(value: String) {
        id = value; editing = false; viewing = -1; surface(getString(R.string.kokoelma_2))
        load({ app.store.instructions().firstOrNull { it.id == value } }) { instruction ->
            if (instruction == null) { toast(getString(R.string.kokoelmaa_ei_loydy)); overview(); return@load }
            title = instruction.title; description = instruction.description; location = instruction.location; tags = instruction.tags.joinToString(getString(R.string.tag_separator))
            targets = instruction.items.toMutableList()
            cover = instruction.cover
            val scroll = ScrollView(this)
            val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            scroll.addView(content); body.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            content.addView(label(title, 22f))
            cover?.let { addCover(content, it) }
            if (description.isNotBlank()) content.addView(label(description))
            if (location.isNotBlank()) content.addView(label(getString(R.string.sijainti, location)))
            if (tags.isNotBlank()) content.addView(label(tags))
            button(content, getString(R.string.muokkaa_kokoelmaa)) { editing = true; editor() }
            button(content, getString(R.string.collection_share)) {
                toast(getString(R.string.collection_share_preparing))
                load({ CollectionShare.create(this, instruction) }) { uri ->
                    runCatching { startActivity(CollectionShare.intent(this, uri, instruction.title)) }
                        .onFailure { toast(getString(R.string.toiminto_epaonnistui, it.message.orEmpty())) }
                }
            }
            fillRows(content, false)
            val restore = restoreViewing; restoreViewing = -1
            if (restore in targets.indices) showMedia(restore, true)
        }
    }
    private fun editor() {
        viewing = -1; surface(getString(R.string.muokkaa_kokoelmaa))
        val scroll = ScrollView(this); val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(form); body.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        fields = listOf(getString(R.string.otsikko) to title, getString(R.string.selite) to description, getString(R.string.sijainti_2) to location, getString(R.string.tunnisteet_pilkuilla) to tags).mapIndexed { index, (hintText, value) ->
            EditText(this).apply { isSaveEnabled = false; hint = hintText; contentDescription = hintText; id = 200 + index; setText(value); if (index != 1) setSingleLine(); form.addView(this) }
        }
        cover?.let { addCover(form, it) }
        button(form, getString(R.string.choose_collection_cover)) { capture(); chooseCover() }
        if (cover != null) button(form, getString(R.string.remove_collection_cover)) { capture(); cover = null; editor() }
        button(form, getString(R.string.liita_galleriasta)) { capture(); chooseGallery() }
        button(form, getString(R.string.liita_tiedostosta)) { capture(); pick() }
        button(form, getString(R.string.lisaa_teksti)) { capture(); targets.add(CollectionItem(text = "")); editor() }
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; form.addView(rows)
        fillRows(rows, true)
        button(body, getString(R.string.tallenna_kokoelma)) {
            capture()
            if (title.isBlank() || targets.isEmpty()) { toast(getString(R.string.anna_otsikko_ja_lisaa_vahintaan_yksi_kuva_video_tai_teksti)); return@button }
            if (targets.any { it.isText && it.text.isNullOrBlank() }) { toast(getString(R.string.kirjoita_tekstikohtiin_sisalto_tai_irrota_tyhjat_kohdat)); return@button }
            val snapshot = targets.toList(); val savedId = id ?: UUID.randomUUID().toString()
            val savedTitle = title; val savedDescription = description; val savedLocation = location; val savedTags = parseTags(tags)
            val savedCover = cover
            busy = true
            // Työ jatkuu Activityn kierrosta huolimatta. Luonnoksen sama id estää
            // kaksoiskappaleen, jos käyttäjä tallentaa uudelleen palautetusta näkymästä.
            app.io.execute {
                val result = runCatching { app.store.saveCollection(savedId, savedTitle, savedDescription, savedLocation, savedTags, snapshot, savedCover) }
                runOnUiThread { busy = false; if (!isDestroyed) result.onSuccess { toast(getString(R.string.kokoelma_tallennettu)); open(it) }.onFailure { toast(getString(R.string.tallennus_epaonnistui, (it.message).toString())) } }
            }
        }
    }
    private fun fillRows(rows: LinearLayout, edit: Boolean) {
        targets.forEachIndexed { index, target ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            if (target.isText) {
                row.addView(label(getString(R.string.teksti, (index + 1).toString())))
                if (edit) row.addView(EditText(this).apply { isSaveEnabled = false;
                    hint = getString(R.string.kirjoita_teksti); contentDescription = getString(R.string.tekstikohta, (index + 1).toString())
                    setText(target.text); minLines = 3; gravity = Gravity.TOP
                    // Päivitä luonnos heti: järjestäminen ja Activityn uudelleenluonti
                    // säilyttävät myös tekstin, jota ei ole vielä tallennettu kantaan.
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { targets[index] = target.copy(text = s.toString()) }
                        override fun afterTextChanged(s: Editable?) {}
                    })
                }) else row.addView(label(target.text.orEmpty()).apply { setTextIsSelectable(true) })
            } else {
            val preview = FrameLayout(this)
            val image = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; contentDescription = getString(R.string.avaa_kohta, (index + 1).toString()); setOnClickListener { if (!edit) showMedia(index) } }
            val status = label(getString(R.string.collection_item_label, (index + 1).toString(), if (target.mime.startsWith("video/")) "Video" else "Kuva"))
            preview.addView(image, FrameLayout.LayoutParams(-1, dp(180))); preview.addView(status)
            thumbnails.bind(image, target.uri) { ok -> if (!ok) status.text = getString(R.string.media_puuttuu_tai_lukuoikeus_on_menetetty, (index + 1).toString()) }
            row.addView(preview)
            }
            if (edit) {
                val actions = LinearLayout(this)
                fun move(delta: Int) { capture(); val next = index + delta; if (next in targets.indices) { java.util.Collections.swap(targets, index, next); editor() } }
                button(actions, getString(R.string.move_up)) { move(-1) }; actions.getChildAt(0).contentDescription = getString(R.string.siirra_kohta_ylos, (index + 1).toString())
                button(actions, getString(R.string.move_down)) { move(1) }; actions.getChildAt(1).contentDescription = getString(R.string.siirra_kohta_alas, (index + 1).toString())
                button(actions, getString(R.string.irrota)) { capture(); targets.removeAt(index); editor() }; actions.getChildAt(2).contentDescription = getString(R.string.irrota_kohta, (index + 1).toString()); row.addView(actions)
            } else button(row, getString(R.string.avaa_kohta, (index + 1).toString())) { showMedia(index) }
            rows.addView(row)
        }
    }
    private fun showMedia(index: Int, restore: Boolean = false) {
        if (!restore) videoPosition = 0
        viewing = index; surface(getString(R.string.collection_position, (index + 1).toString(), (targets.size).toString()))
        val target = targets[index]; val uri = Uri.parse(target.uri)
        val error = label(""); body.addView(error)
        if (target.isText) {
            val scroll = ScrollView(this)
            scroll.addView(label(target.text.orEmpty(), 20f).apply { setTextIsSelectable(true) })
            body.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        } else if (target.mime.startsWith("video/")) {
            val player = VideoView(this); video = player
            body.addView(player, LinearLayout.LayoutParams(-1, 0, 1f))
            val controls = MediaController(this); controls.setAnchorView(player); player.setMediaController(controls)
            player.setOnPreparedListener { player.seekTo(videoPosition); controls.show(0) }
            player.setOnErrorListener { _, _, _ -> error.text = getString(R.string.video_puuttuu_lukuoikeus_on_menetetty_tai_videomuotoa_ei_voi_tois); true }
            runCatching { player.setVideoURI(uri) }.onFailure { error.text = getString(R.string.videon_lukuoikeus_on_menetetty_kokoelma_sailyy) }
        } else {
            val image = ZoomImageView(this) { direction -> val next = index + direction; if (next in targets.indices) showMedia(next) }
            body.addView(image, LinearLayout.LayoutParams(-1, 0, 1f))
            load({ runCatching { access.display(uri) } }) { result -> result.onSuccess { image.setImageBitmap(it) }.onFailure { error.text = getString(R.string.kuva_puuttuu_tai_sen_lukuoikeus_on_menetetty_kokoelma_sailyy) } }
        }
        val navigation = LinearLayout(this); body.addView(navigation)
        if (index > 0) button(navigation, getString(R.string.edellinen)) { showMedia(index - 1) }
        if (index < targets.lastIndex) button(navigation, getString(R.string.seuraava)) { showMedia(index + 1) }
    }
    private fun showCover(frame: FrameLayout, selected: TagTarget) {
        val image = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; contentDescription = getString(R.string.collection_cover) }
        val status = label("", 12f)
        frame.addView(image, FrameLayout.LayoutParams(-1, -1)); frame.addView(status)
        thumbnails.bind(image, selected.uri) { ok -> if (!ok) status.text = getString(R.string.collection_cover_unavailable) }
    }
    private fun addCover(parent: LinearLayout, selected: TagTarget) {
        parent.addView(FrameLayout(this).apply { showCover(this, selected) }, LinearLayout.LayoutParams(-1, dp(180)))
    }
    private fun chooseCover() {
        AlertDialog.Builder(this).setTitle(R.string.choose_collection_cover)
            .setItems(arrayOf(getString(R.string.cover_from_collection), getString(R.string.cover_from_gallery), getString(R.string.cover_from_file))) { _, choice ->
                when (choice) {
                    0 -> {
                        val images = targets.filter { !it.isText && it.mime.startsWith("image/") }
                        if (images.isEmpty()) { toast(getString(R.string.no_collection_images)); return@setItems }
                        AlertDialog.Builder(this).setTitle(R.string.choose_collection_cover)
                            .setItems(images.mapIndexed { index, item -> "${index + 1}. ${item.name}" }.toTypedArray()) { _, index ->
                                val item = images[index]; cover = TagTarget(item.uri, item.mime, item.name); editor()
                            }.setNegativeButton(R.string.peruuta, null).show()
                    }
                    1 -> chooseGallery(true)
                    2 -> pick(true)
                }
            }.setNegativeButton(R.string.peruuta, null).show()
    }
    private fun chooseGallery(forCover: Boolean = false) {
        load({ PhoneGallery(this).load(app.store.entries()) }) { photos ->
            val dialogList = ListView(this)
            val picked = linkedSetOf<String>()
            val adapter = GalleryAdapter(this, thumbnails, { photo ->
                if (forCover) picked.clear()
                if (!picked.add(photo.storageUri)) picked.remove(photo.storageUri)
                (dialogList.adapter as GalleryAdapter).setSelection(picked)
            }, {})
            dialogList.adapter = adapter; adapter.submit(if (forCover) photos.filter { it.mime.startsWith("image/") } else photos, AppSettings(this).columns)
            AlertDialog.Builder(this).setTitle(getString(R.string.valitse_kuvat_ja_videot)).setView(dialogList)
                .setNegativeButton(getString(R.string.peruuta), null).setPositiveButton(getString(R.string.liita)) { _, _ ->
                    if (forCover) photos.firstOrNull { it.storageUri in picked }?.let { cover = TagTarget(it.storageUri, it.mime, it.name) }
                    else append(photos.filter { it.storageUri in picked }.map { CollectionItem(it.storageUri, it.mime, it.name) })
                    editor()
                }.show()
        }
    }
    private fun append(items: List<CollectionItem>) {
        val gallery = PhoneGallery(this)
        val keys = targets.filterNot { it.isText }.map { gallery.key(it.uri) }.toMutableSet()
        items.forEach { if (keys.add(gallery.key(it.uri))) targets.add(it) }
    }
    @Suppress("DEPRECATION")
    private fun pick(forCover: Boolean = false) {
        runCatching { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = if (forCover) "image/*" else "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, if (forCover) arrayOf("image/*") else arrayOf("image/*", "video/*"))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, !forCover); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }, if (forCover) 11 else 10) }.onFailure { toast(getString(R.string.tiedostonvalitsinta_ei_voitu_avata)) }
    }
    @Deprecated("Tiedostonvalitsimen tulos")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request !in listOf(10, 11) || result != RESULT_OK || data == null) return
        val uris = data.clipData?.let { clip -> (0 until clip.itemCount).map { clip.getItemAt(it).uri } } ?: listOfNotNull(data.data)
        load({ uris.map { uri ->
            val mime = contentResolver.getType(uri) ?: error(getString(R.string.tuntematon_mediatyyppi))
            require(request != 11 || mime.startsWith("image/")) { getString(R.string.collection_cover_image_required) }
            access.retain(uri); CollectionItem(uri.toString(), mime, access.name(uri))
        } }) {
            if (request == 11) it.firstOrNull()?.let { item -> cover = TagTarget(item.uri, item.mime, item.name) } else append(it)
            editor()
        }
    }
    private fun back() {
        if (busy) return
        when {
            viewing >= 0 -> { viewing = -1; open(id!!) }
            editing -> AlertDialog.Builder(this).setTitle(getString(R.string.hylataanko_tallentamattomat_muutokset)).setNegativeButton(getString(R.string.jatka_muokkausta), null)
                .setPositiveButton(getString(R.string.hylkaa)) { _, _ -> editing = false; overview() }.show()
            id != null -> overview()
            else -> finish()
        }
    }
}
