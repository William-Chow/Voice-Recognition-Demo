package com.kotlin.voice

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.material.color.DynamicColors
import com.google.firebase.FirebaseApp
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.kotlin.voice.ui.VoiceApp
import com.kotlin.voice.ui.theme.VoiceTheme

class MainActivity : AppCompatActivity() {

    private lateinit var inAppUpdate: InAppUpdate
    private val viewModel: DictationViewModel by viewModels()

    // Read by the splash screen to decide when the first frame may be drawn.
    private var settingsLoaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // Must run before super.onCreate: it swaps Theme.App.Starting for Theme.Voice.
        val splashScreen = installSplashScreen()
        // Hold the splash until the stored theme arrives, otherwise someone who chose Dark gets a
        // light frame first while DataStore is still reading.
        splashScreen.setKeepOnScreenCondition { !settingsLoaded }
        super.onCreate(savedInstanceState)

        // Compose opts into Material You (see VoiceTheme), and this keeps the View-side theme in
        // step so the in-app-update Snackbar matches the UI drawn above it. Note it is applied
        // before settings load, so it always follows the system rather than the in-app switch;
        // that switch governs the Compose UI, which is everything the user actually looks at.
        DynamicColors.applyToActivityIfAvailable(this)

        // getApps() is empty when the build had no google-services.json; debug builds stay silent
        // so developer crashes never land in the live dashboard.
        if (FirebaseApp.getApps(this).isNotEmpty()) {
            FirebaseCrashlytics.getInstance().isCrashlyticsCollectionEnabled = !BuildConfig.DEBUG
        }

        inAppUpdate = InAppUpdate(this)

        // Collect EEA consent first; the ads SDK is only initialised once we may request ads.
        AdsConsent.gather(this)

        // The launcher shortcut "New voice note" opens straight into dictation. Only on a fresh
        // start: after rotation the editor it opened is already in the ViewModel.
        if (savedInstanceState == null) handleShortcut(intent)

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()

            LaunchedEffect(state.settingsLoaded) {
                if (state.settingsLoaded) settingsLoaded = true
            }

            val darkTheme = when (state.settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            // Draw behind the system bars on every API level, not only where Android 15 forces it,
            // with bar icons that follow the in-app theme: the default follows the system setting,
            // which leaves dark icons on a dark app when only the app is set to Dark.
            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkTheme },
                    navigationBarStyle = SystemBarStyle.auto(LIGHT_NAV_SCRIM, DARK_NAV_SCRIM) { darkTheme },
                )
                onDispose {}
            }

            VoiceTheme(
                darkTheme = darkTheme,
                dynamicColor = state.settings.dynamicColor,
            ) {
                VoiceApp(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShortcut(intent)
    }

    private fun handleShortcut(intent: Intent?) {
        if (intent?.action == ACTION_DICTATE) viewModel.openNewNote(startDictation = true)
    }

    override fun onResume() {
        super.onResume()
        inAppUpdate.onResume()
    }

    override fun onDestroy() {
        inAppUpdate.onDestroy()
        super.onDestroy()
    }

    companion object {
        /** The launcher shortcut's action (res/xml/shortcuts.xml). */
        const val ACTION_DICTATE = "com.kotlin.voice.action.DICTATE"

        // Scrims behind 3-button navigation, so its icons stay legible over app content.
        // Gesture navigation ignores them. Values match androidx.activity's own defaults.
        val LIGHT_NAV_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        val DARK_NAV_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    }
}
