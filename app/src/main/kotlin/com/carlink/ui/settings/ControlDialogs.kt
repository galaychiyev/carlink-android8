package com.carlink.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.Switch
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PhoneDisabled
import androidx.compose.material.icons.rounded.PowerOff
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VideoSettings
import androidx.compose.material.icons.rounded.WebAsset
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.carlink.R
import com.carlink.ui.components.LoadingSpinner
import com.carlink.ui.theme.AutomotiveDimens

/**
 * Which modal (if any) the settings dashboard is currently showing. EXACTLY ONE is ever in
 * composition — the dashboard renders `when (modal)`, so moving from one value to another
 * closes the first window before opening the second.
 *
 * DESIGN DECISION — sequenced, not stacked (see the task brief's open question):
 * The dashboard collapses "Box Configuration" and "App Control" into buttons that open a
 * popup, and each popup has an entry ("Configure" / "Display Mode") that opens a second,
 * much larger dialog. The naive build is two nested `Dialog`s. We deliberately don't do that:
 *
 *  1. Material 3 dialog guidance treats dialogs as purposefully interruptive, single-task
 *     surfaces and advises against a dialog launching another dialog; the one sanctioned
 *     exception is a short confirmation ("Are you sure?") over the task that needs it.
 *  2. Android Automotive design guidance (driver-distraction rules, Car UI library) pushes
 *     shallow task depth and unambiguous back behaviour; two stacked windows give the driver
 *     two scrims, two dismiss targets and a back button whose effect depends on z-order.
 *  3. Each Compose `Dialog` is its own window. Stacking them doubles the scrim, splits
 *     accessibility focus between windows (TalkBack can land in the obscured one), and the
 *     slide-in dashboard animation can't coordinate with window-level dialogs at all.
 *  4. The alternative of expanding "Configure" IN PLACE inside the first popup would force a
 *     compact 3-button sheet to morph into the 600dp-wide multi-section configuration UI,
 *     and would require refactoring `AdapterConfigurationDialog`/`DisplayModeDialog` (which
 *     own window-level preview side effects) out of their `Dialog` wrappers. Nothing inside
 *     those dialogs is supposed to change in this pass.
 *
 * So the popups REPLACE each other: tapping "Configure" closes the actions popup and opens
 * the configuration dialog; dismissing (Cancel / scrim / back) steps back to [parent] — the
 * popup you came from — while committing an action (Apply, Reset, Close) returns to the
 * dashboard because the task is done. The user gets the same one-tap path with never more
 * than one modal on screen and a back button that always means "one step up".
 *
 * The confirmation AlertDialogs that already exist INSIDE `AdapterConfigurationDialog`
 * (Reboot Adapter) are left as-is: a confirmation over its own task is the accepted pattern.
 */
enum class DashboardModal {
    NONE,
    ADAPTER_ACTIONS,
    APP_CONTROL_ACTIONS,
    ADAPTER_CONFIG,
    DISPLAY_MODE,
    RESET_CLUSTER_CONFIRM,
    CLUSTER_NAV_OFF,
    CLOSE_APP_CONFIRM,
    RESET_BOX_CONFIRM,
    LANGUAGE,
    NIGHT_MODE,
    UPDATE,
    ABOUT,
    ;

    /** Where a dismiss (Cancel / scrim tap / back) lands. */
    val parent: DashboardModal
        get() =
            when (this) {
                NONE, ADAPTER_ACTIONS, APP_CONTROL_ACTIONS -> NONE
                ADAPTER_CONFIG -> ADAPTER_ACTIONS
                DISPLAY_MODE, RESET_CLUSTER_CONFIRM, CLUSTER_NAV_OFF, CLOSE_APP_CONFIRM, RESET_BOX_CONFIRM,
                LANGUAGE, NIGHT_MODE, UPDATE, ABOUT,
                -> APP_CONTROL_ACTIONS
            }
}

/**
 * Visual severity class for [ControlButton]. Drives container/content colors only — does not
 * affect behavior or confirmation flow (callers still own any "are you sure?" dialogs).
 */
internal enum class ButtonSeverity {
    WARNING, // Warning action (tertiary/amber)
    DESTRUCTIVE, // Destructive action (error/red)
}

/**
 * Compact action popup: titled surface holding the exact button set the former inline card
 * held. Width tracks the window (60%, clamped) like the existing configuration dialogs so
 * all modals in the app share one footprint; content scrolls if a short panel can't fit it.
 */
@Composable
internal fun ActionDialog(
    title: String,
    icon: ImageVector,
    onDismiss: () -> Unit,
    /** Optional control at the end of the title row. */
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val windowInfo = LocalWindowInfo.current
    val density = LocalDensity.current
    val containerWidthDp = with(density) { windowInfo.containerSize.width.toDp() }
    val dialogMaxWidth = (containerWidthDp * 0.6f).coerceIn(280.dp, 480.dp)

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier.widthIn(max = dialogMaxWidth).fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = colorScheme.primary,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    trailing?.invoke()
                }
                Spacer(modifier = Modifier.height(12.dp))
                content()
            }
        }
    }
}

/**
 * "Box Configuration" popup — the former inline card's content, verbatim:
 * Configure / Disconnect Phone / Disconnect Adapter.
 */
@Composable
internal fun AdapterActionsDialog(
    session: SessionSnapshot,
    isProcessing: Boolean,
    onConfigure: () -> Unit,
    onDisconnectPhone: () -> Unit,
    onDisconnectAdapter: () -> Unit,
    onDismiss: () -> Unit,
) {
    ActionDialog(
        title = stringResource(R.string.main_box_configuration),
        icon = Icons.Rounded.Router,
        onDismiss = onDismiss,
    ) {
        PrimaryActionButton(
            label = stringResource(R.string.main_configure),
            icon = Icons.Rounded.Settings,
            contentDescription = stringResource(R.string.main_configure_box),
            onClick = onConfigure,
        )
        Spacer(modifier = Modifier.height(DashboardDimens.DialogGap))
        ButtonPair(
            first = { m ->
                ControlButton(
                    label = stringResource(R.string.main_disconnect_phone),
                    icon = Icons.Rounded.PhoneDisabled,
                    severity = ButtonSeverity.WARNING,
                    enabled = session.isAdapterConnected && !isProcessing,
                    isProcessing = isProcessing,
                    onClick = onDisconnectPhone,
                    modifier = m,
                )
            },
            second = { m ->
                ControlButton(
                    label = stringResource(R.string.main_disconnect_box),
                    icon = Icons.Rounded.PowerOff,
                    severity = ButtonSeverity.DESTRUCTIVE,
                    enabled = session.isAdapterConnected && !isProcessing,
                    isProcessing = isProcessing,
                    onClick = onDisconnectAdapter,
                    modifier = m,
                )
            },
        )
    }
}

/** Two popup buttons side by side when their labels fit, stacked on narrow (portrait) panels. */
@Composable
private fun ButtonPair(
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (maxWidth >= 400.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DashboardDimens.DialogGap),
            ) {
                first(Modifier.weight(1f))
                second(Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(DashboardDimens.DialogGap)) {
                first(Modifier)
                second(Modifier)
            }
        }
    }
}

/**
 * "App Control" popup: Display Mode / Reset Decoder / Reset Cluster / Close App.
 * (Reset Connection moved out to the dashboard as "Reset Box"; Close App moved in, and its
 * confirmation dialog steps back here on Cancel — see [DashboardModal.parent].)
 *
 * KNOWN UX LIMITATION (carried over): `isProcessing` is one shared flag. Nothing in this popup
 * raises it any more — only the dashboard's Reset Box does, on its in-manager restart fallback —
 * but every button here still gates on it, so while that reset runs they all show the spinner
 * and disable. Per-action flags would fix it; out of scope here.
 */
@Composable
internal fun AppControlActionsDialog(
    currentDisplayMode: DisplayMode,
    currentLanguage: AppLanguage,
    currentNight: NightSettings,
    updateAvailable: Boolean,
    autoStart: Boolean,
    onAutoStart: (Boolean) -> Unit,
    isProcessing: Boolean,
    onAbout: () -> Unit,
    onUpdate: () -> Unit,
    onDisplayMode: () -> Unit,
    onLanguage: () -> Unit,
    onNightMode: () -> Unit,
    onResetDecoder: () -> Unit,
    onResetCluster: () -> Unit,
    onResetBox: () -> Unit,
    onCloseApp: () -> Unit,
    onDismiss: () -> Unit,
) {
    ActionDialog(
        title = stringResource(R.string.main_app_control),
        icon = Icons.Rounded.Tune,
        onDismiss = onDismiss,
        trailing = {
            TextButton(onClick = onAbout, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(text = stringResource(R.string.about_title), style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.width(8.dp))
                Icon(Icons.Rounded.Info, contentDescription = null, modifier = Modifier.size(24.dp))
            }
        },
    ) {
        AutoStartRow(checked = autoStart, onChange = onAutoStart)
        Spacer(modifier = Modifier.height(DashboardDimens.DialogGap))
        ButtonPair(
            first = { m ->
                PrimaryActionButton(
                    label = stringResource(R.string.main_display_mode),
                    icon =
                        when (currentDisplayMode) {
                            DisplayMode.SYSTEM_UI_VISIBLE -> Icons.Rounded.FullscreenExit
                            DisplayMode.STATUS_BAR_HIDDEN -> Icons.Rounded.Layers
                            DisplayMode.NAV_BAR_HIDDEN -> Icons.Rounded.WebAsset
                            DisplayMode.FULLSCREEN_IMMERSIVE -> Icons.Rounded.Fullscreen
                        },
                    contentDescription = stringResource(R.string.main_configure_display_mode),
                    onClick = onDisplayMode,
                    modifier = m,
                )
            },
            second = { m ->
                PrimaryActionButton(
                    label = currentLanguage.nativeName,
                    icon = Icons.Rounded.Language,
                    contentDescription = stringResource(R.string.language_title),
                    onClick = onLanguage,
                    modifier = m,
                )
            },
        )
        Spacer(modifier = Modifier.height(DashboardDimens.DialogGap))
        ButtonPair(
            first = { m ->
                PrimaryActionButton(
                    label =
                        if (currentNight.type == NightModeType.SCHEDULE) {
                            currentNight.scheduleText()
                        } else {
                            stringResource(currentNight.type.labelRes)
                        },
                    icon = Icons.Rounded.DarkMode,
                    contentDescription = stringResource(R.string.night_title),
                    onClick = onNightMode,
                    modifier = m,
                )
            },
            second = { m ->
                PrimaryActionButton(
                    label = stringResource(if (updateAvailable) R.string.update_available else R.string.update_check),
                    icon = Icons.Rounded.SystemUpdate,
                    contentDescription = stringResource(R.string.update_title),
                    onClick = onUpdate,
                    modifier = m,
                )
            },
        )
        Spacer(modifier = Modifier.height(DashboardDimens.DialogGap))
        ButtonPair(
            first = { m ->
                ControlButton(
                    label = stringResource(R.string.main_reset_decoder),
                    icon = Icons.Rounded.VideoSettings,
                    severity = ButtonSeverity.WARNING,
                    enabled = !isProcessing,
                    isProcessing = isProcessing,
                    onClick = onResetDecoder,
                    modifier = m,
                )
            },
            second = { m ->
                ControlButton(
                    label = stringResource(R.string.main_reset_cluster),
                    icon = Icons.Rounded.Speed,
                    severity = ButtonSeverity.WARNING,
                    enabled = !isProcessing,
                    isProcessing = isProcessing,
                    onClick = onResetCluster,
                    modifier = m,
                )
            },
        )
        Spacer(modifier = Modifier.height(DashboardDimens.DialogGap))
        // Both destructive, both confirmed by the caller.
        ButtonPair(
            first = { m ->
                ControlButton(
                    label = stringResource(R.string.main_reset_box),
                    icon = Icons.Rounded.Usb,
                    severity = ButtonSeverity.DESTRUCTIVE,
                    enabled = !isProcessing,
                    isProcessing = isProcessing,
                    onClick = onResetBox,
                    modifier = m,
                )
            },
            second = { m ->
                ControlButton(
                    label = stringResource(R.string.main_close_app),
                    icon = Icons.Rounded.Close,
                    severity = ButtonSeverity.DESTRUCTIVE,
                    enabled = !isProcessing,
                    isProcessing = isProcessing,
                    onClick = onCloseApp,
                    modifier = m,
                )
            },
        )
    }
}

/** "Open automatically" switch; the whole row is the touch target. */
@Composable
private fun AutoStartRow(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        checked = checked,
        onCheckedChange = onChange,
        modifier = Modifier.fillMaxWidth().heightIn(min = DashboardDimens.DialogButtonHeight),
        shape = CarButtonStyle.shape,
        color = colorScheme.surfaceContainerHighest,
        contentColor = colorScheme.onSurface,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.PowerSettingsNew,
                contentDescription = null,
                tint = colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = stringResource(R.string.autostart_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    text = stringResource(if (checked) R.string.autostart_on_hint else R.string.autostart_off_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Switch(checked = checked, onCheckedChange = null)
        }
    }
}

/** Neutral (tonal) full-width action; the "opens the next dialog" entry in each popup. */
@Composable
internal fun PrimaryActionButton(
    label: String,
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = DashboardDimens.DialogButtonHeight),
        shape = CarButtonStyle.shape,
        colors = CarButtonStyle.neutral(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Material 3 action button for the control popups. Swaps its leading icon for a
 * [LoadingSpinner] while [isProcessing] is true, with a fade+scale transition.
 *
 * All buttons share the neutral container; [severity] only colors the icon (coral or amber), so a
 * popup is not a wall of colored blocks. Fills the available width and
 * uses [DashboardDimens.DialogButtonHeight] as a MINIMUM (not a fixed height) so a label that
 * has to wrap on a narrow panel grows the button instead of clipping.
 *
 * Caller contract:
 *   - [enabled] should already factor in any app-level gating (connection state, etc.);
 *     the `enabled && !isProcessing` below is belt-and-suspenders for callers that forget.
 *   - [isProcessing] controls only the visual swap — the caller owns the flag's lifecycle.
 */
@Suppress("LongMethod", "LongParameterList")
@Composable
internal fun ControlButton(
    label: String,
    icon: ImageVector,
    severity: ButtonSeverity,
    enabled: Boolean,
    isProcessing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val accent =
        when (severity) {
            ButtonSeverity.DESTRUCTIVE -> colorScheme.error
            ButtonSeverity.WARNING -> colorScheme.tertiary
        }
    val content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        AnimatedContent(
            targetState = isProcessing,
            transitionSpec = { (fadeIn() + scaleIn()).togetherWith(fadeOut() + scaleOut()) },
            label = "iconTransition",
        ) { processing ->
            if (processing) {
                LoadingSpinner(size = 24.dp, color = accent)
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (enabled) accent else LocalContentColor.current,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
    Button(
        onClick = onClick,
        enabled = enabled && !isProcessing,
        modifier = modifier.fillMaxWidth().heightIn(min = DashboardDimens.DialogButtonHeight),
        shape = CarButtonStyle.shape,
        colors = CarButtonStyle.neutral(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        content = content,
    )
}
