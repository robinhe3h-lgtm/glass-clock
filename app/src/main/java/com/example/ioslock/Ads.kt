package com.example.ioslock

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.appopen.AppOpenAd
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.nativead.MediaView
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdView
import com.google.android.gms.ads.rewardedinterstitial.RewardedInterstitialAd
import com.google.android.gms.ads.rewardedinterstitial.RewardedInterstitialAdLoadCallback
import java.lang.ref.WeakReference

/**
 * Every ad in the app goes through this file.
 *
 * Ad ids are in res/values/ads.xml.
 *
 * Safety rules built in:
 *  - Only one full-screen ad (interstitial / rewarded interstitial / app open)
 *    can show every MIN_GAP_MS, so users are not spammed and the account stays safe.
 *  - If an ad is not ready, the app just carries on. Ads never block the user.
 */
object Ads {

    /** Minimum time between any two full-screen ads. */
    private const val MIN_GAP_MS = 60_000L

    /** Show an interstitial on every Nth preset tap. */
    private const val PRESET_TAPS_PER_AD = 4

    /** An app open ad older than this is thrown away and reloaded. */
    private const val APP_OPEN_MAX_AGE_MS = 4L * 60 * 60 * 1000

    /** On a fresh launch, wait at most this long for the app open ad to load. */
    private const val COLD_START_WAIT_MS = 3_000L

    private val main = Handler(Looper.getMainLooper())

    private var app: Context? = null
    private var interstitial: InterstitialAd? = null
    private var rewardedInterstitial: RewardedInterstitialAd? = null
    private var appOpen: AppOpenAd? = null
    private var appOpenLoadedAt = 0L

    private var interstitialLoading = false
    private var rewardedLoading = false
    private var appOpenLoading = false

    private var lastFullScreenAt = 0L
    private var fullScreenShowing = false
    private var presetTaps = 0

    private var pendingColdStart: WeakReference<Activity>? = null
    private var pendingColdStartAt = 0L

    // ---------------------------------------------------------------- setup

    fun init(application: Context) {
        app = application.applicationContext
        Thread {
            MobileAds.initialize(application) {
                main.post { loadAll() }
            }
        }.start()
    }

    private fun loadAll() {
        loadInterstitial()
        loadRewardedInterstitial()
        loadAppOpen()
    }

    private fun id(res: Int): String = app!!.getString(res)

    private fun canShowFullScreen(): Boolean {
        if (fullScreenShowing) return false
        if (lastFullScreenAt == 0L) return true
        return SystemClock.elapsedRealtime() - lastFullScreenAt >= MIN_GAP_MS
    }

    private fun fullScreenStarted() {
        fullScreenShowing = true
    }

    private fun fullScreenFinished() {
        fullScreenShowing = false
        lastFullScreenAt = SystemClock.elapsedRealtime()
    }

    // ---------------------------------------------------------------- banner

    /** Adaptive banner that fills the width of the screen. */
    fun createBanner(activity: Activity): AdView {
        val dm = activity.resources.displayMetrics
        val widthDp = (dm.widthPixels / dm.density).toInt()
        return AdView(activity).apply {
            adUnitId = id(R.string.ad_banner)
            setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(activity, widthDp))
            loadAd(AdRequest.Builder().build())
        }
    }

    // ---------------------------------------------------------------- interstitial

    private fun loadInterstitial() {
        val ctx = app ?: return
        if (interstitial != null || interstitialLoading) return
        interstitialLoading = true
        InterstitialAd.load(
            ctx, id(R.string.ad_interstitial), AdRequest.Builder().build(),
            object : InterstitialAdLoadCallback() {
                override fun onAdLoaded(ad: InterstitialAd) {
                    interstitial = ad
                    interstitialLoading = false
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    interstitial = null
                    interstitialLoading = false
                }
            }
        )
    }

    /**
     * Shows a full-screen ad if one is ready and it is not too soon after the last one.
     * [onDone] runs afterwards in every case (ad shown, ad skipped, ad failed).
     */
    fun showInterstitial(activity: Activity, onDone: () -> Unit) {
        val ad = interstitial
        if (ad == null) {
            loadInterstitial()
            onDone()
            return
        }
        if (!canShowFullScreen()) {
            onDone()
            return
        }
        interstitial = null
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdShowedFullScreenContent() {
                fullScreenStarted()
            }

            override fun onAdDismissedFullScreenContent() {
                fullScreenFinished()
                loadInterstitial()
                onDone()
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                fullScreenShowing = false
                loadInterstitial()
                onDone()
            }
        }
        ad.show(activity)
    }

    /** Call every time the user taps a clock preset. Shows an ad every few taps. */
    fun onPresetTapped(activity: Activity) {
        presetTaps++
        if (presetTaps % PRESET_TAPS_PER_AD == 0) {
            showInterstitial(activity) {}
        }
    }

    // ---------------------------------------------------------------- rewarded interstitial

    private fun loadRewardedInterstitial() {
        val ctx = app ?: return
        if (rewardedInterstitial != null || rewardedLoading) return
        rewardedLoading = true
        RewardedInterstitialAd.load(
            ctx, id(R.string.ad_rewarded_interstitial), AdRequest.Builder().build(),
            object : RewardedInterstitialAdLoadCallback() {
                override fun onAdLoaded(ad: RewardedInterstitialAd) {
                    rewardedInterstitial = ad
                    rewardedLoading = false
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    rewardedInterstitial = null
                    rewardedLoading = false
                }
            }
        )
    }

    /**
     * Asks the user if they want to watch a short ad. They can say no and carry on.
     * [onDone] runs afterwards in every case.
     */
    fun offerRewardedInterstitial(activity: Activity, onDone: () -> Unit) {
        val ad = rewardedInterstitial
        if (ad == null) {
            loadRewardedInterstitial()
            onDone()
            return
        }
        if (!canShowFullScreen()) {
            onDone()
            return
        }
        AlertDialog.Builder(activity)
            .setTitle("Support this free app")
            .setMessage("Watch a short ad to support the developer, then pick your photo. " +
                "You can skip this and continue.")
            .setCancelable(false)
            .setPositiveButton("Watch ad") { _, _ -> showRewardedInterstitial(activity, ad, onDone) }
            .setNegativeButton("No thanks") { _, _ -> onDone() }
            .show()
    }

    private fun showRewardedInterstitial(
        activity: Activity, ad: RewardedInterstitialAd, onDone: () -> Unit
    ) {
        rewardedInterstitial = null
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdShowedFullScreenContent() {
                fullScreenStarted()
            }

            override fun onAdDismissedFullScreenContent() {
                fullScreenFinished()
                loadRewardedInterstitial()
                onDone()
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                fullScreenShowing = false
                loadRewardedInterstitial()
                onDone()
            }
        }
        // There is nothing to give as a reward; the ad itself is the support.
        ad.show(activity) { }
    }

    // ---------------------------------------------------------------- app open

    private fun loadAppOpen() {
        val ctx = app ?: return
        if (appOpen != null || appOpenLoading) return
        appOpenLoading = true
        AppOpenAd.load(
            ctx, id(R.string.ad_app_open), AdRequest.Builder().build(),
            object : AppOpenAd.AppOpenAdLoadCallback() {
                override fun onAdLoaded(ad: AppOpenAd) {
                    appOpen = ad
                    appOpenLoadedAt = SystemClock.elapsedRealtime()
                    appOpenLoading = false

                    // A fresh launch may be waiting for this ad.
                    val waiting = pendingColdStart?.get()
                    pendingColdStart = null
                    if (waiting != null &&
                        SystemClock.elapsedRealtime() - pendingColdStartAt <= COLD_START_WAIT_MS
                    ) {
                        showAppOpenIfReady(waiting)
                    }
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    appOpen = null
                    appOpenLoading = false
                }
            }
        )
    }

    private fun appOpenIsFresh(): Boolean =
        appOpen != null &&
            SystemClock.elapsedRealtime() - appOpenLoadedAt < APP_OPEN_MAX_AGE_MS

    /** Call when the app has just been launched. Shows the ad now, or as soon as it loads. */
    fun showAppOpenOnLaunch(activity: Activity) {
        if (appOpenIsFresh()) {
            showAppOpenIfReady(activity)
        } else {
            appOpen = null
            pendingColdStart = WeakReference(activity)
            pendingColdStartAt = SystemClock.elapsedRealtime()
            loadAppOpen()
        }
    }

    /** Call when the user comes back to the app from the home screen. */
    fun showAppOpenIfReady(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (!appOpenIsFresh()) {
            appOpen = null
            loadAppOpen()
            return
        }
        if (!canShowFullScreen()) return
        val ad = appOpen ?: return
        appOpen = null
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdShowedFullScreenContent() {
                fullScreenStarted()
            }

            override fun onAdDismissedFullScreenContent() {
                fullScreenFinished()
                loadAppOpen()
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                fullScreenShowing = false
                loadAppOpen()
            }
        }
        ad.show(activity)
    }

    // ---------------------------------------------------------------- native

    /**
     * Loads a native ad and puts it inside [slot]. The slot stays empty (zero height)
     * if no ad is available. Returns a handle so the caller can destroy the ad.
     */
    fun loadNative(activity: Activity, slot: FrameLayout, onLoaded: (NativeAd) -> Unit) {
        AdLoader.Builder(activity, id(R.string.ad_native))
            .forNativeAd { nativeAd ->
                if (activity.isDestroyed || activity.isFinishing) {
                    nativeAd.destroy()
                    return@forNativeAd
                }
                onLoaded(nativeAd)
                slot.removeAllViews()
                slot.addView(buildNativeView(activity, nativeAd))
            }
            .withAdListener(object : AdListener() {
                override fun onAdFailedToLoad(error: LoadAdError) {
                    slot.removeAllViews()
                }
            })
            .build()
            .loadAd(AdRequest.Builder().build())
    }

    private fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    private fun buildNativeView(activity: Activity, ad: NativeAd): NativeAdView {
        val view = NativeAdView(activity)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 12))
            setBackgroundColor(Color.parseColor("#F1F1F1"))
        }

        val top = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badge = TextView(activity).apply {
            text = "Ad"
            textSize = 11f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#F5A623"))
            setPadding(dp(activity, 5), dp(activity, 1), dp(activity, 5), dp(activity, 1))
        }
        val headline = TextView(activity).apply {
            text = ad.headline
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(activity, 8), 0, 0, 0)
        }
        top.addView(badge)
        top.addView(headline, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(top)

        val media = MediaView(activity)
        col.addView(
            media,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 170)).apply {
                topMargin = dp(activity, 8)
            }
        )

        val body = TextView(activity).apply {
            textSize = 13f
            setPadding(0, dp(activity, 8), 0, 0)
            if (ad.body != null) text = ad.body else visibility = View.GONE
        }
        col.addView(body)

        val cta = Button(activity).apply {
            isAllCaps = false
            if (ad.callToAction != null) text = ad.callToAction else visibility = View.GONE
        }
        col.addView(cta)

        view.addView(col)
        view.headlineView = headline
        view.bodyView = body
        view.callToActionView = cta
        view.mediaView = media
        view.setNativeAd(ad)
        return view
    }
}
