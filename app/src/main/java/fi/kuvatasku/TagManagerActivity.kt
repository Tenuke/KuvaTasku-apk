package fi.kuvatasku

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.WindowInsets
import android.widget.*
import android.window.OnBackInvokedDispatcher

/** Luettelo sisältää myös puuttuvan median tunnisteet. Vain käyttäjän valitsema muutos
 * avaa muokkauspolun; pelkkä listan selaaminen ei kirjoita tietokantaan tai tiedostoihin.
 */
class TagManagerActivity : ThemedActivity() {
    private val app get() = application as KuvaTaskuApp
    private lateinit var list: ListView
    private lateinit var status: TextView
    private var generation = 0
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { finish() }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(AppColors(this@TagManagerActivity).background)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(dp(16) + bars.left, dp(8) + bars.top, dp(16) + bars.right, dp(8) + bars.bottom); insets
            }
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_back); setColorFilter(AppColors(context).text); contentDescription = getString(R.string.takaisin_galleriaan)
            setBackgroundResource(android.R.drawable.list_selector_background); setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(TextView(this).apply { text = getString(R.string.hallitse_tunnisteita); textSize = 22f; setTextColor(AppColors(this@TagManagerActivity).text) })
        root.addView(header)
        status = TextView(this).apply { text = getString(R.string.valitse_tunniste_nimetaksesi_sen_uudelleen_tai_poistaaksesi_sen_k); setPadding(0, dp(12), 0, dp(12)) }
        root.addView(status)
        root.addView(Button(this).apply {
            text = getString(R.string.cloud_manage_tags)
            setOnClickListener {
                val account = getSharedPreferences("onedrive", android.content.Context.MODE_PRIVATE).getString("account", null)
                if (account == null) startActivity(Intent(this@TagManagerActivity, OneDriveActivity::class.java))
                else startActivity(Intent(this@TagManagerActivity, CloudBatchActivity::class.java).putExtra("account", account))
            }
        })
        list = ListView(this); root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root); root.requestApplyInsets()
    }
    @Deprecated("Muokkausnäkymän tulos")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request == 10 && result == RESULT_OK) setResult(RESULT_OK)
    }
    override fun onResume() { super.onResume(); load() }
    override fun onPause() { generation++; super.onPause() }
    private fun load() {
        val request = ++generation
        app.io.execute {
            val result = runCatching {
                val grouped = mutableMapOf<String, MutableList<MediaEntry>>()
                app.store.entries().forEach { entry -> entry.tags.forEach { tag -> grouped.getOrPut(searchKey(tag)) { mutableListOf() }.add(entry) } }
                app.store.tagNames().map { name -> name to grouped[searchKey(name)].orEmpty() }
            }
            runOnUiThread {
                if (isDestroyed || request != generation) return@runOnUiThread
                result.onSuccess { tags ->
                    if (tags.isEmpty()) status.text = getString(R.string.ei_viela_tunnisteita_lisaa_ensimmainen_kuvan_tai_videon_tiedot_na)
                    list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, tags.map { (name, entries) -> getString(R.string.kohdetta, name, (entries.size).toString()) })
                    list.setOnItemClickListener { _, _, position, _ ->
                        val (name, entries) = tags[position]
                        AlertDialog.Builder(this).setTitle(name).setItems(arrayOf(getString(R.string.nimea_uudelleen), getString(R.string.poista_tunniste_kaikilta))) { _, action ->
                            @Suppress("DEPRECATION")
                            startActivityForResult(Intent(this, MetadataActivity::class.java).apply {
                                putExtra("tag_key", searchKey(name)); putExtra("tag_name", name); putExtra("delete_tag", action == 1)
                                val targetState = Bundle().apply {
                                    putStringArrayList("uris", ArrayList(entries.map { it.uri }))
                                    putStringArrayList("mimes", ArrayList(entries.map { it.mime }))
                                    putStringArrayList("names", ArrayList(entries.map { it.name }))
                                }
                                UiDraft.save(this@TagManagerActivity, targetState, reuse = false)
                                putExtra("target_state", targetState)
                            }, 10)
                        }.setNegativeButton(getString(R.string.peruuta), null).show()
                    }
                }.onFailure { status.text = it.message ?: getString(R.string.tunnisteita_ei_voitu_lukea) }
            }
        }
    }
}
