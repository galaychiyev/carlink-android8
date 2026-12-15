package com.carlink.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.carlink.R
import com.carlink.update.UpdateError
import com.carlink.update.UpdateState
import com.carlink.update.update

/**
 * One popup for the whole update: check → what's new → download progress → install. Closing it
 * does not stop a download; reopening shows the current step.
 */
@Composable
internal fun UpdateDialog(
    state: UpdateState,
    appVersion: String,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    ActionDialog(
        title = stringResource(R.string.update_title),
        icon = Icons.Rounded.SystemUpdate,
        onDismiss = onDismiss,
    ) {
        Text(
            text = stringResource(R.string.update_installed, appVersion),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        state.update?.let { info ->
            Text(
                text = stringResource(R.string.update_new_version, info.version),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(modifier = Modifier.height(12.dp))

        when (state) {
            UpdateState.Idle -> Unit
            UpdateState.Checking -> {
                Message(stringResource(R.string.update_checking))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            UpdateState.UpToDate -> Message(stringResource(R.string.update_up_to_date))
            is UpdateState.Available ->
                if (state.info.notes.isNotEmpty()) {
                    Text(
                        text = state.info.notes,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.heightIn(max = 190.dp).verticalScroll(rememberScrollState()),
                    )
                }
            is UpdateState.Downloading -> {
                val total = state.info.sizeBytes.coerceAtLeast(1)
                val fraction = (state.bytes.toFloat() / total).coerceIn(0f, 1f)
                Message(
                    stringResource(
                        R.string.update_downloading,
                        (fraction * 100).toInt(),
                        state.bytes / BYTES_PER_MB,
                        total / BYTES_PER_MB,
                    ),
                )
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().height(8.dp))
            }
            is UpdateState.Ready -> Message(stringResource(R.string.update_ready))
            is UpdateState.Failed ->
                Message(
                    stringResource(
                        when (state.error) {
                            UpdateError.NETWORK -> R.string.update_error_network
                            UpdateError.BAD_FILE -> R.string.update_error_file
                            UpdateError.NO_INSTALLER -> R.string.update_error_installer
                        },
                    ),
                    isError = true,
                )
        }

        Spacer(modifier = Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DashboardDimens.DialogGap),
        ) {
            val button = Modifier.weight(1f).heightIn(min = DashboardDimens.DialogButtonHeight)
            Button(shape = CarButtonStyle.shape, colors = CarButtonStyle.neutral(), onClick = onDismiss, modifier = button) { Label(R.string.update_close) }
            when (state) {
                UpdateState.Checking -> Unit
                UpdateState.Idle, UpdateState.UpToDate ->
                    Button(shape = CarButtonStyle.shape, colors = CarButtonStyle.primary(), onClick = onCheck, modifier = button) { Label(R.string.update_check) }
                is UpdateState.Available ->
                    Button(shape = CarButtonStyle.shape, colors = CarButtonStyle.primary(), onClick = onDownload, modifier = button) { Label(R.string.update_download) }
                is UpdateState.Downloading ->
                    Button(shape = CarButtonStyle.shape, colors = CarButtonStyle.neutral(), onClick = onCancelDownload, modifier = button) { Label(R.string.main_cancel) }
                is UpdateState.Ready ->
                    Button(shape = CarButtonStyle.shape, colors = CarButtonStyle.primary(), onClick = onInstall, modifier = button) { Label(R.string.update_install) }
                is UpdateState.Failed ->
                    Button(shape = CarButtonStyle.shape, colors = CarButtonStyle.primary(), onClick = if (state.info == null) onCheck else onDownload, modifier = button) {
                        Label(R.string.update_retry)
                    }
            }
        }
    }
}

@Composable
private fun Message(
    text: String,
    isError: Boolean = false,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
    )
    Spacer(modifier = Modifier.height(8.dp))
}

@Composable
private fun Label(textRes: Int) = Text(text = stringResource(textRes), style = MaterialTheme.typography.titleMedium, maxLines = 2)

private const val BYTES_PER_MB = 1024f * 1024f
