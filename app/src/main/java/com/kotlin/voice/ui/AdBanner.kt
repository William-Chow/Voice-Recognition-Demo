package com.kotlin.voice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.kotlin.voice.AdsConsent
import com.kotlin.voice.R

/**
 * The app's one ad: a thin banner under the note list. Never on the dictation screen, where the
 * thumb keeps going back to the mic button, and set off by a divider and a strip of empty space
 * so a tap meant for the last note can't land on it.
 */
@Composable
fun AdBanner(modifier: Modifier = Modifier) {
    // Nothing is constructed or requested until UMP says we may request ads.
    val canRequestAds by AdsConsent.canRequestAds.collectAsStateWithLifecycle()
    if (canRequestAds) AdBannerView(modifier)
}

@Composable
private fun AdBannerView(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    // The window's own width, not the device's: Configuration.screenWidthDp over-reports in
    // split-screen and freeform, which would size the banner wider than the space it gets.
    val widthDp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val bannerUnitId = stringResource(R.string.admob_banner_ad_unit_id)

    val adView = remember(widthDp) {
        AdView(context).apply {
            // Deprecated in Ads 25 in favour of getLargeAnchoredAdaptiveBannerAdSize, but that serves
            // tall creatives (a 300x250 block in testing) that would crowd the note list. Keep the
            // thin full-width strip.
            @Suppress("DEPRECATION")
            val size = AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, widthDp.value.toInt())
            setAdSize(size)
            adUnitId = bannerUnitId
            loadAd(AdRequest.Builder().build())
        }
    }

    // Destroy is tied to the AdView's own lifetime (same key as its remember).
    DisposableEffect(adView) {
        onDispose { adView.destroy() }
    }
    // Pause/resume follows the lifecycle owner; only the observer is added/removed here.
    DisposableEffect(lifecycleOwner, adView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> adView.pause()
                Lifecycle.Event.ON_RESUME -> adView.resume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Scaffold does not inset arbitrary bottomBar content, so on edge-to-edge devices the gesture
    // bar would be drawn over the ad. Besides looking broken, AdMob requires ads not be obscured.
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .navigationBarsPadding(),
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        // Dead space: nothing tappable sits directly against the ad.
        Spacer(Modifier.height(12.dp))
        // AndroidView runs its factory only once, so a width change would leave the old, already
        // destroyed AdView on screen. Keying on adView gives each new AdView a fresh node.
        key(adView) {
            AndroidView(factory = { adView }, modifier = Modifier.fillMaxWidth())
        }
    }
}
