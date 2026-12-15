package com.carlink.ui.settings

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.carlink.BuildConfig
import com.carlink.R
import com.carlink.logging.logWarn

private const val DEVELOPER_NAME = "Mahammad Galaychiyev"
private const val DEVELOPER_EMAIL = "qalayciyev@gmail.com"
private const val ORIGINAL_PROJECT = "Carlink (lvalen91)"
private const val DEVELOPER_PAGE = "github.com/galaychiyev"

/** Who made the app, which version this is and where to find it. */
@Composable
internal fun AboutDialog(
    appVersion: String,
    /** Version that can be installed, or null when this one is the latest known. */
    newVersion: String?,
    onUpdate: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    ActionDialog(
        title = stringResource(R.string.about_title),
        icon = Icons.Rounded.Info,
        onDismiss = onDismiss,
    ) {
        AboutRow(
            icon = Icons.Rounded.NewReleases,
            label = stringResource(R.string.about_version),
            value = "$appVersion  (${displayDate(BuildConfig.VERSION_DATE)})",
        )
        if (newVersion != null) {
            PrimaryActionButton(
                label = stringResource(R.string.update_new_version, newVersion),
                icon = Icons.Rounded.SystemUpdate,
                contentDescription = stringResource(R.string.update_available),
                onClick = onUpdate,
            )
        }
        AboutRow(Icons.Rounded.Person, stringResource(R.string.about_developer), DEVELOPER_NAME)
        AboutRow(Icons.Rounded.Email, stringResource(R.string.about_email), DEVELOPER_EMAIL) {
            context.openLink("mailto:$DEVELOPER_EMAIL")
        }
        AboutRow(Icons.Rounded.Code, "GitHub", DEVELOPER_PAGE) { context.openLink("https://$DEVELOPER_PAGE") }
        AboutRow(Icons.Rounded.AccountTree, stringResource(R.string.about_based_on), ORIGINAL_PROJECT)
    }
}

@Composable
private fun AboutRow(
    icon: ImageVector,
    label: String,
    value: String,
    onClick: (() -> Unit)? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = DashboardDimens.DialogButtonHeight)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = colorScheme.primary, modifier = Modifier.size(24.dp))
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = MaterialTheme.typography.bodySmall, color = colorScheme.onSurfaceVariant)
            Text(text = value, style = MaterialTheme.typography.titleMedium, color = colorScheme.onSurface)
        }
    }
}

/** "2026-12-15" to "15.12.2026"; anything else is shown as is. */
private fun displayDate(iso: String): String = iso.split('-').takeIf { it.size == 3 }?.reversed()?.joinToString(".") ?: iso

/** Head units often have no browser or mail app; then the text on screen has to be enough. */
private fun Context.openLink(uri: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, uri.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: android.content.ActivityNotFoundException) {
        logWarn("[UI_ACTION] No app can open $uri: ${e.message}", tag = "UI")
    }
}
