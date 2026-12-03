package fi.kuvatasku

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.WindowInsets
import android.widget.*
import android.window.OnBackInvokedDispatcher

class SettingsActivity : ThemedActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val settings = AppSettings(this)
        val colors = AppColors(this)
        val padding = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(colors.background)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(padding + bars.left, bars.top, padding + bars.right, bars.bottom); insets
            }
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_back); setColorFilter(colors.text); contentDescription = getString(R.string.takaisin)
            setOnClickListener { finish() }
        })
        header.addView(TextView(this).apply { text = getString(R.string.nayttoasetukset); textSize = 22f; setTextColor(colors.text) })
        root.addView(header)
        fun choice(title: String, values: Array<String>, selected: Int, save: (Int) -> Unit) {
            root.addView(Button(this).apply {
                text = getString(R.string.setting_value, title, values[selected]); contentDescription = title
                setOnClickListener {
                    AlertDialog.Builder(this@SettingsActivity).setTitle(title)
                        .setSingleChoiceItems(values, selected) { dialog, index -> save(index); dialog.dismiss(); recreate() }
                        .setNegativeButton(getString(R.string.peruuta), null).show()
                }
            })
        }
        choice(getString(R.string.ruudukon_koko), arrayOf(getString(R.string.pieni), getString(R.string.keskikokoinen), getString(R.string.suuri)), settings.gridSize) { settings.gridSize = it }
        choice(getString(R.string.kuvien_jarjestys), arrayOf(getString(R.string.uusimmat_ensin), getString(R.string.vanhimmat_ensin)), if (settings.oldestFirst) 1 else 0) { settings.oldestFirst = it == 1 }
        choice(getString(R.string.ulkoasu), arrayOf(getString(R.string.jarjestelman_mukainen), getString(R.string.vaalea), getString(R.string.tumma)), settings.appearance) { settings.appearance = it }
        choice(getString(R.string.search_source), arrayOf(getString(R.string.search_local), getString(R.string.search_onedrive), getString(R.string.search_both)), settings.searchSource) { settings.searchSource = it }
        root.addView(Button(this).apply {
            text = getString(R.string.backup_title)
            setOnClickListener { startActivity(Intent(this@SettingsActivity, BackupActivity::class.java)) }
        })
        setContentView(root); root.requestApplyInsets()
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { finish() }
    }
}
