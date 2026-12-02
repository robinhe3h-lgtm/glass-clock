package com.example.ioslock

import android.app.Activity
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.nativead.NativeAd
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

private const val REQ_BACKGROUND = 41

class MainActivity : Activity() {

    private val prefs by lazy { getSharedPreferences(Presets.PREFS, MODE_PRIVATE) }

    // ads
    private var banner: AdView? = null
    private var nativeAd: NativeAd? = null
    private var firstStart = true
    private var leftAt = 0L
    private var leftOnPurpose = false   // true while we send the user to gallery / settings

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Brand-new launch (not a recreate): show the app open ad.
        if (savedInstanceState == null) Ads.showAppOpenOnLaunch(this)

        val pad = dp(24)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }

        root.addView(TextView(this).apply {
            text = "Glass Clock Wallpaper"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
        })

        // 1. Look
        root.addView(label("1. Pick a look"))
        Presets.all.forEachIndexed { index, preset ->
            root.addView(button(preset.name) {
                // If choosing the preset rebuilds the screen, skip the ad this time.
                val rebuilt = choosePreset(index, preset.name)
                if (!rebuilt) Ads.onPresetTapped(this)
            })
        }

        // Native ad. Stays invisible (zero height) until an ad has loaded.
        val nativeSlot = FrameLayout(this)
        root.addView(nativeSlot, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12); bottomMargin = dp(12) })
        Ads.loadNative(this, nativeSlot) { nativeAd = it }

        root.addView(button("Use my own photo") {
            Ads.offerRewardedInterstitial(this) { pickImage(REQ_BACKGROUND) }
        })
        root.addView(button("Remove my photo") { removePhoto() })
        root.addView(note("Your photo gets a soft dark tint so the clock stays easy to read."))
        root.addView(checkbox("Show mountains", Presets.KEY_MOUNTAINS, true))
        root.addView(checkbox("Animate the clock when the screen turns on", Presets.KEY_ANIM, true))

        // 2. Set
        root.addView(label("2. Set it"))
        root.addView(note(
            "On the next screen, tap Set wallpaper and choose \"Home screen and lock screen\". " +
                "The clock shows on the lock screen only. Your home screen shows the same " +
                "background without the clock."
        ))
        root.addView(button("Set as wallpaper") {
            Ads.showInterstitial(this) { openWallpaperPicker() }
        })

        // 3. System clock
        root.addView(label("3. Hide your phone's own clock"))
        root.addView(note(
            "Your phone draws its own clock on top. In Settings, look for Lock screen, " +
                "then Clock style, and turn it off or choose none."
        ))
        root.addView(button("Open phone settings") {
            leftOnPurpose = true
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (e: Exception) {
                toast("Open Settings yourself")
            }
        })

        // Screen = scrolling content on top, banner ad fixed at the bottom.
        val screen = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        screen.addView(
            ScrollView(this).apply { addView(root) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        banner = Ads.createBanner(this).also {
            screen.addView(it, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.CENTER_HORIZONTAL })
        }
        setContentView(screen)
    }

    // ---------- ads lifecycle ----------

    override fun onStart() {
        super.onStart()
        // Coming back from the home screen (not from our own gallery / settings screens).
        val away = SystemClock.elapsedRealtime() - leftAt
        if (!firstStart && !leftOnPurpose && leftAt != 0L && away > 15_000L) {
            Ads.showAppOpenIfReady(this)
        }
        leftOnPurpose = false
        firstStart = false
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) leftAt = SystemClock.elapsedRealtime()
    }

    override fun onPause() {
        banner?.pause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        banner?.resume()
    }

    override fun onDestroy() {
        banner?.destroy()
        nativeAd?.destroy()
        super.onDestroy()
    }

    // ---------- small UI helpers ----------

    private fun label(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 17f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(22), 0, dp(6))
    }

    private fun note(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        setPadding(0, dp(4), 0, dp(8))
    }

    private fun button(text: String, onClick: () -> Unit): Button = Button(this).apply {
        this.text = text
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun checkbox(text: String, key: String, default: Boolean): CheckBox = CheckBox(this).apply {
        this.text = text
        isChecked = prefs.getBoolean(key, default)
        setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(key, on).apply() }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // ---------- look ----------

    /** Returns true if the screen was rebuilt (recreate) because a photo was in use. */
    private fun choosePreset(index: Int, name: String): Boolean {
        val wasPhoto = prefs.getInt(Presets.KEY_BG_MODE, 0) == 1
        val edit = prefs.edit().putInt(Presets.KEY, index).putInt(Presets.KEY_BG_MODE, 0)
        if (wasPhoto) edit.putBoolean(Presets.KEY_MOUNTAINS, true)
        edit.apply()
        toast("$name selected")
        if (wasPhoto) recreate()
        return wasPhoto
    }

    private fun saveBackground(bmp: Bitmap) {
        try {
            FileOutputStream(File(filesDir, Presets.PHOTO_FILE)).use {
                bmp.compress(Bitmap.CompressFormat.JPEG, 92, it)
            }
            prefs.edit()
                .putInt(Presets.KEY_BG_MODE, 1)
                .putInt(Presets.KEY_BG_VERSION, prefs.getInt(Presets.KEY_BG_VERSION, 0) + 1)
                .putBoolean(Presets.KEY_MOUNTAINS, false)
                .apply()
            toast("Photo set. Mountains are hidden; turn them on if you like.")
            Ads.showInterstitial(this) { recreate() }
        } catch (e: Exception) {
            toast("Couldn't save the photo")
        }
    }

    private fun removePhoto() {
        File(filesDir, Presets.PHOTO_FILE).delete()
        prefs.edit()
            .putInt(Presets.KEY_BG_MODE, 0)
            .putInt(Presets.KEY_BG_VERSION, prefs.getInt(Presets.KEY_BG_VERSION, 0) + 1)
            .putBoolean(Presets.KEY_MOUNTAINS, true)
            .apply()
        toast("Photo removed")
        recreate()
    }

    // ---------- picking and preparing the photo ----------

    private fun pickImage(code: Int) {
        leftOnPurpose = true
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            startActivityForResult(Intent.createChooser(intent, "Choose a picture"), code)
        } catch (e: Exception) {
            toast("No gallery app found")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        if (requestCode != REQ_BACKGROUND) return

        val size = screenSize()
        toast("Loading picture...")
        Thread {
            val bmp = loadCropped(uri, size.first, size.second)
            runOnUiThread {
                if (bmp == null) {
                    toast("Couldn't open that picture")
                } else {
                    saveBackground(bmp)
                }
            }
        }.start()
    }

    @Suppress("DEPRECATION")
    private fun screenSize(): Pair<Int, Int> {
        val dm = DisplayMetrics()
        windowManager.defaultDisplay.getRealMetrics(dm)
        return Pair(minOf(dm.widthPixels, dm.heightPixels), maxOf(dm.widthPixels, dm.heightPixels))
    }

    /** Loads a picture, turns it upright, and crops it to fill a screen-sized bitmap. */
    private fun loadCropped(uri: Uri, tw: Int, th: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= minOf(tw, th) &&
                maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxOf(tw, th)
            ) {
                sample *= 2
            }

            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null
            val rotation = contentResolver.openInputStream(uri)?.use { exifRotation(it) } ?: 0

            val swap = rotation == 90 || rotation == 270
            val rw = (if (swap) raw.height else raw.width).toFloat()
            val rh = (if (swap) raw.width else raw.height).toFloat()
            val scale = maxOf(tw / rw, th / rh)

            val m = Matrix()
            m.postTranslate(-raw.width / 2f, -raw.height / 2f)
            m.postRotate(rotation.toFloat())
            m.postScale(scale, scale)
            m.postTranslate(tw / 2f, th / 2f)

            val out = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
            Canvas(out).drawBitmap(raw, m, Paint(Paint.FILTER_BITMAP_FLAG))
            raw.recycle()
            out
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    private fun exifRotation(stream: InputStream): Int = try {
        when (ExifInterface(stream).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
        )) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (e: Exception) {
        0
    }

    // ---------- setting the wallpaper ----------

    private fun openWallpaperPicker() {
        leftOnPurpose = true
        try {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(this@MainActivity, ClockWallpaperService::class.java)
                )
            }
            startActivity(intent)
        } catch (e: Exception) {
            try {
                startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            } catch (e2: Exception) {
                toast("Open Settings, then Wallpaper, and choose Glass Clock Wallpaper")
            }
        }
    }
}
