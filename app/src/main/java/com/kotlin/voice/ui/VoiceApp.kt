package com.kotlin.voice.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.kotlin.voice.AdsConsent
import com.kotlin.voice.DictationViewModel
import com.kotlin.voice.R
import com.kotlin.voice.VoiceEffect
import kotlinx.coroutines.launch

/** The whole app: the note list, or the editor when a note is open, plus the settings sheet. */
@Composable
fun VoiceApp(viewModel: DictationViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = remember(context) { context.findActivity() }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val noteDeleted = stringResource(R.string.note_deleted)
    val undo = stringResource(R.string.undo)

    LaunchedEffect(viewModel, lifecycleOwner) {
        // Only act on effects while at least STARTED, so we never startActivity in the background.
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.effects.collect { effect ->
                when (effect) {
                    is VoiceEffect.OpenUrl -> openUrl(context, effect.url)
                    is VoiceEffect.ShowMessage -> Toast.makeText(context, effect.message, Toast.LENGTH_LONG).show()
                    is VoiceEffect.NoteDeleted -> scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        val result = snackbarHostState.showSnackbar(noteDeleted, undo, duration = SnackbarDuration.Long)
                        if (result == SnackbarResult.ActionPerformed) viewModel.restoreNote(effect.note)
                    }
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) viewModel.onStop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var showRationale by remember { mutableStateOf(false) }
    var showBlocked by remember { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        when {
            granted -> viewModel.startListening()
            // Denied with "don't ask again": the system dialog won't come back, so offer Settings.
            activity != null && !activity.shouldShowMicRationale() -> showBlocked = true
            else -> viewModel.onPermissionDenied()
        }
    }

    val onMicClick: () -> Unit = {
        when {
            state.isListening -> viewModel.stopListening()
            hasAudioPermission(context) -> viewModel.startListening()
            // Denied once already: explain why the mic is needed before asking again.
            activity?.shouldShowMicRationale() == true -> showRationale = true
            else -> micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    if (showRationale) {
        MicPermissionDialog(
            body = R.string.permission_needed,
            confirm = R.string.continue_action,
            onConfirm = {
                showRationale = false
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
            onDismiss = { showRationale = false },
        )
    }
    if (showBlocked) {
        MicPermissionDialog(
            body = R.string.permission_blocked,
            confirm = R.string.open_settings,
            onConfirm = {
                showBlocked = false
                openAppSettings(context)
            },
            onDismiss = { showBlocked = false },
        )
    }

    if (showSettings) {
        val adPrivacyRequired by AdsConsent.privacyOptionsRequired.collectAsStateWithLifecycle()
        SettingsSheet(
            settings = state.settings,
            onEngineSelected = viewModel::onEngineSelected,
            onThemeModeSelected = viewModel::onThemeModeSelected,
            onDynamicColorChanged = viewModel::onDynamicColorChanged,
            onSpokenPunctuationChanged = viewModel::onSpokenPunctuationChanged,
            onKeepScreenOnChanged = viewModel::onKeepScreenOnChanged,
            onExportNotes = { exportNotes(context, state.notes) },
            showAdPrivacyOptions = adPrivacyRequired && activity != null,
            onAdPrivacyOptions = { activity?.let(AdsConsent::showPrivacyOptions) },
            onDismiss = { showSettings = false },
        )
    }

    val editor = state.editor
    BackHandler(enabled = editor != null) { viewModel.closeEditor() }

    if (editor == null) {
        NotesListScreen(
            state = state,
            snackbarHostState = snackbarHostState,
            onStartDictating = { viewModel.openNewNote(startDictation = true) },
            onNewTypedNote = { viewModel.openNewNote(startDictation = false) },
            onOpenNote = viewModel::openNote,
            onSearchQueryChange = viewModel::onSearchQueryChange,
            onOpenSettings = { showSettings = true },
        )
    } else {
        // A new note opened from the big button or the launcher shortcut starts listening at once.
        LaunchedEffect(editor.noteId, editor.autoStart) {
            if (editor.autoStart) {
                viewModel.consumeAutoStart()
                onMicClick()
            }
        }
        EditorScreen(
            state = state,
            editor = editor,
            rms = viewModel.rms,
            onBack = viewModel::closeEditor,
            onValueChange = viewModel::onEditorValueChange,
            onMicClick = onMicClick,
            onLanguageSelected = viewModel::onLanguageSelected,
            onSearchWeb = viewModel::searchWeb,
            onDelete = viewModel::deleteOpenNote,
        )
    }
}

@Composable
private fun MicPermissionDialog(
    @StringRes body: Int,
    @StringRes confirm: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.permission_title)) },
        text = { Text(stringResource(body)) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.not_now)) }
        },
    )
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun Activity.shouldShowMicRationale(): Boolean =
    ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)

private fun hasAudioPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
