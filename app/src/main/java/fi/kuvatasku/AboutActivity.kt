package fi.kuvatasku

import android.app.Activity
import android.content.Intent
import android.content.ActivityNotFoundException
import android.net.Uri
import android.widget.Toast
import android.widget.Button
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.WindowInsets
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedDispatcher

/** Sovelluksen tiedot omassa lukevassa näkymässä. Versionumero otetaan asennetusta
 * paketista, jotta se vastaa aina käyttäjän todellista sovellusversiota.
 */
class AboutActivity : ThemedActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { finish() }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(AppColors(this@AboutActivity).background)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        val toolbar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        toolbar.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_back); setColorFilter(AppColors(context).text)
            contentDescription = getString(R.string.takaisin)
            setBackgroundResource(android.R.drawable.list_selector_background)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        toolbar.addView(TextView(this).apply {
            text = getString(R.string.tietoa_sovelluksesta); textSize = 20f; setTextColor(AppColors(this@AboutActivity).text)
            setPadding(dp(8), 0, dp(16), 0); gravity = Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(0, dp(56), 1f))
        root.addView(toolbar)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(32))
        }
        fun paragraph(value: String, heading: Boolean = false) {
            content.addView(TextView(this).apply {
                text = value; textSize = if (heading) 18f else 16f
                setTextColor(AppColors(this@AboutActivity).text)
                if (heading) { setTypeface(typeface, Typeface.BOLD); setAccessibilityHeading(true) }
                setPadding(0, dp(if (heading) 20 else 8), 0, dp(4))
                setTextIsSelectable(true)
            }, LinearLayout.LayoutParams(-1, -2))
        }
        val info = packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
        paragraph(getString(R.string.kuvatasku), heading = true)
        paragraph(getString(R.string.versio_koonti, info.versionName ?: "–", (info.longVersionCode).toString()))
        paragraph(getString(R.string.kuvatasku_auttaa_loytamaan_puhelimen_kuvat_omilla_tunnisteilla_vo))
        content.addView(Button(this).apply {
            text = getString(R.string.ohjeet)
            setOnClickListener { startActivity(Intent(this@AboutActivity, HelpActivity::class.java)) }
        }, LinearLayout.LayoutParams(-1, -2))
        paragraph(getString(R.string.tekija), heading = true)
        paragraph(getString(R.string.mikko_nurmesniemi))
        paragraph(getString(R.string.kehitetty_openai_codexin_avustuksella))
        paragraph(getString(R.string.palaute_ja_kehitysideat), heading = true)
        paragraph(getString(R.string.onko_mielessasi_parannus_tai_huomasitko_ongelman_laheta_palautett))
        content.addView(Button(this).apply {
            text = getString(R.string.laheta_palautetta)
            setOnClickListener {
                val subject = getString(R.string.kuvatasku_palaute_versio_koonti, info.versionName ?: "–", (info.longVersionCode).toString())
                val intent = Intent(Intent.ACTION_SENDTO,
                    Uri.parse("mailto:PalauteTasku@gmail.com?subject=" + Uri.encode(subject)))
                // Käyttäjä kirjoittaa ja lähettää viestin itse sähköpostisovelluksessa.
                // Osoite jää kopioitavaksi myös ilman asennettua sähköpostisovellusta.
                try { startActivity(intent) }
                catch (_: ActivityNotFoundException) {
                    Toast.makeText(this@AboutActivity, getString(R.string.sahkopostisovellusta_ei_loytynyt_voit_kopioida_osoitteen_kuvatask), Toast.LENGTH_LONG).show()
                }
            }
        }, LinearLayout.LayoutParams(-1, -2))
        paragraph("PalauteTasku@gmail.com")
        paragraph(getString(R.string.tuetut_puhelimet), heading = true)
        paragraph(getString(R.string.android_13_tai_uudempi))
        root.addView(ScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        root.requestApplyInsets()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
