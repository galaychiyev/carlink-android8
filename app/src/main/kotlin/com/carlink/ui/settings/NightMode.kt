package com.carlink.ui.settings

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.carlink.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Calendar

/** How the day/night signal sent to CarPlay / Android Auto is chosen. */
enum class NightModeType(
    @StringRes val labelRes: Int,
) {
    /** Follow the head unit's own day/night setting. */
    AUTO(R.string.night_auto),
    DAY(R.string.night_day),
    NIGHT(R.string.night_night),

    /** Night between [NightSettings.startHour] and [NightSettings.endHour]. */
    SCHEDULE(R.string.night_schedule),
}

data class NightSettings(
    val type: NightModeType = NightModeType.AUTO,
    val startHour: Int = 19,
    val endHour: Int = 7,
) {
    /** Whether it is night now; [systemNight] is the head unit's own value (used by AUTO). */
    fun isNight(
        systemNight: Boolean,
        hour: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
    ): Boolean =
        when (type) {
            NightModeType.AUTO -> systemNight
            NightModeType.DAY -> false
            NightModeType.NIGHT -> true
            NightModeType.SCHEDULE ->
                if (startHour == endHour) {
                    false
                } else if (startHour < endHour) {
                    hour in startHour until endHour
                } else {
                    hour >= startHour || hour < endHour
                }
        }

    fun scheduleText(): String = "%02d:00–%02d:00".format(startHour, endHour)
}

/** Saved night-mode choice (SharedPreferences), exposed as a StateFlow like [LanguagePreference]. */
object NightModePreference {
    private const val PREFS_NAME = "carlink_night_mode"
    private const val KEY_TYPE = "type"
    private const val KEY_START = "start_hour"
    private const val KEY_END = "end_hour"

    private val state = MutableStateFlow(NightSettings())

    @Volatile private var loaded = false

    fun flow(context: Context): StateFlow<NightSettings> {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    val defaults = NightSettings()
                    state.value =
                        NightSettings(
                            type =
                                NightModeType.entries.firstOrNull { it.name == prefs.getString(KEY_TYPE, null) }
                                    ?: defaults.type,
                            startHour = prefs.getInt(KEY_START, defaults.startHour).coerceIn(0, 23),
                            endHour = prefs.getInt(KEY_END, defaults.endHour).coerceIn(0, 23),
                        )
                    loaded = true
                }
            }
        }
        return state.asStateFlow()
    }

    fun set(
        context: Context,
        settings: NightSettings,
    ) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TYPE, settings.type.name)
            .putInt(KEY_START, settings.startHour)
            .putInt(KEY_END, settings.endHour)
            .apply()
        loaded = true
        state.value = settings
    }
}

/** Night-mode picker: Auto / Always day / Always night / By time (with hour steppers). */
@Composable
internal fun NightModeDialog(
    current: NightSettings,
    onChange: (NightSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    ActionDialog(
        title = stringResource(R.string.night_title),
        icon = Icons.Rounded.DarkMode,
        onDismiss = onDismiss,
    ) {
        // Two options per row so the dialog (plus the schedule steppers) fits a 600 px screen.
        NightModeType.entries.chunked(2).forEachIndexed { rowIndex, rowTypes ->
            if (rowIndex > 0) Spacer(modifier = Modifier.height(DashboardDimens.DialogGap))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DashboardDimens.DialogGap),
            ) {
                rowTypes.forEach { type ->
                    val selected = type == current.type
                    val modifier = Modifier.weight(1f).heightIn(min = DashboardDimens.DialogButtonHeight)
                    val padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    val onClick = { onChange(current.copy(type = type)) }
                    val content: @Composable () -> Unit = {
                        if (selected) {
                            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(24.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(text = stringResource(type.labelRes), style = MaterialTheme.typography.titleMedium, maxLines = 2)
                    }
                    if (selected) {
                        Button(shape = CarButtonStyle.shape, colors = CarButtonStyle.primary(), onClick = onClick, modifier = modifier, contentPadding = padding) { content() }
                    } else {
                        Button(shape = CarButtonStyle.shape, colors = CarButtonStyle.neutral(), onClick = onClick, modifier = modifier, contentPadding = padding) { content() }
                    }
                }
            }
        }
        if (current.type == NightModeType.SCHEDULE) {
            Spacer(modifier = Modifier.height(DashboardDimens.DialogGap))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HourStepper(
                    label = stringResource(R.string.night_from),
                    hour = current.startHour,
                    onHour = { onChange(current.copy(startHour = it)) },
                )
                HourStepper(
                    label = stringResource(R.string.night_to),
                    hour = current.endHour,
                    onHour = { onChange(current.copy(endHour = it)) },
                )
            }
        }
    }
}

@Composable
private fun HourStepper(
    label: String,
    hour: Int,
    onHour: (Int) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text = label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.width(8.dp))
        FilledTonalIconButton(onClick = { onHour((hour + 23) % 24) }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.Remove, contentDescription = null)
        }
        Text(
            text = "%02d:00".format(hour),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 10.dp),
        )
        FilledTonalIconButton(onClick = { onHour((hour + 1) % 24) }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.Add, contentDescription = null)
        }
    }
}
