package com.carlink.ui.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.carlink.R
import com.carlink.ui.theme.AutomotiveDimens

/** Language picker: English / Türkçe / Azərbaycan. Applies instantly, no restart. */
@Composable
internal fun LanguageDialog(
    currentLanguage: AppLanguage,
    onSelect: (AppLanguage) -> Unit,
    onDismiss: () -> Unit,
) {
    ActionDialog(
        title = stringResource(R.string.language_title),
        icon = Icons.Default.Language,
        onDismiss = onDismiss,
    ) {
        AppLanguage.entries.forEachIndexed { index, language ->
            if (index > 0) Spacer(modifier = Modifier.height(DashboardDimens.ButtonGap))
            val selected = language == currentLanguage
            val modifier = Modifier.fillMaxWidth().heightIn(min = AutomotiveDimens.ButtonMinHeight)
            val padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
            val content: @Composable () -> Unit = {
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        modifier = Modifier.size(AutomotiveDimens.IconSize),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(text = language.nativeName, style = MaterialTheme.typography.titleMedium)
            }
            if (selected) {
                Button(onClick = { onSelect(language) }, modifier = modifier, contentPadding = padding) { content() }
            } else {
                FilledTonalButton(onClick = { onSelect(language) }, modifier = modifier, contentPadding = padding) { content() }
            }
        }
    }
}
