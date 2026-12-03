package fi.kuvatasku

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowInsets
import android.widget.*
import android.window.OnBackInvokedDispatcher

/** Näyttää saman sovellustasoisen työn myös kierrossa tai näkymään palattaessa. */
class RefreshActivity : ThemedActivity() {
    private val refresh get() = (application as KuvaTaskuApp).indexRefresh
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var action: Button
    private val update = object : Runnable {
        override fun run() { render(); handler.postDelayed(this, 500) }
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { finish() }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(AppColors(this@RefreshActivity).background)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(dp(20) + bars.left, dp(12) + bars.top, dp(20) + bars.right, dp(12) + bars.bottom)
                insets
            }
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_back); setColorFilter(AppColors(context).text); contentDescription = getString(R.string.takaisin_galleriaan)
            setBackgroundResource(android.R.drawable.list_selector_background)
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(TextView(this).apply { text = getString(R.string.virkista_hakutietokanta); textSize = 22f; setTextColor(AppColors(this@RefreshActivity).text) })
        root.addView(header)
        root.addView(TextView(this).apply {
            text = getString(R.string.luetaan_sallittujen_jpeg_png_ja_webp_kuvien_tunnisteet_otsikot_se)
            setPadding(0, dp(16), 0, dp(16)); setTextColor(AppColors(this@RefreshActivity).secondary)
        })
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        root.addView(progress, LinearLayout.LayoutParams(-1, -2))
        status = TextView(this).apply { setPadding(0, dp(16), 0, dp(16)); setTextColor(AppColors(this@RefreshActivity).text); accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE }
        root.addView(status)
        action = Button(this).apply { setOnClickListener { if (refresh.state.running) refresh.cancel() else refresh.start(); render() } }
        root.addView(action)
        root.addView(TextView(this).apply {
            text = getString(R.string.voit_palata_galleriaan_tyon_aikana_sovelluksen_sulkeutuessa_keske)
            setTextColor(AppColors(this@RefreshActivity).secondary)
        })
        setContentView(ScrollView(this).apply { addView(root) })
        root.requestApplyInsets()
        if (state == null) refresh.start()
        render()
    }

    override fun onResume() { super.onResume(); handler.post(update) }
    override fun onPause() { handler.removeCallbacks(update); super.onPause() }

    private fun render() {
        val state = refresh.state
        progress.isIndeterminate = state.running && state.total == 0
        progress.max = maxOf(state.total, 1); progress.progress = state.checked
        val label = if (state.running) getString(R.string.kuvaa_3, state.message, (state.checked).toString(), (state.total).toString()) else state.message
        if (status.text.toString() != label) status.text = label
        action.text = if (state.running) getString(R.string.peruuta_virkistys) else getString(R.string.virkista_uudelleen)
    }
}
