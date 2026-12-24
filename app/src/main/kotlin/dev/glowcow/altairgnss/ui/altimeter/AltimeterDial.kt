package dev.glowcow.altairgnss.ui.altimeter

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.glowcow.altairgnss.R
import dev.glowcow.altairgnss.altimeter.Barometry
import dev.glowcow.altairgnss.data.LengthUnit
import dev.glowcow.altairgnss.ui.components.LocalUnits
import dev.glowcow.altairgnss.ui.components.NO_VALUE
import dev.glowcow.altairgnss.ui.components.lengthText
import dev.glowcow.altairgnss.ui.theme.AltairTheme
import dev.glowcow.altairgnss.ui.theme.AppFont
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * An aircraft-style altimeter: the hand goes round once per 100 m, so a figure is tens of metres
 * and a small mark is 2 m; in feet, once per 1000 ft, a figure being hundreds of feet. The drum
 * counts whole metres or feet, the two windows show the pressure the barometer reads now. The
 * face is dark in any theme. [altitude] is in metres whatever the unit.
 */
@Composable
fun AltimeterDial(altitude: Double?, pressureHpa: Double?, modifier: Modifier = Modifier) {
    val accent = AltairTheme.colors.accent
    val measurer = rememberTextMeasurer()
    // The hand glides between readings; after a jump, such as a calibration, it runs round to the new one.
    val unit = LocalUnits.current.length
    val turn = if (unit == LengthUnit.METRES) TURN_METRES else TURN_FEET
    val shown by animateFloatAsState(altitude?.let { (it * unit.perMetre).toFloat() } ?: 0f, spring(Spring.DampingRatioNoBouncy, Spring.StiffnessLow), label = "altitude")
    val labels = listOf(
        R.string.dial_altitude,
        if (unit == LengthUnit.METRES) R.string.dial_metres else R.string.dial_feet,
        R.string.dial_mbar,
        R.string.dial_mmhg,
        if (unit == LengthUnit.METRES) R.string.dial_scale else R.string.dial_scale_feet,
    ).map { stringResource(it) }
    val description = stringResource(R.string.altimeter_description, altitude?.let { lengthText(it, 0) } ?: NO_VALUE)

    Canvas(modifier.fillMaxWidth().aspectRatio(1f).semantics { contentDescription = description }) {
        val radius = size.minDimension / 2
        fun style(scale: Float, weight: FontWeight = FontWeight.Bold, family: FontFamily = AppFont, color: Color = MARK) =
            TextStyle(color = color, fontSize = (radius * scale).toSp(), fontWeight = weight, fontFamily = family)

        drawCircle(BEZEL, radius)
        drawCircle(BEZEL_EDGE, radius * 0.965f, style = Stroke(1.5.dp.toPx()))
        drawCircle(FACE, radius * 0.93f)

        // Fifty marks to a turn; every fifth carries a figure.
        for (i in 0 until 50) {
            val ten = i % 5 == 0
            rotate(i * 7.2f) {
                drawLine(
                    MARK,
                    Offset(center.x, center.y - radius * 0.89f),
                    Offset(center.x, center.y - radius * (if (ten) 0.76f else 0.82f)),
                    (if (ten) 3.5f else 1.6f).dp.toPx(),
                    StrokeCap.Butt,
                )
            }
        }
        for (figure in 0..9) {
            val angle = Math.toRadians(figure * 36.0)
            centred(measurer, figure.toString(), style(0.16f), Offset(center.x + radius * 0.63f * sin(angle).toFloat(), center.y - radius * 0.63f * cos(angle).toFloat()))
        }

        centred(measurer, labels[0], style(0.105f), Offset(center.x - radius * 0.37f, center.y + radius * 0.02f))
        centred(measurer, labels[1], style(0.072f), Offset(center.x + radius * 0.37f, center.y + radius * 0.02f))

        // The drum: five figures, a minus taking the first place below sea level.
        val drum = Size(radius * 0.72f, radius * 0.2f)
        val drumAt = Offset(center.x - drum.width / 2, center.y - radius * 0.36f)
        drawRoundRect(WINDOW, drumAt, drum, CornerRadius(radius * 0.03f))
        drawRoundRect(WINDOW_EDGE, drumAt, drum, CornerRadius(radius * 0.03f), style = Stroke(1.dp.toPx()))
        val whole = shown.roundToInt()
        val figures = when {
            altitude == null -> "-----"
            whole < 0 -> "-" + String.format(Locale.ROOT, "%04d", abs(whole) % 10_000)
            else -> String.format(Locale.ROOT, "%05d", whole % 100_000)
        }
        val cell = drum.width / figures.length
        figures.forEachIndexed { i, figure ->
            if (i > 0) drawLine(WINDOW_EDGE, Offset(drumAt.x + cell * i, drumAt.y), Offset(drumAt.x + cell * i, drumAt.y + drum.height), 1.dp.toPx())
            centred(measurer, figure.toString(), style(0.16f, FontWeight.Medium, FontFamily.Monospace), Offset(drumAt.x + cell * (i + 0.5f), drumAt.y + drum.height / 2))
        }

        fun window(x: Float, label: String, value: String) {
            val box = Size(radius * 0.42f, radius * 0.17f)
            val at = Offset(center.x + x - box.width / 2, center.y + radius * 0.2f)
            drawRoundRect(accent, at, box, CornerRadius(radius * 0.035f), style = Stroke(1.5.dp.toPx()))
            // The label sits in a gap of the frame's top edge.
            val text = measurer.measure(label, style(0.07f, FontWeight.Medium, color = accent))
            drawRect(FACE, Offset(center.x + x - text.size.width / 2 - radius * 0.02f, at.y - radius * 0.02f), Size(text.size.width + radius * 0.04f, radius * 0.04f))
            drawText(text, topLeft = Offset(center.x + x - text.size.width / 2, at.y - text.size.height / 2))
            centred(measurer, value, style(0.085f, FontWeight.Medium, FontFamily.Monospace), Offset(center.x + x, at.y + box.height * 0.56f))
        }
        window(-radius * 0.3f, labels[2], pressureHpa?.let { String.format(Locale.ROOT, "%.1f", it) } ?: NO_VALUE)
        window(radius * 0.3f, labels[3], pressureHpa?.let { String.format(Locale.ROOT, "%.1f", it * Barometry.MMHG_PER_HPA) } ?: NO_VALUE)
        // What a figure of the scale is worth.
        centred(measurer, labels[4], style(0.068f, FontWeight.Medium), Offset(center.x, center.y + radius * 0.455f))

        // The hand: a long tapered pointer with a short tail, over a hub.
        rotate(shown.mod(turn) * 360f / turn) {
            drawPath(
                Path().apply {
                    moveTo(center.x, center.y - radius * 0.8f)
                    lineTo(center.x + radius * 0.028f, center.y)
                    lineTo(center.x + radius * 0.018f, center.y + radius * 0.14f)
                    lineTo(center.x - radius * 0.018f, center.y + radius * 0.14f)
                    lineTo(center.x - radius * 0.028f, center.y)
                    close()
                },
                MARK,
            )
        }
        drawCircle(HUB, radius * 0.055f)
        drawCircle(BEZEL_EDGE, radius * 0.055f, style = Stroke(1.dp.toPx()))
    }
}

private fun DrawScope.centred(measurer: TextMeasurer, text: String, style: TextStyle, at: Offset) {
    val layout = measurer.measure(text, style)
    drawText(layout, topLeft = Offset(at.x - layout.size.width / 2, at.y - layout.size.height / 2))
}

/** What one turn of the hand is worth, in metres and in feet. */
private const val TURN_METRES = 100f
private const val TURN_FEET = 1000f

private val BEZEL = Color(0xFF1D1D20)
private val BEZEL_EDGE = Color(0xFF45454B)
private val FACE = Color(0xFF09090A)
private val MARK = Color(0xFFF4F4F4)
private val WINDOW = Color(0xFF1A1A1D)
private val WINDOW_EDGE = Color(0xFF4A4A50)
private val HUB = Color(0xFF26262A)
