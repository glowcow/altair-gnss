package dev.glowcow.altairgnss.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.glowcow.altairgnss.R
import dev.glowcow.altairgnss.ui.theme.AltairTheme
import java.util.Locale

/** Shown in place of a value the receiver has not supplied. */
const val NO_VALUE = "—"

/** Digits of equal width, so a changing number does not shift its neighbours. */
@Composable
fun tabular(): TextStyle = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")

fun Float.decimals(digits: Int): String = String.format(Locale.getDefault(), "%.${digits}f", this)

fun Double.decimals(digits: Int): String = String.format(Locale.getDefault(), "%.${digits}f", this)

/** A number with its sign, except for what rounds to zero: "-0" reads as a fault. */
fun signed(value: Double, digits: Int): String {
    val text = String.format(Locale.getDefault(), "%+.${digits}f", value)
    return if (text.none { it in '1'..'9' }) text.drop(1) else text
}

fun signed(value: Float, digits: Int): String = signed(value.toDouble(), digits)

/** The eight compass points in the user's language, north first, clockwise. */
@Composable
fun compassPoints(): List<String> {
    val (north, east, south, west) = listOf(R.string.sky_north, R.string.sky_east, R.string.sky_south, R.string.sky_west).map { stringResource(it) }
    return listOf(north, north + east, east, south + east, south, south + west, west, north + west)
}

/** A span of time as hours, minutes and seconds. */
fun clock(ms: Long): String = (ms / 1000).let { String.format(Locale.ROOT, "%d:%02d:%02d", it / 3600, it / 60 % 60, it % 60) }

/** The heading of a part of a page; it stands midway between the blocks round it. */
@Composable
fun SectionHeading(text: String) {
    Text(text, Modifier.padding(start = 4.dp), color = AltairTheme.colors.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
}

/** Labelled values in two columns inside a [Group]. */
@Composable
fun StatGrid(stats: List<Pair<String, String>>) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        for (row in stats.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for ((label, value) in row) Stat(label, value, Modifier.weight(1f))
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** A figure under its caption; [onGlass] the caption takes the text colour, as all text on glass does. */
@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier, onGlass: Boolean = false) {
    val colors = AltairTheme.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = if (onGlass) colors.text else colors.muted, fontSize = 12.sp, maxLines = 1)
        Text(value, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, style = tabular(), maxLines = 1)
    }
}

/** A word of warning in a pill, the orange of a weak signal in either theme; no taller than a page title. A tap explains it. */
@Composable
fun Alert(text: String, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(16.dp)).background(AltairTheme.colors.bright(ALERT_ORANGE)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 5.dp)) {
        Text(text, color = ALERT_INK, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

private val ALERT_ORANGE = Color(0xFFF2913D)
private val ALERT_INK = Color(0xFF1A1A18)

/**
 * A toggle in a row of filters; it lies on the ground of a grouped page, so it takes the colour of a block.
 * A chip of a kind with a [colour] is filled with it while on, and keeps a dot of it while off.
 */
@Composable
fun Chip(text: String, selected: Boolean, colour: Color? = null, onClick: () -> Unit) {
    val colors = AltairTheme.colors
    Row(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) colour ?: colors.accent else colors.group)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (colour != null && !selected) Box(Modifier.size(8.dp).clip(CircleShape).background(colour))
        Text(
            text,
            color = when {
                !selected -> if (colour != null) colors.muted else colors.text
                colour != null -> KindColors.ink(colour)
                else -> colors.onAccent
            },
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
