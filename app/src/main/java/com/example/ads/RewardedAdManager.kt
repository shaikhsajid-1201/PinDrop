package com.example.ads

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.model.RewardedAdState
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages preloading and displaying Google AdMob Rewarded Video Ads.
 * Uses Google's official Android test Rewarded Ad Unit ID during development.
 * Replace REWARDED_AD_UNIT_ID with your live AdMob unit ID before Play Store release.
 */
class RewardedAdManager(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var rewardedAd: RewardedAd? = null
    private var initialized = false

    private val _adState = MutableStateFlow<RewardedAdState>(RewardedAdState.Idle)
    val adState: StateFlow<RewardedAdState> = _adState.asStateFlow()

    companion object {
        const val REWARDED_AD_UNIT_ID = "ca-app-pub-3940256099942544/5224354917"
    }

    fun initializeAndPreload() {
        if (!initialized) {
            initialized = true
            try {
                MobileAds.initialize(appContext) {
                    mainHandler.post { loadAd() }
                }
            } catch (_: Exception) {
                _adState.value = RewardedAdState.Failed("Ad service unavailable")
            }
        } else if (rewardedAd == null && _adState.value !is RewardedAdState.Loading) {
            mainHandler.post { loadAd() }
        }
    }

    fun loadAd() {
        if (_adState.value is RewardedAdState.Loading || _adState.value is RewardedAdState.Showing) return
        if (rewardedAd != null) {
            _adState.value = RewardedAdState.Ready
            return
        }

        _adState.value = RewardedAdState.Loading
        try {
            val adRequest = AdRequest.Builder().build()

            RewardedAd.load(
                appContext,
                REWARDED_AD_UNIT_ID,
                adRequest,
                object : RewardedAdLoadCallback() {
                    override fun onAdLoaded(ad: RewardedAd) {
                        rewardedAd = ad
                        _adState.value = RewardedAdState.Ready
                    }

                    override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                        rewardedAd = null
                        val message = when (loadAdError.code) {
                            AdRequest.ERROR_CODE_NETWORK_ERROR -> "No network for ad"
                            AdRequest.ERROR_CODE_NO_FILL -> "No video ad available"
                            else -> "Ad failed to load"
                        }
                        _adState.value = RewardedAdState.Failed(message)
                    }
                },
            )
        } catch (_: Exception) {
            rewardedAd = null
            _adState.value = RewardedAdState.Failed("Ad failed to load")
        }
    }

    fun showRewardedAd(
        activity: Activity,
        onRewardEarned: () -> Unit,
        onDismissedWithoutReward: () -> Unit,
        onUnavailable: (String) -> Unit,
    ) {
        val currentAd = rewardedAd
        if (currentAd == null) {
            val reason = (_adState.value as? RewardedAdState.Failed)?.reason
                ?: "Video ad is still loading. Please try again in a moment."
            loadAd()
            onUnavailable(reason)
            return
        }

        var rewardGranted = false
        _adState.value = RewardedAdState.Showing

        currentAd.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdShowedFullScreenContent() {
                _adState.value = RewardedAdState.Showing
            }

            override fun onAdDismissedFullScreenContent() {
                rewardedAd = null
                _adState.value = RewardedAdState.Idle
                loadAd()
                if (rewardGranted) {
                    onRewardEarned()
                } else {
                    onDismissedWithoutReward()
                }
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                rewardedAd = null
                _adState.value = RewardedAdState.Failed("Could not display video ad")
                loadAd()
                onUnavailable("Could not display video ad. Please retry.")
            }
        }

        currentAd.show(activity) {
            rewardGranted = true
        }
    }
}
