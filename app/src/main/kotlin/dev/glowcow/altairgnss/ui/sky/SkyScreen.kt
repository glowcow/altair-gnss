package dev.glowcow.altairgnss.ui.sky

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.glowcow.altairgnss.R
import dev.glowcow.altairgnss.container
import dev.glowcow.altairgnss.gnss.Signal
import dev.glowcow.altairgnss.ui.components.DetailScreen
import dev.glowcow.altairgnss.ui.components.Group
import dev.glowcow.altairgnss.ui.components.NO_VALUE
import dev.glowcow.altairgnss.ui.components.SignalLegend
import dev.glowcow.altairgnss.ui.components.Stat
import dev.glowcow.altairgnss.ui.components.animatedTurn
import dev.glowcow.altairgnss.ui.components.decimals
import dev.glowcow.altairgnss.ui.components.rememberScreenHeading
import dev.glowcow.altairgnss.ui.components.signalColor
import dev.glowcow.altairgnss.ui.theme.AltairTheme
import dev.glowcow.altairgnss.ui.theme.AppFont
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun SkyScreen(onBack: () -> Unit) = DetailScreen(stringResource(R.string.tab_sky), onBack) {
    val state by LocalContext.current.container.gnss.state.collectAsStateWithLifecycle()
    // A satellite heard on two carriers is one dot; it is in the fix if any of its signals is.
    val satellites = state.signals
        .groupBy { it.constellation to it.svid }
        .map { (_, signals) -> signals.maxBy { it.cn0DbHz }.copy(usedInFix = signals.any { it.usedInFix }) }
    val used = satellites.filter { it.usedInFix }
    // The plot turns with the phone, so its north stays over the real one.
    val turn = animatedTurn(rememberScreenHeading().degrees)

    Group {
        SkyPlot(satellites, turn, Modifier.fillMaxWidth().aspectRatio(1f).padding(14.dp))
        SignalLegend(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp))
    }
    Group {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Stat(stringResource(R.string.sky_in_view), satellites.size.toString(), Modifier.weight(1f))
            Stat(stringResource(R.string.sky_in_fix), used.size.toString(), Modifier.weight(1f))
            Stat(
                stringResource(R.string.sky_average),
                if (used.isEmpty()) NO_VALUE else stringResource(R.string.unit_dbhz, used.map { it.cn0DbHz }.average().decimals(1)),
                Modifier.weight(1.4f),
            )
        }
    }
}

/**
 * The sky from above: the zenith in the centre, the horizon on the rim. [turn] is where the top of
 * the screen points; labels stay upright and do not overlap. A dot is filled when in the fix.
 */
@Composable
private fun SkyPlot(satellites: List<Signal>, turn: Float, modifier: Modifier = Modifier) {
    val colors = AltairTheme.colors
    val measurer = rememberTextMeasurer()
    val cardinals = listOf(R.string.sky_north, R.string.sky_east, R.string.sky_south, R.string.sky_west).map { stringResource(it) }
    val cardinalStyle = TextStyle(color = colors.muted, fontSize = 12.sp, fontFamily = AppFont, fontWeight = FontWeight.SemiBold)
    val labelStyle = TextStyle(color = colors.text, fontSize = 10.sp, fontFamily = AppFont)

    Canvas(modifier) {
        val centre = Offset(size.width / 2, size.height / 2)
        val rim = size.minDimension / 2 - 14.dp.toPx()
        fun at(elevation: Float, azimuth: Float): Offset {
            val distance = rim * (90f - elevation.coerceIn(0f, 90f)) / 90f
            val angle = Math.toRadians((azimuth - turn).toDouble())
            return Offset(centre.x + distance * sin(angle).toFloat(), centre.y - distance * cos(angle).toFloat())
        }

        for (elevation in listOf(0f, 30f, 60f)) drawCircle(colors.line, rim * (90f - elevation) / 90f, centre, style = Stroke(1.dp.toPx()))
        drawLine(colors.line, at(0f, 0f), at(0f, 180f), 1.dp.toPx())
        drawLine(colors.line, at(0f, 90f), at(0f, 270f), 1.dp.toPx())
        cardinals.forEachIndexed { i, text ->
            val layout = measurer.measure(text, cardinalStyle)
            val angle = Math.toRadians(i * 90.0 - turn)
            val spot = Offset(centre.x + (rim + 9.dp.toPx()) * sin(angle).toFloat(), centre.y - (rim + 9.dp.toPx()) * cos(angle).toFloat())
            drawText(layout, topLeft = Offset(spot.x - layout.size.width / 2, spot.y - layout.size.height / 2))
        }

        val dot = 5.dp.toPx()
        // A satellite the receiver cannot place has no spot in the sky.
        val placed = satellites.filter { it.hasPosition }.map { it to at(it.elevation, it.azimuth) }
        for ((satellite, spot) in placed) {
            // Expected but not heard: no level to colour it with.
            val color = if (satellite.isHeard) colors.bright(signalColor(satellite.cn0DbHz)) else colors.muted
            if (satellite.usedInFix) drawCircle(color, dot, spot) else drawCircle(color, dot - 0.75.dp.toPx(), spot, style = Stroke(1.5.dp.toPx()))
        }
        // A label goes under its dot, or over it or beside it where that is free, and is left out
        // where nothing is; satellites of the fix and stronger ones choose first.
        val taken = placed.map { (_, spot) -> Rect(spot, dot) }.toMutableList()
        val gap = dot + 1.dp.toPx()
        for ((satellite, dotAt) in placed.sortedByDescending { (satellite, _) -> satellite.cn0DbHz + if (satellite.usedInFix) 100f else 0f }) {
            val layout = measurer.measure(satellite.label, labelStyle)
            val (w, h) = layout.size.width.toFloat() to layout.size.height.toFloat()
            val spot = listOf(
                Offset(dotAt.x - w / 2, dotAt.y + gap),
                Offset(dotAt.x - w / 2, dotAt.y - gap - h),
                Offset(dotAt.x + gap, dotAt.y - h / 2),
                Offset(dotAt.x - gap - w, dotAt.y - h / 2),
            ).map { Rect(it, Size(w, h)) }.firstOrNull { free -> taken.none { it.overlaps(free) } } ?: continue
            taken += spot
            drawText(layout, topLeft = spot.topLeft)
        }
    }
}
