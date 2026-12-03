package fi.kuvatasku

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.provider.MediaStore as AndroidMediaStore
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.*
import android.view.inputmethod.InputMethodManager
import android.widget.*
import android.window.OnBackInvokedDispatcher
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Puhelimen galleria. Selaaminen ei tallenna kuvia sovellukseen eikä muuta tiedostoja.
 * Metatiedot muokataan erillisessä näkymässä; selaaminen ei muuta tiedostoja.
 */
class GalleryActivity : ThemedActivity() {
    private val app get() = application as KuvaTaskuApp
    private val gallery by lazy { PhoneGallery(this) }
    private val access by lazy { MediaAccess(contentResolver) }
    private val thumbnails by lazy { ThumbnailLoader(contentResolver) }
    private val imageWorker = Executors.newSingleThreadExecutor()
    private var videoView: VideoView? = null
    private var videoUri: String? = null
    private var videoPosition = 0
    private fun releaseVideo() { videoView?.let { videoPosition = it.currentPosition; it.stopPlayback() }; videoView = null }
    private var imageTask: Future<*>? = null
    private val ink get() = AppColors(this@GalleryActivity).text
    private val blue get() = AppColors(this@GalleryActivity).accent
    private var allPhotos = emptyList<GalleryPhoto>()
    private var visiblePhotos = emptyList<GalleryPhoto>()
    private var selected: GalleryPhoto? = null
    private var query = ""
    private var album: String? = null
    private var tab = 0
    private var tagFilter: String? = null
    private var tagTitle = ""
    private var searching = false
    private var focusSearch = false
    private var generation = 0
    private var gridPosition = 0
    private var gridOffset = 0
    private var list: ListView? = null
    private var savedState: Bundle? = null
    private var permissionState = ""
    private var displaySettings = ""
    private val chosenPhotos = linkedMapOf<String, GalleryPhoto>()
    private var restoreSelection = emptySet<String>()
    private var selectionMode: ActionMode? = null
    private var photoAdapter: GalleryAdapter? = null
    private var trashPending = false
    private var trashRequestLaunched = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val restoredState = UiDraft.restore(this, state)
        videoUri = restoredState?.getString("videoUri"); videoPosition = restoredState?.getInt("videoPosition") ?: 0
        savedState = restoredState
        trashPending = restoredState?.getBoolean("trashPending") ?: false
        trashRequestLaunched = trashPending
        query = restoredState?.getString("query") ?: ""; album = restoredState?.getString("album")
        tab = restoredState?.getInt("tab") ?: 0; tagFilter = restoredState?.getString("tag"); tagTitle = restoredState?.getString("tagTitle") ?: ""; searching = restoredState?.getBoolean("searching") ?: false
        gridPosition = restoredState?.getInt("position") ?: 0; gridOffset = restoredState?.getInt("offset") ?: 0
        restoreSelection = restoredState?.getStringArrayList("selection")?.toSet() ?: emptySet()
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        browser()
        if (!gallery.hasAccess() && !getPreferences(MODE_PRIVATE).getBoolean("gallery_permission_asked", false)) requestPhotos()
    }
    override fun onResume() {
        super.onResume()
        val settings = AppSettings(this)
        val currentDisplay = "${settings.gridSize}/${settings.oldestFirst}"
        if (displaySettings.isNotEmpty() && displaySettings != currentDisplay) { gridPosition = 0; gridOffset = 0 }
        displaySettings = currentDisplay
        val state = "${gallery.hasAccess()}/${gallery.hasFullAccess()}"
        thumbnails.clear(); permissionState = state
        // Käyttöoikeutta ei oleteta pysyväksi eikä rajattua kirjastoa tallenneta levylle.
        if (selected == null) browser() else {
            val photo = selected!!
            app.io.execute {
                val updated = photo.copy(entry = app.store.find(photo.storageUri))
                runOnUiThread { if (!isDestroyed && selected?.uri == photo.uri) {
                    visiblePhotos = visiblePhotos.map { if (it.uri == photo.uri) updated else it }
                    showPhoto(updated)
                } }
            }
        }
    }
    override fun onPause() { releaseVideo(); rememberScroll(); super.onPause() }
    override fun onDestroy() { generation++; finishSelection(); thumbnails.close(); imageWorker.shutdownNow(); super.onDestroy() }
    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state); rememberScroll()
        state.putString("videoUri", videoUri); state.putInt("videoPosition", videoView?.currentPosition ?: videoPosition)
        state.putString("query", query); state.putString("album", album)
        state.putInt("tab", tab); state.putString("tag", tagFilter); state.putString("tagTitle", tagTitle); state.putBoolean("searching", searching)
        state.putInt("position", gridPosition); state.putInt("offset", gridOffset)
        selected?.let { state.putString("photo", it.uri); state.putString("entry_id", it.entry?.id); state.putString("name", it.name); state.putString("mime", it.mime) }
        state.putStringArrayList("selection", ArrayList(chosenPhotos.keys))
        state.putBoolean("trashPending", trashRequestLaunched)
        UiDraft.save(this, state)
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun text(value: String, size: Float = 16f, color: Int = ink) = TextView(this).apply { text = value; textSize = size; setTextColor(color); gravity = Gravity.CENTER_VERTICAL }
    private fun icon(resource: Int, description: String, color: Int = ink, action: () -> Unit) = ImageButton(this).apply {
        setImageResource(resource); setColorFilter(color); contentDescription = description
        setBackgroundResource(android.R.drawable.list_selector_background); setPadding(dp(12), dp(12), dp(12), dp(12))
        setOnClickListener { action() }; layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
    }
    /** Sisennykset käsitellään kerran uloimmassa näkymässä, myös näppäimistön näkyessä. */
    private fun surface(dark: Boolean = false): FrameLayout {
        releaseVideo()
        generation++
        val root = FrameLayout(this).apply {
            setBackgroundColor(if (dark) Color.BLACK else AppColors(this@GalleryActivity).background)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars()); val ime = insets.getInsets(WindowInsets.Type.ime())
                view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom)); insets
            }
        }
        // Android 13:n valmistajaversio tarvitsee decor-näkymän ennen järjestelmäpalkkien käsittelyä.
        setContentView(root)
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (dark || AppColors(this@GalleryActivity).dark) 0 else light, light)
        @Suppress("DEPRECATION")
        window.statusBarColor = if (dark) Color.BLACK else AppColors(this@GalleryActivity).background
        @Suppress("DEPRECATION")
        window.navigationBarColor = if (dark) Color.BLACK else AppColors(this@GalleryActivity).background
        root.requestApplyInsets(); return root
    }
    private fun rememberScroll() { list?.let { gridPosition = it.firstVisiblePosition; gridOffset = it.getChildAt(0)?.top ?: 0 } }

    private fun browser() {
        selected = null; imageTask?.cancel(true)
        val root = surface(); val body = column(); root.addView(body, FrameLayout.LayoutParams(-1, -1))
        val toolbar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(4), 0) }
        val tagOverview = tab == 2 && tagFilter == null
        if (album != null || tagFilter != null) {
            toolbar.addView(icon(R.drawable.ic_back, if (tagFilter != null) getString(R.string.takaisin_tunnisteisiin) else getString(R.string.takaisin_albumeihin)) { finishSelection(); album = null; tagFilter = null; query = ""; searching = false; gridPosition = 0; browser() })
            toolbar.addView(text(if (tagFilter != null) tagTitle else album!!, 20f).apply { isSingleLine = true }, LinearLayout.LayoutParams(0, dp(56), 1f))
        } else {
            val tabs = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            listOf(getString(R.string.kuvat), getString(R.string.albumit), getString(R.string.tunnisteet)).forEachIndexed { index, value ->
                tabs.addView(text(value, 18f, if (tab == index) ink else AppColors(this@GalleryActivity).secondary).apply {
                    setPadding(dp(8), 0, dp(8), 0); minHeight = dp(56)
                    if (tab == index) setTypeface(typeface, Typeface.BOLD)
                    isSelected = tab == index
                    setOnClickListener { finishSelection(); tab = index; album = null; tagFilter = null; gridPosition = 0; query = ""; searching = false; browser() }
                })
            }
            toolbar.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tabs) }, LinearLayout.LayoutParams(0, dp(56), 1f))
        }
        toolbar.addView(icon(R.drawable.ic_search, if (tagOverview) getString(R.string.hae_tunnisteita) else getString(R.string.hae_kuvien_ja_videoiden_tiedoista)) { searching = !searching; focusSearch = searching; if (!searching) query = ""; gridPosition = 0; browser() })
        val more = icon(R.drawable.ic_more, getString(R.string.lisaa_vaihtoehtoja)) {}
        more.setOnClickListener {
            PopupMenu(this, more).apply {
                menu.add(getString(R.string.kokoelmat)).setOnMenuItemClickListener {
                    startActivity(Intent(this@GalleryActivity, InstructionsActivity::class.java)); true
                }
                menu.addSubMenu(getString(R.string.asetukset)).apply {
                    add(getString(R.string.onedrive_yhteys)).setOnMenuItemClickListener {
                        startActivity(Intent(this@GalleryActivity, OneDriveActivity::class.java)); true
                    }
                    add(getString(R.string.nayttoasetukset)).setOnMenuItemClickListener {
                        startActivity(Intent(this@GalleryActivity, SettingsActivity::class.java)); true
                    }
                    add(getString(R.string.virkista_hakutietokanta)).setOnMenuItemClickListener {
                        startActivity(Intent(this@GalleryActivity, RefreshActivity::class.java)); true
                    }
                }
                menu.add(getString(R.string.hallitse_tunnisteita)).setOnMenuItemClickListener {
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent(this@GalleryActivity, TagManagerActivity::class.java), 50); true
                }
                menu.add(getString(R.string.valitse_kuva_tai_video_tiedostosta)).setOnMenuItemClickListener { pick(); true }
                menu.add(getString(R.string.sovelluksen_kayttooikeudet)).setOnMenuItemClickListener { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))); true }
                menu.add(getString(R.string.tietoa_sovelluksesta)).setOnMenuItemClickListener { startActivity(Intent(this@GalleryActivity, AboutActivity::class.java)); true }
            }.show()
        }
        toolbar.addView(more); body.addView(toolbar)
        var searchField: EditText? = null
        if (searching || query.isNotEmpty()) {
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), 0, dp(8), 0) }
            searchField = EditText(this).apply { hint = if (tagOverview) getString(R.string.hae_tunnistetta) else getString(R.string.hae_kuvien_ja_videoiden_tiedoista); contentDescription = getString(R.string.hakusana); isSingleLine = true; textSize = 16f; setText(query); setSelectAllOnFocus(true) }
            row.addView(searchField, LinearLayout.LayoutParams(0, dp(48), 1f))
            row.addView(icon(R.drawable.ic_close, getString(R.string.tyhjenna_haku)) { searchField.setText("") }); body.addView(row)
        }
        if (!gallery.hasFullAccess()) body.addView(text(if (gallery.hasAccess()) getString(R.string.naytetaan_sallitut_kuvat_muuta_valintaa) else getString(R.string.nayta_puhelimen_kuvat_salli_lukuoikeus), 14f, blue).apply {
            setPadding(dp(20), dp(12), dp(20), dp(12)); minHeight = dp(48); setOnClickListener { requestPhotos() }
        })
        val frame = FrameLayout(this); body.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        val empty = text(getString(R.string.ladataan_kuvia), 15f, AppColors(this@GalleryActivity).secondary).apply { gravity = Gravity.CENTER; setPadding(dp(24), 0, dp(24), 0) }
        list = ListView(this).apply { divider = null; dividerHeight = dp(2); isVerticalScrollBarEnabled = true }
        val instructionResults = column()
        list!!.addHeaderView(instructionResults, null, false)
        frame.addView(list, FrameLayout.LayoutParams(-1, -1)); frame.addView(empty, FrameLayout.LayoutParams(-1, -1))
        val adapter = GalleryAdapter(this, thumbnails,
            { photo -> if (chosenPhotos.isNotEmpty()) toggleSelection(photo) else { rememberScroll(); showPhoto(photo) } },
            { photo -> toggleSelection(photo) })
        photoAdapter = adapter
        list!!.adapter = adapter
        val request = generation
        app.io.execute {
            val activeAccount = getSharedPreferences("onedrive", android.content.Context.MODE_PRIVATE).getString("account", null)
            val searchSource = AppSettings(this).searchSource
            val cloudResults = runCatching { if (activeAccount == null || searchSource == 0) emptyList() else CloudNotes(this).use { it.all(activeAccount) } }.getOrDefault(emptyList())
            val result = runCatching { val photos = gallery.load(app.store.entries()); Triple(photos, if (tagOverview) tagGroups(photos) else emptyList(), app.store.instructions()) }
            runOnUiThread {
                if (isDestroyed || request != generation) return@runOnUiThread
                result.onSuccess { (photos, loadedTagGroups, instructions) ->
                    allPhotos = AppSettings(this).order(photos)
                    // Palauta vain edelleen saatavilla olevat kohteet, ei vanhaa kirjastokopiota.
                    val wanted = restoreSelection.takeIf { it.isNotEmpty() } ?: chosenPhotos.keys.toSet()
                    val available = photos.associateBy { it.storageUri }
                    chosenPhotos.clear()
                    wanted.forEach { uri -> available[uri]?.let { chosenPhotos[uri] = it } }
                    restoreSelection = emptySet()
                    // Myös latauksen aikana kirjoitettu hakusana otetaan mukaan ensimmäiseen tulokseen.
                    query = searchField?.text?.toString() ?: query
                    fun filter() {
                        val key = searchKey(query)
                        instructionResults.removeAllViews()
                        val matchingCloud = if (key.isNotEmpty() && !tagOverview) cloudResults.filter { it.metadata.matches(key) } else emptyList()
                        matchingCloud.forEach { note ->
                            instructionResults.addView(text("OneDrive: ${note.item.name}", 17f, blue).apply {
                                minHeight = dp(48)
                                setOnClickListener { startActivity(Intent(this@GalleryActivity, CloudMediaActivity::class.java)
                                    .putExtra("account", note.account).putExtra("item", CloudNotes.encode(note.item).toString())) }
                            })
                        }
                        val matchingInstructions = if (key.isNotEmpty() && !tagOverview && searchSource != 1) instructions.filter { it.matches(key) } else emptyList()
                        matchingInstructions.forEach { instruction ->
                            instructionResults.addView(text(getString(R.string.kokoelma, instruction.title, (instruction.items.size).toString()), 17f, blue).apply {
                                minHeight = dp(48); setPadding(dp(16), dp(8), dp(16), dp(8))
                                setOnClickListener { startActivity(Intent(this@GalleryActivity, InstructionsActivity::class.java).putExtra("instruction", instruction.id)) }
                            })
                        }
                        visiblePhotos = allPhotos.filter { (album == null || it.album == album) && (tagFilter == null || matchesTag(it, tagFilter!!)) && (key.isEmpty() || (searchSource != 1 && it.entry?.matches(key) == true)) }
                        empty.visibility = if (visiblePhotos.isEmpty() && matchingInstructions.isEmpty() && matchingCloud.isEmpty()) View.VISIBLE else View.GONE
                        empty.text = if (query.isNotEmpty()) getString(R.string.ei_kuvia_talla_hakusanalla) else if (gallery.hasAccess()) getString(R.string.ei_kuvia) else getString(R.string.salli_kuvien_lukuoikeus_nahdaksesi_puhelimen_gallerian)
                        if (tagOverview) {
                            val groups = loadedTagGroups.filter { key.isEmpty() || searchKey(it.title).contains(key) }
                            visiblePhotos = emptyList()
                            empty.visibility = if (groups.isEmpty()) View.VISIBLE else View.GONE
                            if (key.isNotEmpty()) empty.text = getString(R.string.ei_tunnisteita_talla_hakusanalla)
                            list!!.adapter = PhotoGroupsAdapter(this@GalleryActivity, thumbnails, groups) { group ->
                                tagFilter = group.key; tagTitle = group.title; query = ""; searching = false; gridPosition = 0; browser()
                            }
                        } else if (tab == 1 && album == null && query.isEmpty()) showAlbums(list!!, visiblePhotos)
                        else { list!!.adapter = adapter; adapter.submit(visiblePhotos, AppSettings(this).columns) }
                    }
                    filter(); list!!.setSelectionFromTop(gridPosition, gridOffset)
                    updateSelection()
                    searchField?.addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { query = s.toString(); gridPosition = 0; filter() }
                        override fun afterTextChanged(s: Editable?) {}
                    })
                    if (focusSearch) { focusSearch = false; searchField?.requestFocus(); (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(searchField, 0) }
                    val restore = savedState; savedState = null
                    restore?.getString("photo")?.let { uri ->
                        showPhoto(allPhotos.firstOrNull { it.uri == uri || (restore.getString("entry_id") != null && it.entry?.id == restore.getString("entry_id")) } ?: GalleryPhoto(uri, restore.getString("name") ?: getString(R.string.kuva), restore.getString("mime") ?: "image/jpeg", 0, getString(R.string.tallennetut_viitteet)))
                    }
                }.onFailure { empty.text = getString(R.string.kuvia_ei_voitu_lukea_tarkista_lukuoikeus_valikosta); empty.visibility = View.VISIBLE }
            }
        }
    }

    /** Albumin kansikuva on sen oikea uusin kuva. Tiedostoja ei siirretä albumeihin. */
    private fun showAlbums(target: ListView, photos: List<GalleryPhoto>) {
        val groups = photos.groupBy { it.album }.entries.sortedBy { it.key.lowercase() }.map { PhotoGroup(it.key, it.key, it.value.sortedByDescending { photo -> photo.date }) }
        target.adapter = PhotoGroupsAdapter(this, thumbnails, groups) { group -> album = group.key; gridPosition = 0; browser() }
    }

    /** Kuva täyttää katselualueen. Tekstikenttä avataan vasta tunnistepainikkeesta. */
    private fun showPhoto(photo: GalleryPhoto) {
        currentFocus?.let { (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(it.windowToken, 0) }
        selected = photo; list = null; imageTask?.cancel(true)
        val root = surface(true); val request = generation
        val image = ZoomImageView(this) { direction ->
            val index = visiblePhotos.indexOfFirst { it.uri == selected?.uri }
            if (index >= 0) visiblePhotos.getOrNull(index + direction)?.let { showPhoto(it) }
        }
        root.addView(image, FrameLayout.LayoutParams(-1, -1))
        val error = text("", 15f, Color.WHITE).apply { gravity = Gravity.CENTER; setPadding(dp(32), 0, dp(32), 0) }
        root.addView(error, FrameLayout.LayoutParams(-1, -1))
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(0x99000000.toInt()); setPadding(dp(4), 0, dp(4), 0) }
        top.addView(icon(R.drawable.ic_back, getString(R.string.takaisin_galleriaan), Color.WHITE) { browser() })
        top.addView(text(photo.entry?.title?.takeIf { it.isNotBlank() } ?: photo.day?.toString() ?: photo.name, 16f, Color.WHITE).apply { isSingleLine = true }, LinearLayout.LayoutParams(0, dp(56), 1f))
        top.addView(icon(R.drawable.ic_open, getString(R.string.avaa_katseluohjelmassa), Color.WHITE) { runCatching { startActivity(access.viewer(Uri.parse(photo.storageUri), photo.mime)) }.onFailure { toast(getString(R.string.kuvaa_ei_voi_avata)) } })
        root.addView(top, FrameLayout.LayoutParams(-1, dp(56), Gravity.TOP))
        val bottom = column().apply { setBackgroundColor(0xB3000000.toInt()); setPadding(dp(16), dp(8), dp(16), dp(12)) }
        photo.entry?.tags?.takeIf { it.isNotEmpty() }?.let { bottom.addView(text(it.joinToString(getString(R.string.tag_bullet_separator)), 14f, Color.WHITE).apply { maxLines = 2; gravity = Gravity.CENTER }) }
        val tag = LinearLayout(this).apply { gravity = Gravity.CENTER; minimumHeight = dp(56); setOnClickListener { editTags() }; contentDescription = getString(R.string.muokkaa_median_tietoja); isFocusable = true }
        tag.addView(icon(R.drawable.ic_tag, getString(R.string.kuvan_tai_videon_tiedot), Color.WHITE) { editTags() }); tag.addView(text(getString(R.string.tiedot), 14f, Color.WHITE))
        val actions = FrameLayout(this)
        actions.addView(tag, FrameLayout.LayoutParams(-2, dp(56), Gravity.CENTER))
        actions.addView(icon(R.drawable.ic_trash, getString(R.string.siirra_kuva_roskakoriin), Color.WHITE) { confirmTrash(listOf(photo)) },
            FrameLayout.LayoutParams(dp(48), dp(56), Gravity.START or Gravity.CENTER_VERTICAL))
        bottom.addView(actions)
        actions.addView(icon(R.drawable.ic_share, getString(R.string.jaa_kuva_tai_video), Color.WHITE) { sharePhotos(listOf(photo)) },
            FrameLayout.LayoutParams(dp(48), dp(56), Gravity.END or Gravity.CENTER_VERTICAL))
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        if (photo.isVideo) {
            if (videoUri != photo.storageUri) videoPosition = 0
            videoUri = photo.storageUri
            val video = VideoView(this); videoView = video
            root.addView(video, 0, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER).apply { topMargin = dp(56); bottomMargin = dp(112) })
            image.visibility = View.GONE
            val controls = MediaController(this); controls.setAnchorView(video); video.setMediaController(controls)
            video.setOnPreparedListener { video.seekTo(videoPosition); controls.show(0) }
            video.setOnErrorListener { _, _, extra ->
                error.text = if (extra == android.media.MediaPlayer.MEDIA_ERROR_UNSUPPORTED || extra == android.media.MediaPlayer.MEDIA_ERROR_MALFORMED) getString(R.string.videomuotoa_ei_voida_toistaa_kokeile_ulkoista_katseluohjelmaa) else getString(R.string.video_ei_ole_saatavilla_tai_sita_ei_voida_toistaa_tallennetut_tie)
                true
            }
            imageTask = imageWorker.submit {
                val readable = runCatching { contentResolver.openAssetFileDescriptor(Uri.parse(photo.storageUri), "r")?.use { } ?: error(getString(R.string.puuttuva_video)) }
                runOnUiThread {
                    if (!isDestroyed && generation == request && videoView === video) {
                        readable.onSuccess { video.setVideoURI(Uri.parse(photo.storageUri)) }
                            .onFailure { error.text = getString(R.string.video_puuttuu_tai_sen_lukuoikeus_on_menetetty_tallennetut_tiedot_) }
                    }
                }
            }
            return
        }
        imageTask = imageWorker.submit {
            val result = runCatching { access.display(Uri.parse(photo.storageUri)) }
            runOnUiThread { if (!isDestroyed && generation == request) result.onSuccess { image.setImageBitmap(it) }.onFailure { error.text = getString(R.string.kuva_ei_ole_saatavilla_tallennetut_tiedot_sailyvat) } }
        }
    }

    /** Android hoitaa roskakorisiirron. Tietokannan merkintöjä ei poisteta:
     * palautettu kuva saa samasta tiedostoviitteestä aiemmat tunnisteensa takaisin.
     * Puuttuvaa tai muuta kuin paikallista MediaStore-kuvaa ei poisteta toisella tavalla.
     */
    private fun confirmTrash(photos: List<GalleryPhoto>) {
        if (trashPending || photos.isEmpty()) return
        val targets = photos.distinctBy { it.storageUri }
        trashPending = true
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.siirra_roskakoriin))
            .setMessage(if (targets.size == 1) getString(R.string.siirretaanko_kuva_puhelimen_roskakoriin)
                else getString(R.string.siirretaanko_kuvaa_puhelimen_roskakoriin, (targets.size).toString()))
            .setNegativeButton(getString(R.string.peruuta)) { _, _ -> trashPending = false }
            .setOnCancelListener { trashPending = false }
            .setPositiveButton(getString(R.string.siirra_roskakoriin)) { _, _ ->
                app.io.execute {
                    val result = runCatching {
                        val uris = targets.map { photo ->
                            val source = Uri.parse(photo.uri)
                            val uri = if (source.authority == "media") source
                                else AndroidMediaStore.getMediaUri(this, source)
                            require(uri != null && uri.authority == "media" && uri.lastPathSegment?.toLongOrNull() != null) {
                                getString(R.string.kuva_ei_ole_puhelimen_mediakirjastossa)
                            }
                            uri
                        }.distinct()
                        AndroidMediaStore.createTrashRequest(contentResolver, uris, true)
                    }
                    runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        result.onSuccess {
                            runCatching { trashRequestLaunched = true; startIntentSenderForResult(it.intentSender, 40, null, 0, 0, 0) }
                                .onFailure { trashRequestLaunched = false; trashPending = false; toast(getString(R.string.roskakoripyyntoa_ei_voitu_avata_kuvia_ei_poistettu)) }
                        }.onFailure {
                            trashPending = false
                            toast(getString(R.string.kuvia_ei_voitu_siirtaa_roskakoriin_tarkista_tiedostot_ja_kayttooi))
                        }
                    }
                }
            }.show()
    }
    private fun editTags() { selected?.let { editMetadata(listOf(it), false) } }

    private fun editMetadata(photos: List<GalleryPhoto>, batch: Boolean) {
        startActivity(Intent(this, MetadataActivity::class.java).apply {
            val targetState = Bundle().apply {
                                    putStringArrayList("uris", ArrayList(photos.map { it.storageUri }))
                                    putStringArrayList("mimes", ArrayList(photos.map { it.mime }))
                                    putStringArrayList("names", ArrayList(photos.map { it.name }))
                                }
                                UiDraft.save(this@GalleryActivity, targetState, reuse = false)
                                putExtra("target_state", targetState)
            putExtra("batch", batch)
        })
    }

    /** Pitkä painallus aloittaa valinnan; lyhyt painallus muuttaa sitä valintatilassa. */
    private fun toggleSelection(photo: GalleryPhoto) {
        rememberScroll()
        if (chosenPhotos.remove(photo.storageUri) == null) chosenPhotos[photo.storageUri] = photo
        currentFocus?.let { (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(it.windowToken, 0); it.clearFocus() }
        updateSelection()
    }

    private fun updateSelection() {
        photoAdapter?.setSelection(chosenPhotos.keys)
        if (chosenPhotos.isEmpty()) { finishSelection(); return }
        if (selectionMode == null) selectionMode = startActionMode(object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.add(0, 1, 0, getString(R.string.lisaa_tunnisteet)).setIcon(R.drawable.ic_tag).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menu.add(0, 2, 1, getString(R.string.valitse_kaikki_nakymasta))
                menu.add(0, 3, 2, getString(R.string.siirra_roskakoriin)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
                menu.add(0, 4, 3, getString(R.string.jaa)).setIcon(R.drawable.ic_share).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                return true
            }
            override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean = when (item.itemId) {
                1 -> { editBatchTags(); true }
                4 -> { sharePhotos(chosenPhotos.values.toList()); true }
                3 -> { confirmTrash(chosenPhotos.values.toList()); true }
                2 -> { visiblePhotos.forEach { chosenPhotos[it.storageUri] = it }; updateSelection(); true }
                else -> false
            }
            override fun onDestroyActionMode(mode: ActionMode) {
                if (selectionMode === mode) { selectionMode = null; chosenPhotos.clear(); photoAdapter?.setSelection(emptySet()) }
            }
        })
        selectionMode?.title = getString(R.string.valittuna, (chosenPhotos.size).toString())
    }

    private fun finishSelection() {
        chosenPhotos.clear()
        val mode = selectionMode; selectionMode = null; mode?.finish()
        photoAdapter?.setSelection(emptySet())
    }

    private var sharing = false
    private fun sharePhotos(photos: List<GalleryPhoto>) {
        if (sharing || photos.isEmpty()) return
        sharing = true
        // Myös tiedostopalvelun luku voi odottaa: sitä ei tehdä käyttöliittymäsäikeessä.
        app.io.execute {
            val result = runCatching { access.share(photos) }
            runOnUiThread {
                sharing = false
                if (isDestroyed || isFinishing) return@runOnUiThread
                result.onSuccess { intent ->
                    runCatching { startActivity(intent) }.onFailure { toast(getString(R.string.jakovalikkoa_ei_voitu_avata)) }
                }.onFailure { toast(getString(R.string.kuvia_ei_voitu_jakaa_tarkista_tiedostojen_saatavuus_ja_lukuoikeus)) }
            }
        }
    }

    /** Erä lisää tunnisteita. Yksittäisen kuvan korvaava muokkaustoiminto ei osallistu tähän. */
    private fun editBatchTags() {
        if (chosenPhotos.isEmpty()) return
        val photos = chosenPhotos.values.toList()
        finishSelection(); editMetadata(photos, true)
    }

    @Suppress("DEPRECATION")
    private fun pick() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"; putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*")); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) }
        runCatching { startActivityForResult(intent, 10) }.onFailure { toast(getString(R.string.tiedostonvalitsinta_ei_voitu_avata)) }
    }
    @Deprecated("Järjestelmän tiedostonvalitsimen tulos")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 50 && resultCode == RESULT_OK) {
            tagFilter = null; tagTitle = ""; query = ""; searching = false; gridPosition = 0; browser(); return
        }
        if (requestCode == 40) {
            trashRequestLaunched = false
            trashPending = false
            if (resultCode == RESULT_OK) {
                savedState = null; restoreSelection = emptySet()
                finishSelection(); thumbnails.clear(); browser()
            } else toast(getString(R.string.roskakorisiirto_peruttiin))
            return
        }
        if (requestCode != 10 || resultCode != RESULT_OK) return
        val uri = data?.data ?: return; val request = ++generation
        app.io.execute {
            val result = runCatching { access.retain(uri); GalleryPhoto(uri.toString(), access.name(uri), contentResolver.getType(uri) ?: "image/jpeg", 0, getString(R.string.tallennetut_viitteet), app.store.find(uri.toString())) }
            runOnUiThread { if (!isDestroyed && generation == request) result.onSuccess { showPhoto(it) }.onFailure { toast(getString(R.string.pysyvaa_lukuoikeutta_ei_saatu)) } }
        }
    }
    private fun requestPhotos() {
        getPreferences(MODE_PRIVATE).edit().putBoolean("gallery_permission_asked", true).apply()
        requestPermissions(if (Build.VERSION.SDK_INT >= 34) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) else arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO), 20)
    }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, grants: IntArray) { super.onRequestPermissionsResult(code, permissions, grants); if (code == 20) { thumbnails.clear(); browser() } }
    private fun back() {
        when {
            chosenPhotos.isNotEmpty() -> finishSelection()
            selected != null -> browser()
            query.isNotEmpty() || searching -> { query = ""; searching = false; browser() }
            tagFilter != null -> { tagFilter = null; gridPosition = 0; browser() }
            album != null -> { album = null; gridPosition = 0; browser() }
            else -> finish()
        }
    }
    private fun toast(value: String) { Toast.makeText(this, value, Toast.LENGTH_SHORT).show() }
}
