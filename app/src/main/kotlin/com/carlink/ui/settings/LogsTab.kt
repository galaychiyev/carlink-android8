package com.carlink.ui.settings

import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.carlink.R
import com.carlink.logging.FileExportService
import com.carlink.logserver.LogServer
import com.carlink.logging.FileLogManager
import com.carlink.logging.LogPreset
import com.carlink.logging.LoggingPreferences
import com.carlink.logging.apply
import com.carlink.logging.logError
import com.carlink.logging.logInfo
import com.carlink.logging.logWarn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Content for the Logs tab in SettingsScreen.
 * Provides controls for file logging, log level selection, and log file management.
 *
 * Known hazards (documented for future cleanup — do not silently fix):
 *  - Main-thread disk I/O: enable()/disable()/flush()/deleteLogFile() and size queries
 *    run on AndroidUiDispatcher.Main via rememberCoroutineScope(). ANR risk on slow
 *    storage. Fix: wrap in withContext(Dispatchers.IO). See call sites L207-221,
 *    L272-273, L403-407, L581-585.
 *  - LogLevelSelectorDialog uses a hardcoded 2x5 chip grid (L616-631). Adding an
 *    11th LogPreset silently drops it (no exhaustiveness check). Fix: drive from
 *    LogPreset.entries.chunked(5) or similar.
 *  - formatBytes vs formatFileSize are inconsistent (L938 vs L945) — see their docs.
 *
 * Compose tab: log list + level/preset/export controls; branches/length are declarative UI.
 */
@Suppress("CyclomaticComplexMethod", "LongMethod")
@Composable
internal fun LogsTabContent(
    context: android.content.Context,
    fileLogManager: FileLogManager?,
) {
    val scope = rememberCoroutineScope()
    // Localized context (LocalContext is language-wrapped at the Compose root) for Toast texts.
    val uiContext = LocalContext.current
    var logFiles by remember { mutableStateOf(emptyList<File>()) }
    var showDeleteDialog by remember { mutableStateOf<File?>(null) }
    var showLogLevelDialog by remember { mutableStateOf(false) }
    var showDebugWarningDialog by remember { mutableStateOf(false) }
    val colorScheme = MaterialTheme.colorScheme

    var pendingExportFile by remember { mutableStateOf<File?>(null) }
    var isExporting by remember { mutableStateOf(false) }

    // Wi-Fi log server (serve logs to a phone/PC on the same network, no USB stick needed).
    var logServerOn by remember { mutableStateOf(LogServer.isRunning) }
    var logServerPassword by remember { mutableStateOf(LogServer.getPassword(context)) }
    var showLogServerPasswordDialog by remember { mutableStateOf(false) }

    val createDocumentLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("text/plain"),
        ) { uri: Uri? ->
            val fileToExport = pendingExportFile
            if (uri != null && fileToExport != null) {
                scope.launch {
                    val result = FileExportService.writeFileToUri(context, uri, fileToExport)
                    result
                        // TODO(cleanup): bytesWritten is unused — rename to `_` in a future cleanup.
                        .onSuccess { bytesWritten ->
                            Toast
                                .makeText(
                                    context,
                                    uiContext.getString(R.string.logs_exported, fileToExport.name),
                                    Toast.LENGTH_SHORT,
                                ).show()
                        }.onFailure { error ->
                            logError("[FILE_EXPORT] Export failed: ${error.message}", tag = "FILE_LOG")
                            Toast
                                .makeText(
                                    context,
                                    uiContext.getString(R.string.logs_export_failed, error.message.orEmpty()),
                                    Toast.LENGTH_SHORT,
                                ).show()
                        }
                    pendingExportFile = null
                    isExporting = false
                }
            } else {
                logInfo("[FILE_EXPORT] User cancelled document picker", tag = "FILE_LOG")
                pendingExportFile = null
                isExporting = false
            }
        }

    // "Export all": pick a folder once (e.g. a USB flash drive) and write every log file there.
    val exportAllLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocumentTree(),
        ) { treeUri: Uri? ->
            if (treeUri == null) {
                logInfo("[FILE_EXPORT] Export all cancelled", tag = "FILE_LOG")
                return@rememberLauncherForActivityResult
            }
            fileLogManager?.flush()
            scope.launch {
                // Always include the in-memory log (what "View live logs" shows), so export does
                // not depend on "Save logs to file"; saved files are added when they exist.
                val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
                val live = File(context.cacheDir, "carlink-live-$stamp.log")
                val hasLive =
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.carlink.logging.LogBuffer.writeTo(live)
                    }
                val files = (if (hasLive) listOf(live) else emptyList()) + fileLogManager?.getLogFiles().orEmpty()
                if (files.isEmpty()) {
                    Toast.makeText(context, uiContext.getString(R.string.logs_export_all_empty), Toast.LENGTH_LONG).show()
                    return@launch
                }
                var ok = 0
                var lastError: String? = null
                for (file in files) {
                    val result =
                        runCatching {
                            val parent =
                                android.provider.DocumentsContract.buildDocumentUriUsingTree(
                                    treeUri,
                                    android.provider.DocumentsContract.getTreeDocumentId(treeUri),
                                )
                            val target =
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    android.provider.DocumentsContract.createDocument(
                                        context.contentResolver,
                                        parent,
                                        "text/plain",
                                        // The provider appends ".txt" for text/plain itself.
                                        file.nameWithoutExtension,
                                    )
                                } ?: error("cannot create ${file.name}")
                            FileExportService.writeFileToUri(context, target, file).getOrThrow()
                        }
                    if (result.isSuccess) ok++ else lastError = result.exceptionOrNull()?.message
                }
                live.delete()
                logInfo("[FILE_EXPORT] Export all: $ok/${files.size} files", tag = "FILE_LOG")
                val message =
                    if (lastError == null) {
                        uiContext.getString(R.string.logs_export_all_done, ok)
                    } else {
                        uiContext.getString(R.string.logs_export_failed, lastError)
                    }
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }

    val loggingPreferences = remember { LoggingPreferences.getInstance(context) }
    val isLoggingEnabled by loggingPreferences.loggingEnabledFlow.collectAsStateWithLifecycle(initialValue = false)
    val currentLogLevel by loggingPreferences.logLevelFlow.collectAsStateWithLifecycle(initialValue = LogPreset.SILENT)

    // remember{} with no key is correct: the debuggable flag is immutable for the process lifetime.
    val isDebugBuild =
        remember {
            try {
                val appInfo = context.packageManager.getApplicationInfo(context.packageName, 0)
                (appInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
            } catch (e: PackageManager.NameNotFoundException) {
                logWarn("[SettingsScreen] Failed to check debug build status: ${e.message}")
                false
            }
        }

    val dateFormat = remember { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()) }

    // Seeds once per fileLogManager instance (stable for process lifetime). Subsequent
    // file-list changes driven elsewhere in FileLogManager (e.g. rotation) will NOT
    // re-run this effect, so `logFiles.size` can lag behind the live size readouts
    // at L272-273. Fix: observe a StateFlow from FileLogManager if staleness matters.
    LaunchedEffect(fileLogManager) {
        logFiles = fileLogManager?.getLogFiles() ?: emptyList()
    }

    var viewerSource by remember { mutableStateOf<LogViewerSource?>(null) }
    viewerSource?.let { src ->
        LogViewerDialog(source = src, onBack = { viewerSource = null })
    }

    if (showLogServerPasswordDialog) {
        LogServerPasswordDialog(
            current = logServerPassword,
            onDismiss = { showLogServerPasswordDialog = false },
            onSave = { pw ->
                LogServer.setPassword(context, pw)
                logServerPassword = LogServer.getPassword(context)
                showLogServerPasswordDialog = false
            },
        )
    }

    if (fileLogManager == null) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.logs_not_available),
                style = MaterialTheme.typography.bodyLarge,
                color = colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    // Responsive max width - 75% of container width, clamped between 400dp and 1200dp
    val windowInfo = LocalWindowInfo.current
    val density = LocalDensity.current
    val containerWidthDp = with(density) { windowInfo.containerSize.width.toDp() }
    val maxContentWidth = (containerWidthDp * 0.75f).coerceIn(400.dp, 1200.dp)

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = maxContentWidth)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DashboardDimens.DialogGap),
            ) {
                LogsActionButton(
                    label = stringResource(R.string.logviewer_open_live),
                    icon = Icons.Rounded.Visibility,
                    primary = true,
                    onClick = { viewerSource = LogViewerSource.Live },
                    modifier = Modifier.weight(1f),
                )
                LogsActionButton(
                    label = stringResource(R.string.logs_export_all),
                    icon = Icons.Rounded.Usb,
                    primary = false,
                    onClick = { exportAllLauncher.launch(null) },
                    modifier = Modifier.weight(1f),
                )
            }

            LoggingControlCard(
                title = stringResource(R.string.logs_file_logging_title),
                icon = Icons.AutoMirrored.Rounded.Article,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.logs_save_to_file),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(R.string.logs_save_to_file_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(16.dp))
                    Switch(
                        checked = isLoggingEnabled,
                        onCheckedChange = { enabled ->
                            // HAZARD: scope is AndroidUiDispatcher.Main. enable() acquires
                            // writerLock, opens FileOutputStream, writes header, and runs
                            // cleanOldLogs() (iterates + deletes). disable() flushes + closes.
                            // getLogFiles() stats the log dir. All synchronous disk I/O on the
                            // main thread — ANR risk on slow storage. Fix: wrap each call in
                            // withContext(Dispatchers.IO).
                            scope.launch {
                                if (enabled && isDebugBuild) {
                                    showDebugWarningDialog = true
                                } else {
                                    loggingPreferences.setLoggingEnabled(enabled)
                                    if (enabled) {
                                        fileLogManager.enable()
                                    } else {
                                        fileLogManager.disable()
                                    }
                                    logFiles = fileLogManager.getLogFiles()
                                }
                            }
                        },
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Surface(
                    onClick = { showLogLevelDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    color = colorScheme.surfaceContainerHighest,
                ) {
                    Row(
                        modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.logs_log_level),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = stringResource(currentLogLevel.descriptionRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(currentLogLevel.displayNameRes),
                            style = MaterialTheme.typography.titleMedium,
                            color = currentLogLevel.color,
                        )
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            tint = colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // PERF SMELL: recomputed every recomposition on the main thread.
                // getTotalLogSize() stats every file in the log dir; getCurrentLogFileSize()
                // contends with the 1 Hz flush executor's writerLock. Fix: hoist behind a
                // StateFlow updated on a background dispatcher, or cache via remember with
                // an explicit invalidation key.
                val totalSize = fileLogManager.getTotalLogSize()
                val currentFileSize = fileLogManager.getCurrentLogFileSize()

                if (isLoggingEnabled || logFiles.isNotEmpty()) {
                    val parts =
                        buildList {
                            add("${stringResource(R.string.logs_status_log_files)} ${logFiles.size}")
                            add("${stringResource(R.string.logs_total_size)} ${formatBytes(totalSize)}")
                            if (isLoggingEnabled && currentFileSize > 0) {
                                add("${stringResource(R.string.logs_current_file)} ${formatBytes(currentFileSize)}")
                            }
                        }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = parts.joinToString("  •  "),
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Wi-Fi log server: hand the logs to a phone/PC on the same network (no USB stick).
            LoggingControlCard(
                title = stringResource(R.string.logs_wifi_title),
                icon = Icons.Rounded.Wifi,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.logs_wifi_serve),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(R.string.logs_wifi_serve_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(16.dp))
                    Switch(
                        checked = logServerOn,
                        onCheckedChange = { on ->
                            if (on) LogServer.start(context) else LogServer.stop(context)
                            logServerOn = LogServer.isRunning
                        },
                    )
                }

                if (logServerOn) {
                    val url = LogServer.url(context)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text =
                            if (url != null) {
                                stringResource(R.string.logs_wifi_address, url)
                            } else {
                                stringResource(R.string.logs_wifi_no_network)
                            },
                        style = MaterialTheme.typography.titleMedium,
                        color = colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Surface(
                        onClick = { showLogServerPasswordDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small,
                        color = colorScheme.surfaceContainerHighest,
                    ) {
                        Row(
                            modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.logs_wifi_password, logServerPassword),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = stringResource(R.string.logs_wifi_password_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // Log Files Card
            if (logFiles.isNotEmpty()) {
                LoggingControlCard(
                    title = stringResource(R.string.logs_log_files_title),
                    icon = Icons.Rounded.Folder,
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        logFiles.forEach { file ->
                            LogFileItem(
                                file = file,
                                dateFormat = dateFormat,
                                isExportEnabled = !isExporting,
                                onDelete = { showDeleteDialog = file },
                                onView = {
                                    fileLogManager.flush()
                                    viewerSource = LogViewerSource.SavedFile(file)
                                },
                                onExport = {
                                    // Check file still exists before export
                                    if (!file.exists()) {
                                        Toast
                                            .makeText(
                                                context,
                                                uiContext.getString(R.string.logs_file_no_longer_exists),
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        logFiles = fileLogManager.getLogFiles()
                                        return@LogFileItem
                                    }

                                    // SOFT-GATE RACE: `isExporting = true` is set synchronously,
                                    // but the IconButton's `enabled` flag only flips after
                                    // recomposition. A second fast tap in that window can
                                    // stomp `pendingExportFile`. Fix: gate the SAF launcher
                                    // itself (e.g. a MutexOrAtomicRef) instead of the button.
                                    pendingExportFile = file
                                    isExporting = true

                                    // flush() is synchronous — wrap in Dispatchers.IO to keep
                                    // main responsive. Drains the queue before SAF handoff so
                                    // the exported file reflects latest writes.
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            fileLogManager.flush()
                                        }
                                        try {
                                            createDocumentLauncher.launch(file.name)
                                        } catch (e: Exception) {
                                            logError(
                                                "[FILE_EXPORT] Failed to launch document picker: ${e.message}",
                                                tag = "FILE_LOG",
                                            )
                                            Toast
                                                .makeText(
                                                    context,
                                                    uiContext.getString(R.string.logs_cannot_open_picker),
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            pendingExportFile = null
                                            isExporting = false
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    // Log Level Selector Dialog
    if (showLogLevelDialog) {
        LogLevelSelectorDialog(
            currentLevel = currentLogLevel,
            onDismiss = { showLogLevelDialog = false },
            onSelectLevel = { preset ->
                scope.launch {
                    loggingPreferences.setLogLevel(preset)
                    preset.apply()
                    showLogLevelDialog = false
                }
            },
        )
    }

    // Debug Build Warning Dialog
    if (showDebugWarningDialog) {
        AlertDialog(
            onDismissRequest = { showDebugWarningDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = colorScheme.error,
                )
            },
            title = { Text(stringResource(R.string.logs_debug_warning_title)) },
            text = {
                Text(stringResource(R.string.logs_debug_warning_text))
            },
            confirmButton = {
                Button(
                    onClick = {
                        // HAZARD: same main-thread I/O as the Switch handler above —
                        // enable() + getLogFiles() run synchronously on the UI dispatcher.
                        // Fix: wrap in withContext(Dispatchers.IO).
                        scope.launch {
                            loggingPreferences.setLoggingEnabled(true)
                            fileLogManager.enable()
                            logFiles = fileLogManager.getLogFiles()
                            showDebugWarningDialog = false
                        }
                    },
                    shape = CarButtonStyle.shape,
                    colors = CarButtonStyle.danger(),
                ) {
                    Text(stringResource(R.string.logs_enable_anyway))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDebugWarningDialog = false }) {
                    Text(stringResource(R.string.logs_cancel))
                }
            },
        )
    }

    // Delete Confirmation Dialog
    showDeleteDialog?.let { file ->
        val fileSizeStr = formatFileSize(file.length())

        Dialog(onDismissRequest = { showDeleteDialog = null }) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
            ) {
                Column(
                    modifier = Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteForever,
                            contentDescription = null,
                            tint = colorScheme.error,
                            modifier = Modifier.size(24.dp),
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Text(
                            text = stringResource(R.string.logs_delete_dialog_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = file.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    Text(
                        text = fileSizeStr,
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.logs_permanent_deletion_text),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant,
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TextButton(
                            onClick = { showDeleteDialog = null },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.logs_cancel))
                        }
                        Button(
                            // HAZARD: deleteLogFile() and getLogFiles() run directly on the
                            // main thread (no scope.launch wrapper). File.delete() + dir
                            // listing is synchronous disk I/O. Fix: wrap in
                            // scope.launch { withContext(Dispatchers.IO) { ... } }.
                            onClick = {
                                fileLogManager.deleteLogFile(file)
                                logFiles = fileLogManager.getLogFiles()
                                showDeleteDialog = null
                            },
                            modifier = Modifier.weight(2f),
                            shape = CarButtonStyle.shape,
                    colors = CarButtonStyle.danger(),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteForever,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.logs_delete_file))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Modal dialog presenting available [LogPreset]s as a 2-column chip grid.
 *
 * HAZARD: the column lists below are hand-maintained against the 10 current
 * LogPreset values. Adding an 11th preset will silently drop it from the UI —
 * there is no compile-time exhaustiveness check (a `when` over LogPreset would
 * fail; two hardcoded lists will not). Fix: drive the grid from
 * `LogPreset.entries.chunked(5)` (or chunked(ceil(n/2))) so new presets are
 * picked up automatically.
 *
 * Compose dialog; length is declarative UI layout.
 */
@Suppress("LongMethod")
@Composable
private fun LogLevelSelectorDialog(
    currentLevel: LogPreset,
    onDismiss: () -> Unit,
    onSelectLevel: (LogPreset) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme

    // WARNING: hand-enumerated — must be kept in sync with LogPreset. See KDoc above.
    val leftColumn =
        listOf(
            LogPreset.SILENT,
            LogPreset.MINIMAL,
            LogPreset.NORMAL,
            LogPreset.DEBUG,
            LogPreset.PERFORMANCE,
        )
    val rightColumn =
        listOf(
            LogPreset.RX_MESSAGES,
            LogPreset.VIDEO_ONLY,
            LogPreset.AUDIO_ONLY,
            LogPreset.PIPELINE_DEBUG,
            LogPreset.CLUSTER_MEDIA,
        )

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier =
                    Modifier
                        .padding(16.dp)
                        .verticalScroll(rememberScrollState()),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = colorScheme.primary,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = stringResource(R.string.logs_select_log_level),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Two columns with specific preset order
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Left column
                    Column(modifier = Modifier.weight(1f)) {
                        leftColumn.forEach { preset ->
                            LogPresetChip(
                                preset = preset,
                                isSelected = preset == currentLevel,
                                onClick = { onSelectLevel(preset) },
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }
                    // Right column
                    Column(modifier = Modifier.weight(1f)) {
                        rightColumn.forEach { preset ->
                            LogPresetChip(
                                preset = preset,
                                isSelected = preset == currentLevel,
                                onClick = { onSelectLevel(preset) },
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }
                }

                // Cancel button aligned right
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.logs_cancel))
                    }
                }
            }
        }
    }
}

/**
 * Single selectable chip inside [LogLevelSelectorDialog].
 * Displays the preset's display name, description, and color-coded selection state.
 *
 * Compose chip; length is declarative UI layout.
 */
@Suppress("LongMethod")
@Composable
private fun LogPresetChip(
    preset: LogPreset,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme

    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = if (isSelected) preset.color.copy(alpha = 0.15f) else colorScheme.surfaceContainerHighest,
        border =
            if (isSelected) BorderStroke(2.dp, preset.color) else null,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(20.dp)
                        .then(
                            if (isSelected) {
                                Modifier.background(preset.color, shape = CircleShape)
                            } else {
                                Modifier.background(Color.Transparent, shape = CircleShape)
                            },
                        ).border(
                            width = 2.dp,
                            color = preset.color,
                            shape = CircleShape,
                        ),
                contentAlignment = Alignment.Center,
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = colorScheme.surface,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(preset.displayNameRes),
                    style =
                        MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                    color = preset.color,
                )
                Text(
                    text = stringResource(preset.descriptionRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Material 3 card container used as a section wrapper inside the Logs tab.
 * Renders an icon + title header followed by caller-provided [content] in a
 * padded column. Used for both the "File Logging" and "Log Files" sections.
 */
@Composable
private fun LoggingControlCard(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = colorScheme.surfaceContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
        ) {
            // Header row
            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            content()
        }
    }
}

/**
 * Single row in the Log Files list. Shows filename, size + last-modified timestamp,
 * and export/delete icon buttons. `isExportEnabled` is the soft gate driven by
 * the parent's `isExporting` flag — see race note at the call site.
 *
 * Compose list item; length is declarative UI layout.
 */
@Suppress("LongMethod")
@Composable
private fun LogFileItem(
    file: File,
    dateFormat: SimpleDateFormat,
    isExportEnabled: Boolean = true,
    onDelete: () -> Unit,
    onExport: () -> Unit,
    onView: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colorScheme.surfaceContainerHighest,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Description,
                contentDescription = null,
                tint = colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style =
                        MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.Medium,
                        ),
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    text = "${formatFileSize(file.length())} • ${dateFormat.format(Date(file.lastModified()))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }

            IconButton(onClick = onView) {
                Icon(
                    imageVector = Icons.Rounded.Visibility,
                    contentDescription = stringResource(R.string.logviewer_open_file),
                    tint = colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
            }

            IconButton(
                onClick = onExport,
                enabled = isExportEnabled,
            ) {
                Icon(
                    imageVector = Icons.Rounded.SaveAlt,
                    contentDescription = stringResource(R.string.logs_export),
                    tint = if (isExportEnabled) colorScheme.primary else colorScheme.onSurface.copy(alpha = 0.38f),
                    modifier = Modifier.size(24.dp),
                )
            }

            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = stringResource(R.string.logs_delete),
                    tint = colorScheme.error,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

/** One of the two page-level actions (open the viewer / export everything). */
@Composable
private fun LogsActionButton(
    label: String,
    icon: ImageVector,
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = DashboardDimens.DialogButtonHeight),
        shape = MaterialTheme.shapes.medium,
        colors = if (primary) CarButtonStyle.primary() else CarButtonStyle.neutral(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colorScheme.primary,
            modifier = Modifier.size(24.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

// ==================== UTILITY FUNCTIONS ====================

/** Human-readable size with unit auto-selected (B / KB / MB). Preferred formatter. */
private fun formatBytes(bytes: Long): String =
    when {
        bytes >= 1024 * 1024 -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

/**
 * Legacy: always renders in KB regardless of magnitude (e.g. a 5 MB file reads as
 * "5120.0 KB"). Kept only to avoid a UX diff at call sites L428 and L875.
 *
 * TODO(cleanup): consolidate on [formatBytes] and delete this function.
 */
private fun formatFileSize(bytes: Long): String {
    val kb = bytes / 1024.0
    return "${String.format(Locale.US, "%.1f", kb)} KB"
}

/** Small dialog to view and change the Wi-Fi log server password. */
@Composable
private fun LogServerPasswordDialog(
    current: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.logs_wifi_password_dialog_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { onSave(text) }) {
                Text(text = stringResource(R.string.main_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.main_cancel))
            }
        },
    )
}
