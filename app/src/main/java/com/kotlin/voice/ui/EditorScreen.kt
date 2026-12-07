package com.kotlin.voice.ui

import android.content.ClipData
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kotlin.voice.EditorState
import com.kotlin.voice.R
import com.kotlin.voice.SpeechLanguage
import com.kotlin.voice.SpeechLanguages
import com.kotlin.voice.VoiceUiState
import com.kotlin.voice.dictation.SpokenPunctuation
import com.kotlin.voice.dictation.TextAssembly
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    state: VoiceUiState,
    editor: EditorState,
    rms: StateFlow<Float>,
    onBack: () -> Unit,
    onValueChange: (TextFieldValue) -> Unit,
    onMicClick: () -> Unit,
    onLanguageSelected: (String?) -> Unit,
    onSearchWeb: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val text = editor.value.text

    // A long dictation shouldn't be cut off because the screen went to sleep.
    val view = LocalView.current
    val keepAwake = state.isListening && state.settings.keepScreenOn
    DisposableEffect(view, keepAwake) {
        view.keepScreenOn = keepAwake
        onDispose { view.keepScreenOn = false }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                title = {
                    val words = TextAssembly.wordCount(text)
                    Text(
                        text = pluralStringResource(R.plurals.word_count, words, words),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                actions = {
                    IconButton(onClick = {
                        if (text.isNotBlank()) {
                            val clip = ClipData.newPlainText(context.getString(R.string.app_name), text)
                            scope.launch { clipboard.setClipEntry(ClipEntry(clip)) }
                            Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.copy))
                    }
                    IconButton(onClick = { shareText(context, text) }) {
                        Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.share))
                    }
                    OverflowMenu(onSearchWeb = onSearchWeb, onDelete = onDelete)
                },
            )
        },
        bottomBar = {
            DictationBar(
                state = state,
                rms = rms,
                onMicClick = onMicClick,
                onLanguageSelected = onLanguageSelected,
            )
        },
    ) { padding ->
        TextField(
            value = editor.value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            textStyle = MaterialTheme.typography.bodyLarge.copy(lineHeight = MaterialTheme.typography.bodyLarge.lineHeight * 1.15f),
            placeholder = { Text(stringResource(R.string.editor_placeholder)) },
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
        )
    }
}

@Composable
private fun OverflowMenu(onSearchWeb: () -> Unit, onDelete: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more_options))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.search_web)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                onClick = {
                    expanded = false
                    onSearchWeb()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.delete_note)) },
                leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                onClick = {
                    expanded = false
                    onDelete()
                },
            )
        }
    }
}

/** The bottom of the editor: what is being heard, the language, and the big mic button. */
@Composable
private fun DictationBar(
    state: VoiceUiState,
    rms: StateFlow<Float>,
    onMicClick: () -> Unit,
    onLanguageSelected: (String?) -> Unit,
) {
    val activeTag = state.settings.languageTag ?: SpeechLanguages.appLanguageTag()
    Surface(tonalElevation = 3.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnimatedVisibility(visible = state.isListening && state.partialText.isNotBlank()) {
                Text(
                    text = state.partialText,
                    style = MaterialTheme.typography.bodyLarge,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                )
            }

            RecentLanguageChips(state = state, onLanguageSelected = onLanguageSelected)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    LanguagePicker(
                        languages = state.languages,
                        selectedTag = state.settings.languageTag,
                        recentTags = state.settings.recentLanguages,
                        onLanguageSelected = onLanguageSelected,
                    )
                }
                MicButton(isListening = state.isListening, rms = rms, onClick = onMicClick)
                Spacer(Modifier.weight(1f))
            }

            Text(
                text = stringResource(if (state.isListening) R.string.listening else R.string.tap_to_dictate),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.settings.spokenPunctuation && SpokenPunctuation.isSupported(activeTag)) {
                Text(
                    text = stringResource(
                        R.string.spoken_punctuation_hint,
                        SpokenPunctuation.examples(activeTag).joinToString(" · ") { "“${it}”" },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/** One tap between the languages someone actually speaks, e.g. English, Malay and Mandarin. */
@Composable
private fun RecentLanguageChips(state: VoiceUiState, onLanguageSelected: (String?) -> Unit) {
    val recent = state.settings.recentLanguages
    if (recent.size < 2) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        recent.forEach { tag ->
            FilterChip(
                selected = state.settings.languageTag == tag,
                onClick = { onLanguageSelected(tag) },
                label = { Text(SpeechLanguages.labelFor(tag)) },
            )
        }
    }
}

@Composable
private fun LanguagePicker(
    languages: List<SpeechLanguage>,
    selectedTag: String?,
    recentTags: List<String>,
    onLanguageSelected: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val followAppLabel = stringResource(R.string.language_follow_app)
    val currentLabel = selectedTag?.let { SpeechLanguages.labelFor(it) } ?: followAppLabel

    Box {
        TextButton(onClick = { expanded = true }) {
            Icon(
                Icons.Filled.Language,
                contentDescription = stringResource(R.string.speech_language),
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(currentLabel, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            LanguageMenuItem(followAppLabel, selected = selectedTag == null) {
                onLanguageSelected(null)
                expanded = false
            }
            if (recentTags.isNotEmpty()) {
                MenuHeader(stringResource(R.string.recent_languages))
                recentTags.forEach { tag ->
                    LanguageMenuItem(SpeechLanguages.labelFor(tag), selected = selectedTag == tag) {
                        onLanguageSelected(tag)
                        expanded = false
                    }
                }
            }
            val others = languages.filter { it.tag !in recentTags }
            if (others.isNotEmpty()) {
                HorizontalDivider()
                MenuHeader(stringResource(R.string.all_languages))
                others.forEach { language ->
                    LanguageMenuItem(language.label, selected = selectedTag == language.tag) {
                        onLanguageSelected(language.tag)
                        expanded = false
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun LanguageMenuItem(label: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        onClick = onClick,
        trailingIcon = {
            if (selected) Icon(Icons.Filled.Check, contentDescription = null)
        },
    )
}

@Composable
private fun MicButton(isListening: Boolean, rms: StateFlow<Float>, onClick: () -> Unit) {
    // Only animate while listening; an idle infinite transition would redraw every frame.
    val pulse = if (isListening) {
        val transition = rememberInfiniteTransition(label = "pulse")
        val fraction by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(durationMillis = 1600, easing = LinearEasing)),
            label = "pulseFraction",
        )
        fraction
    } else {
        0f
    }
    val rmsValue by rms.collectAsStateWithLifecycle()
    // SpeechRecognizer rms(dB) is roughly -2..10; map that span to 0..1 so normal speech drives it.
    val level by animateFloatAsState(
        targetValue = if (isListening) ((rmsValue + 2f) / 12f).coerceIn(0f, 1f) else 0f,
        animationSpec = tween(120),
        label = "level",
    )
    val primary = MaterialTheme.colorScheme.primary

    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(120.dp)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val maxRadius = size.minDimension / 2f
            if (isListening) {
                for (i in 0 until 2) {
                    val f = (pulse + i / 2f) % 1f
                    val radius = lerp(maxRadius * 0.55f, maxRadius, f) * (0.85f + 0.15f * level)
                    drawCircle(color = primary.copy(alpha = (1f - f) * 0.3f), radius = radius)
                }
            }
        }
        val buttonColor by animateColorAsState(
            targetValue = if (isListening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            label = "micColor",
        )
        FloatingActionButton(
            onClick = onClick,
            containerColor = buttonColor,
            modifier = Modifier.size(72.dp),
        ) {
            Icon(
                imageVector = if (isListening) Icons.Filled.Stop else Icons.Filled.Mic,
                contentDescription = stringResource(
                    if (isListening) R.string.stop_listening else R.string.start_voice_input
                ),
                modifier = Modifier.size(32.dp),
            )
        }
    }
}
