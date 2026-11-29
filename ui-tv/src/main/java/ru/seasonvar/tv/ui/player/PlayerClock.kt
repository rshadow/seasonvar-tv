package ru.seasonvar.tv.ui.player

import ru.seasonvar.core.R as SharedR

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import ru.seasonvar.tv.ui.theme.SeasonvarTheme

@Composable
internal fun PlayerClock(position: PlayerClockPosition, modifier: Modifier = Modifier) {
    if (position == PlayerClockPosition.OFF) return
    val context = LocalContext.current
    val clock = remember(context) { observePlayerClock(context) }
    val time by clock.collectAsStateWithLifecycle(initialValue = currentPlayerClock())
    val d = SeasonvarTheme.dimensions
    val description = stringResource(SharedR.string.player_clock_accessibility, time)
    Text(time, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onBackground, maxLines = 1,
            modifier = modifier.background(SeasonvarTheme.playerAppearance.clockBackground, RoundedCornerShape(d.buttonCornerRadius))
                .padding(horizontal = d.spacingSmall, vertical = d.playerClockPaddingVertical)
                .semantics { contentDescription = description })
}
