package com.carlink.ui.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.Button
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
        icon = Icons.Rounded.Language,
        onDismiss = onDismiss,
    ) {
        AppLanguage.entries.forEachIndexed { index, language ->
            if (index > 0) Spacer(modifier = Modifier.height(DashboardDimens.DialogGap))
            val selected = language == currentLanguage
            val modifier = Modifier.fillMaxWidth().heightIn(min = DashboardDimens.DialogButtonHeight)
            val padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
            val content: @Composable () -> Unit = {
                if (selected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(AutomotiveDimens.IconSize),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(text = language.nativeName, style = MaterialTheme.typography.titleMedium)
            }
            if (selected) {
                Button(shape = CarButtonStyle.shape, colors = CarButtonStyle.primary(), onClick = { onSelect(language) }, modifier = modifier, contentPadding = padding) { content() }
            } else {
                Button(shape = CarButtonStyle.shape, colors = CarButtonStyle.neutral(), onClick = { onSelect(language) }, modifier = modifier, contentPadding = padding) { content() }
            }
        }
    }
}
