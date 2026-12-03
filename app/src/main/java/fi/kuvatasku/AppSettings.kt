package fi.kuvatasku

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle

/** Vain näkymäasetukset; ei mediaan tai hakutietokantaan kohdistuvia kirjoituksia. */
class AppSettings(private val context: Context) {
    private val preferences get() = context.getSharedPreferences("display_settings", Context.MODE_PRIVATE)
    var gridSize: Int
        get() = preferences.getInt("grid", 1).coerceIn(0, 2)
        set(value) { preferences.edit().putInt("grid", value.coerceIn(0, 2)).apply() }
    /** 0 local (default), 1 saved OneDrive notes, 2 both. */
    var searchSource: Int
        get() = preferences.getInt("search_source", 0).coerceIn(0, 2)
        set(value) { preferences.edit().putInt("search_source", value.coerceIn(0, 2)).apply() }
    var oldestFirst: Boolean
        get() = preferences.getBoolean("oldest", false)
        set(value) { preferences.edit().putBoolean("oldest", value).apply() }
    var appearance: Int
        get() = preferences.getInt("appearance", 0).coerceIn(0, 2)
        set(value) { preferences.edit().putInt("appearance", value.coerceIn(0, 2)).apply() }
    val columns get() = (if (context.resources.configuration.screenWidthDp >= 600) intArrayOf(7, 5, 3) else intArrayOf(5, 3, 2))[gridSize]
    fun order(photos: List<GalleryPhoto>) = if (!oldestFirst) photos else photos.sortedWith(compareBy<GalleryPhoto> { it.date <= 0 }.thenBy { it.date })
}

class AppColors(context: Context) {
    val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val background = if (dark) Color.rgb(18, 18, 18) else Color.WHITE
    val text = if (dark) Color.rgb(232, 234, 237) else Color.rgb(32, 33, 36)
    val secondary = if (dark) Color.rgb(189, 193, 198) else Color.rgb(95, 99, 104)
    val accent = if (dark) Color.rgb(138, 180, 248) else Color.rgb(26, 115, 232)
    val tile = if (dark) Color.rgb(48, 49, 52) else Color.rgb(235, 235, 235)
}

/** Sovelluskohtainen resurssikonteksti seuraa oletuksena järjestelmää. Pakotettu
 * ulkoasu ei muuta puhelimen asetuksia. Paluu asetuksista luo vanhan teeman näkymän
 * uudelleen, jolloin myös natiivit valikot ja lomakkeet saavat saman teeman. */
open class ThemedActivity : Activity() {
    private var attachedAppearance = 0
    override fun attachBaseContext(base: Context) {
        attachedAppearance = AppSettings(base).appearance
        val configured = if (attachedAppearance == 0) base else {
            val configuration = Configuration(base.resources.configuration)
            configuration.uiMode = (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (attachedAppearance == 2) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            base.createConfigurationContext(configuration)
        }
        super.attachBaseContext(configured)
    }
    override fun onCreate(state: Bundle?) {
        setTheme(if (AppColors(this).dark) R.style.AppThemeDark else R.style.AppTheme)
        super.onCreate(state)
    }
    override fun onResume() {
        super.onResume()
        if (attachedAppearance != AppSettings(this).appearance) recreate()
    }
}
