package com.carlink.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.carlink.R
import com.carlink.logging.LogBuffer
import com.carlink.logging.LogCategory
import com.carlink.logging.LogEntry
import com.carlink.logging.Logger
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What the viewer shows: the live in-memory buffer, or a saved log file. */
sealed interface LogViewerSource {
    data object Live : LogViewerSource

    data class SavedFile(
        val file: File,
    ) : LogViewerSource
}

/** Level groups offered as filter chips (VERBOSE is folded into DEBUG). */
private enum class LevelFilter(
    @StringRes val labelRes: Int,
    val color: Color,
) {
    ERROR(R.string.logviewer_level_error, Color(0xFFEF5350)),
    WARN(R.string.logviewer_level_warn, Color(0xFFFFB74D)),
    INFO(R.string.logviewer_level_info, Color(0xFF64B5F6)),
    DEBUG(R.string.logviewer_level_debug, Color(0xFF9E9E9E)),
    ;

    companion object {
        fun of(level: Logger.Level): LevelFilter =
            when (level) {
                Logger.Level.ERROR -> ERROR
                Logger.Level.WARN -> WARN
                Logger.Level.INFO -> INFO
                Logger.Level.DEBUG, Logger.Level.VERBOSE -> DEBUG
            }
    }
}

@get:StringRes
private val LogCategory.labelRes: Int
    get() =
        when (this) {
            LogCategory.CONNECTION -> R.string.logviewer_cat_connection
            LogCategory.VIDEO -> R.string.logviewer_cat_video
            LogCategory.AUDIO -> R.string.logviewer_cat_audio
            LogCategory.NAVIGATION -> R.string.logviewer_cat_navigation
            LogCategory.APP -> R.string.logviewer_cat_app
        }

/** Full-screen host so the viewer gets the whole 1024x600 panel (no page header above it). */
@Composable
internal fun LogViewerDialog(
    source: LogViewerSource,
    onBack: () -> Unit,
) {
    Dialog(
        onDismissRequest = onBack,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        // Open with nothing focused and the keyboard hidden: the search field only takes focus
        // (and shows the keyboard) when the user taps it.
        val dialogWindow = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        androidx.compose.runtime.LaunchedEffect(Unit) {
            dialogWindow?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
            kotlinx.coroutines.delay(50)
            focusManager.clearFocus(force = true)
        }
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            LogViewerScreen(source = source, onBack = onBack)
        }
    }
}

private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

/**
 * Full-page log viewer: level + category filters, text search, live follow/pause.
 */
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
internal fun LogViewerScreen(
    source: LogViewerSource,
    onBack: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isLive = source is LogViewerSource.Live

    var entries by remember { mutableStateOf<List<LogEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(!isLive) }
    var paused by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val levels = remember { mutableStateListOf(LevelFilter.ERROR, LevelFilter.WARN, LevelFilter.INFO) }
    val categories = remember { mutableStateListOf(*LogCategory.entries.toTypedArray()) }

    // Load data: live buffer (refreshed at most ~3x/s while not paused) or a saved file once.
    LaunchedEffect(source, paused) {
        when (source) {
            is LogViewerSource.Live -> {
                if (paused) return@LaunchedEffect
                var lastVersion = -1L
                while (true) {
                    val v = LogBuffer.version.value
                    if (v != lastVersion) {
                        lastVersion = v
                        entries = LogBuffer.snapshot()
                    }
                    delay(300)
                }
            }
            is LogViewerSource.SavedFile -> {
                entries =
                    withContext(Dispatchers.IO) {
                        try {
                            LogBuffer.parseFile(source.file)
                        } catch (e: java.io.IOException) {
                            emptyList()
                        }
                    }
                loading = false
            }
        }
    }

    val filtered =
        remember(entries, levels.toList(), categories.toList(), query) {
            val q = query.trim()
            entries.filter { e ->
                LevelFilter.of(e.level) in levels &&
                    e.category in categories &&
                    (q.isEmpty() || e.message.contains(q, ignoreCase = true) || e.tag?.contains(q, ignoreCase = true) == true)
            }
        }

    val listState = rememberLazyListState()
    // Follow the newest line while live and not paused.
    LaunchedEffect(filtered.size, paused) {
        if (isLive && !paused && filtered.isNotEmpty()) listState.scrollToItem(filtered.lastIndex)
    }
    // Saved files open at the end (most recent events).
    LaunchedEffect(loading) {
        if (!isLive && !loading && filtered.isNotEmpty()) listState.scrollToItem(filtered.lastIndex)
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp)) {
        // Top bar
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.logviewer_back))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text =
                        when (source) {
                            is LogViewerSource.Live -> stringResource(R.string.logviewer_title_live)
                            is LogViewerSource.SavedFile -> source.file.name
                        },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                )
                Text(
                    text = stringResource(R.string.logviewer_count, filtered.size, entries.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            SearchPill(
                query = query,
                onQueryChange = { query = it },
                modifier = Modifier.weight(1.4f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            if (isLive) {
                IconButton(onClick = { paused = !paused }) {
                    Icon(
                        if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription =
                            stringResource(if (paused) R.string.logviewer_resume else R.string.logviewer_pause),
                    )
                }
                IconButton(onClick = {
                    LogBuffer.clear()
                    entries = emptyList()
                }) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = stringResource(R.string.logviewer_clear))
                }
            }
        }

        // Level chips + category chips (one scrollable row each)
        Spacer(modifier = Modifier.height(4.dp))
        ChipRow {
            LevelFilter.entries.forEach { lf ->
                ToggleChip(
                    label = stringResource(lf.labelRes),
                    selected = lf in levels,
                    dotColor = lf.color,
                    onClick = { if (lf in levels) levels.remove(lf) else levels.add(lf) },
                )
            }
        }
        ChipRow {
            ToggleChip(
                label = stringResource(R.string.logviewer_cat_all),
                selected = categories.size == LogCategory.entries.size,
                onClick = {
                    categories.clear()
                    categories.addAll(LogCategory.entries)
                },
            )
            LogCategory.entries.forEach { cat ->
                ToggleChip(
                    label = stringResource(cat.labelRes),
                    selected = cat in categories && categories.size != LogCategory.entries.size,
                    onClick = {
                        // From "all", a tap shows only that category; afterwards it toggles.
                        if (categories.size == LogCategory.entries.size) {
                            categories.clear()
                            categories.add(cat)
                        } else if (cat in categories) {
                            categories.remove(cat)
                            if (categories.isEmpty()) categories.addAll(LogCategory.entries)
                        } else {
                            categories.add(cat)
                        }
                    },
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        HorizontalDivider()

        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color(0xFF0E1214), RoundedCornerShape(8.dp)),
        ) {
            when {
                loading -> CenterNote(stringResource(R.string.logviewer_loading))
                filtered.isEmpty() -> CenterNote(stringResource(R.string.logviewer_empty))
                else ->
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(6.dp)) {
                        items(filtered, key = { it.id }) { e -> LogRow(e) }
                    }
            }
        }
    }
}

/**
 * Slim search field for the top bar. It cannot take focus until the user taps it, so opening the
 * viewer never focuses it or pops up the keyboard (Compose otherwise gives initial focus to the
 * first focusable when the window is not in touch mode, e.g. on head units with keys).
 */
@Composable
private fun SearchPill(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    var active by remember { mutableStateOf(false) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(active) { if (active) focus.requestFocus() }
    Row(
        modifier =
            modifier
                .height(44.dp)
                .background(colorScheme.surfaceContainerHighest, RoundedCornerShape(22.dp))
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                ) { active = true }
                .padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Rounded.Search,
            contentDescription = null,
            tint = if (active) colorScheme.primary else colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(
                    text = stringResource(R.string.logviewer_search),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            androidx.compose.foundation.text.BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                // Disabled until tapped: taps then reach the row, which activates the field.
                enabled = active,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colorScheme.onSurface),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(colorScheme.primary),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .focusProperties { canFocus = active },
            )
        }
        if (query.isNotEmpty()) {
            IconButton(onClick = { onQueryChange("") }) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.logviewer_clear),
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
            Spacer(modifier = Modifier.width(14.dp))
        }
    }
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) { content() }
}

@Composable
private fun ToggleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    dotColor: Color? = null,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon =
            dotColor?.let { c ->
                { Box(modifier = Modifier.size(10.dp).background(c, RoundedCornerShape(5.dp))) }
            },
        colors = FilterChipDefaults.filterChipColors(),
    )
}

@Composable
private fun CenterNote(text: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LogRow(e: LogEntry) {
    val lf = LevelFilter.of(e.level)
    val time = e.timeText ?: timeFormat.format(Date(e.timestamp))
    val textColor =
        when (lf) {
            LevelFilter.ERROR -> Color(0xFFFF8A80)
            LevelFilter.WARN -> Color(0xFFFFD180)
            else -> Color(0xFFE0E0E0)
        }
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            text = time,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            color = Color(0xFF9E9E9E),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = e.level.name.first().toString(),
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = lf.color,
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = (e.tag?.let { "[$it] " } ?: "") + e.message,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            color = textColor,
        )
    }
}
