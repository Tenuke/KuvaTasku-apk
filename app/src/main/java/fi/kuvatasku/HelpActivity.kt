package fi.kuvatasku

import android.app.Activity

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

/** Sovelluksen mukana kulkeva paikallinen käyttöohje. */
class HelpActivity : ThemedActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { finish() }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(AppColors(this@HelpActivity).background)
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
            text = getString(R.string.ohjeet); textSize = 20f; setTextColor(AppColors(this@HelpActivity).text)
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
                setTextColor(AppColors(this@HelpActivity).text)
                if (heading) { setTypeface(typeface, Typeface.BOLD); setAccessibilityHeading(true) }
                setPadding(0, dp(if (heading) 20 else 8), 0, dp(4))
                setTextIsSelectable(true)
            }, LinearLayout.LayoutParams(-1, -2))
        }
        paragraph(getString(R.string.kuvien_selaaminen), heading = true)
        paragraph(getString(R.string.kuvat_nakyma_nayttaa_puhelimen_kuvat_joihin_olet_antanut_sovelluk))
        paragraph(getString(R.string.avaa_kuva_napauttamalla_vaihda_kuvaa_vaakapyyhkaisylla_ja_suurenn))
        paragraph(getString(R.string.kokoelmat), heading = true)
        paragraph(getString(R.string.avaa_gallerian_valikosta_kokoelmat_ja_valitse_uusi_kokoelma_anna_))
        paragraph(getString(R.string.kokoelma_loytyy_omilla_hakutiedoillaan_myos_gallerian_hausta_koko))
        paragraph(getString(R.string.esimerkiksi_peramoottori_yamaha_kokoelmaan_voit_koota_kuvan_tyypp))
        paragraph(getString(R.string.collection_cover_help))
        paragraph(getString(R.string.videot), heading = true)
        paragraph(getString(R.string.salli_myos_videoiden_lukuoikeus_videot_nakyvat_kuvat_albumit_ja_t))
        paragraph(getString(R.string.tietojen_muokkaus_ja_haku), heading = true)
        paragraph(getString(R.string.avaa_kuvan_alareunasta_tiedot_lisaa_tunnisteet_pilkuilla_tai_rivi))
        paragraph(getString(R.string.suurennuslasin_haku_etsii_tunnisteista_otsikosta_selitteesta_ja_s))
        paragraph(getString(R.string.tunnisteiden_hallinta), heading = true)
        paragraph(getString(R.string.tiedot_nakyman_valitse_tunnisteita_painike_avaa_aiemmin_kaytetyt_))
        paragraph(getString(R.string.avaa_gallerian_valikosta_hallitse_tunnisteita_voit_nimeta_puhelim))
        paragraph(getString(R.string.usean_kuvan_valitseminen), heading = true)
        paragraph(getString(R.string.paina_yhta_kuvaa_pitkaan_ja_napauta_muut_kuvat_mukaan_lisaa_tunni))
        paragraph(getString(R.string.kuvien_jakaminen), heading = true)
        paragraph(getString(R.string.avatun_kuvan_oikean_alanurkan_jaa_painike_avaa_androidin_jakovali))
        paragraph(getString(R.string.kuvan_poistaminen), heading = true)
        paragraph(getString(R.string.avatun_kuvan_vasemmassa_alanurkassa_on_roskakorikuvake_usealle_ku))
        paragraph(getString(R.string.kuvataskun_merkinnat_sailytetaan_palauttamista_varten_roskakorin_))
        paragraph(getString(R.string.hakutietokannan_virkistys), heading = true)
        paragraph(getString(R.string.avaa_gallerian_kolmen_pisteen_valikosta_asetukset_virkista_hakuti))
        paragraph(getString(R.string.virkistys_yhdistaa_tunnisteet_ja_taydentaa_tyhjat_otsikko_selite_))
        paragraph(getString(R.string.kuvat_ja_tunnisteet), heading = true)
        paragraph(getString(R.string.kuvat_sailyvat_alkuperaisissa_sijainneissaan_tiedot_muokkaus_tall))
        paragraph(getString(R.string.tiedot_tallennetaan_myos_sovelluksen_omaan_tietokantaan_nopeaa_ha))
        paragraph(getString(R.string.paikallinen_kaytto), heading = true)
        paragraph(getString(R.string.puhelimen_kuvien_ja_videoiden_selaaminen_merkinnat_ja_haku_toimiv))
        paragraph(getString(R.string.tietojen_sailyminen), heading = true)
        paragraph(getString(R.string.sovelluksen_poistaminen_tyhjentaa_hakutietokannan_kuviin_ja_mp4_v))
        paragraph(getString(R.string.backup_title), heading = true)
        paragraph(getString(R.string.backup_help))
        paragraph(getString(R.string.search_source), heading = true)
        paragraph(getString(R.string.search_source_help))
        paragraph(getString(R.string.cloud_manage_tags), heading = true)
        paragraph(getString(R.string.cloud_batch_help))
        paragraph(getString(R.string.collection_share), heading = true)
        paragraph(getString(R.string.collection_share_help))
        paragraph(getString(R.string.tuetut_puhelimet), heading = true)
        paragraph(getString(R.string.android_13_tai_uudempi))
        root.addView(ScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        root.requestApplyInsets()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
