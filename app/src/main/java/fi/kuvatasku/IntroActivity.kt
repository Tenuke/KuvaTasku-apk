package fi.kuvatasku

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** Lyhyt, satunnaisesti vaihtuva intro; kuvat ovat sovelluksen mukana eivätkä käyttäjän kirjastosta. */
class IntroActivity : Activity() {
    private val photos = intArrayOf(
        R.drawable.intro_mist_lake,
        R.drawable.intro_forest_rapids,
        R.drawable.intro_lapland_lake,
        R.drawable.intro_autumn_lake,
        R.drawable.intro_winter_lake,
        R.drawable.intro_sunset_boat,
        R.drawable.intro_birds,
        R.drawable.intro_rainbow
    )
    private val handler = Handler(Looper.getMainLooper())
    private var selectedPhoto = 0
    private var openedGallery = false
    private val continueToGallery = Runnable { openGallery() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        selectedPhoto = state?.getInt(STATE_PHOTO, -1)?.takeIf { it in photos.indices } ?: choosePhoto()
        val intro = buildIntro()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(intro)
        hideSystemBars()
        intro.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                intro.viewTreeObserver.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
                handler.postDelayed(continueToGallery, INTRO_DURATION_MS)
                return true
            }
        })
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun buildIntro(): View {
        val imageId = photos[selectedPhoto]
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(4, 17, 39))
            contentDescription = getString(R.string.intro_content_description)
            isClickable = true
            setOnClickListener { openGallery() }
        }

        // Fill portrait screens with the photo instead of a narrow landscape strip.
        root.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(imageId)
            contentDescription = getString(R.string.intro_photo_description)
        }, FrameLayout.LayoutParams(-1, -1))
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(20), dp(8))
            background = GradientDrawable().apply {
                // Keep the text crisp while letting the landscape show through the badge.
                setColor(0x66081D38.toInt())
                cornerRadius = dp(24).toFloat()
            }
            elevation = dp(8).toFloat()
        }
        brand.addView(ImageView(this).apply {
            setImageResource(R.drawable.intro_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = getString(R.string.kuvatasku)
        }, LinearLayout.LayoutParams(dp(54), dp(54)))
        brand.addView(TextView(this).apply {
            text = getString(R.string.kuvatasku)
            setTextColor(Color.WHITE)
            textSize = 25f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(-2, -2))
        root.addView(brand, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(64)
        })
        root.addView(TextView(this).apply {
            text = getString(R.string.intro_skip)
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            contentDescription = getString(R.string.intro_skip_description)
            isClickable = true
            isFocusable = true
            setPadding(dp(20), dp(12), dp(20), dp(12))
            background = GradientDrawable().apply {
                setColor(0xB3081D38.toInt())
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), 0x99FFFFFF.toInt())
            }
            setOnClickListener { openGallery() }
        }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(28)
        })

        return root
    }

    private fun choosePhoto(): Int {
        val preferences = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
        // Store the stable resource name so removing photos does not shift saved indexes.
        val last = preferences.getString(LAST_PHOTO_NAME, null)
        val candidates = photos.indices.filter { resources.getResourceEntryName(photos[it]) != last }
        val index = candidates.random()
        preferences.edit().putString(LAST_PHOTO_NAME, resources.getResourceEntryName(photos[index])).apply()
        return index
    }

    private fun openGallery() {
        if (openedGallery || isFinishing) return
        openedGallery = true
        handler.removeCallbacks(continueToGallery)
        startActivity(Intent(this, GalleryActivity::class.java))
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_PHOTO, selectedPhoto)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        handler.removeCallbacks(continueToGallery)
        super.onDestroy()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val INTRO_DURATION_MS = 2_500L
        private const val PREFERENCES = "intro_preferences"
        private const val LAST_PHOTO_NAME = "last_photo_name"
        private const val STATE_PHOTO = "selected_photo"
    }
}
