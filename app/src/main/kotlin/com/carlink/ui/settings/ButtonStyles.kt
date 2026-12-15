package com.carlink.ui.settings

import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Shape

/**
 * The one look shared by every filled button in the app: same corner, dark containers and light
 * text, so no button is a bright block in the dark. Accent colors go on icons, not containers.
 */
internal object CarButtonStyle {
    val shape: Shape
        @Composable get() = MaterialTheme.shapes.medium

    @Composable
    fun neutral(): ButtonColors =
        ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
        )

    /** The main or the selected choice: dark teal with light text. */
    @Composable
    fun primary(): ButtonColors =
        ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )

    /** Final confirmation of something that cannot be undone. */
    @Composable
    fun danger(): ButtonColors =
        ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        )
}
