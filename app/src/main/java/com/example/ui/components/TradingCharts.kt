package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.Candle
import com.example.domain.TechnicalSnapshot
import com.example.ui.theme.CobaltBlue
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.GraphiteSurface
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.MonoTextStyles
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SlateCard
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber
import kotlin.math.max

@Composable
fun SimulationSafetyStrip(
    text: String,
    isEmergencyStop: Boolean,
    modifier: Modifier = Modifier
) {
    val bg = if (isEmergencyStop) LossCrimson.copy(alpha = 0.2f) else SlateCard
    val border = if (isEmergencyStop) LossCrimson else HairlineBorder
    val fg = if (isEmergencyStop) LossCrimson else ElectricCyan
    Surface(
        color = bg,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, border, RoundedCornerShape(8.dp))
    ) {
        Text(
            text = if (isEmergencyStop) "EMERGENCY STOP ACTIVE • All Automated Paper Orders Halted" else text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@Composable
fun StatusPill(
    label: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(accentColor.copy(alpha = 0.14f))
            .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = accentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun MetricTile(
    title: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    Surface(
        color = GraphiteSurface,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.border(1.dp, HairlineBorder, RoundedCornerShape(14.dp))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MonoTextStyles.DataValue,
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MonoTextStyles.Caption,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun CandlestickTerminalChart(
    candles: List<Candle>,
    technicals: TechnicalSnapshot?,
    pipPrecision: Int,
    modifier: Modifier = Modifier
) {
    if (candles.isEmpty()) return
    val displayCount = minOf(60, candles.size)
    val visibleCandles = candles.takeLast(displayCount)
    val ema20Visible = technicals?.ema20Series?.takeLast(displayCount).orEmpty()
    val ema50Visible = technicals?.ema50Series?.takeLast(displayCount).orEmpty()
    val bbUpperVisible = technicals?.upperBandSeries?.takeLast(displayCount).orEmpty()
    val bbLowerVisible = technicals?.lowerBandSeries?.takeLast(displayCount).orEmpty()

    var selectedIdx by remember(candles.size) { mutableStateOf<Int?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(GraphiteSurface)
            .border(1.dp, HairlineBorder, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val inspected = selectedIdx?.let { visibleCandles.getOrNull(it) } ?: visibleCandles.last()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val fmt = "%.${pipPrecision}f"
            Text(
                text = "O ${fmt.format(inspected.open)}  H ${fmt.format(inspected.high)}  L ${fmt.format(inspected.low)}  C ${fmt.format(inspected.close)}",
                style = MonoTextStyles.Caption,
                color = ElectricCyan,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("EMA20", style = MonoTextStyles.Caption, color = ElectricCyan)
                Text("EMA50", style = MonoTextStyles.Caption, color = WarningAmber)
                Text("BB", style = MonoTextStyles.Caption, color = CobaltBlue)
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .pointerInput(visibleCandles.size) {
                    detectTapGestures { offset ->
                        val step = size.width.toFloat() / max(1, visibleCandles.size)
                        val idx = (offset.x / step).toInt().coerceIn(0, visibleCandles.lastIndex)
                        selectedIdx = if (selectedIdx == idx) null else idx
                    }
                }
        ) {
            val w = size.width
            val h = size.height
            val allHighs = visibleCandles.map { it.high } + bbUpperVisible
            val allLows = visibleCandles.map { it.low } + bbLowerVisible
            val maxPrice = allHighs.maxOrNull() ?: 1.0
            val minPrice = allLows.minOrNull() ?: 0.0
            val range = max(maxPrice - minPrice, maxPrice * 0.0005)

            fun yFor(price: Double): Float =
                (h - ((price - minPrice) / range).toFloat() * (h * 0.9f) - h * 0.05f)

            // Subtle horizontal grid
            val gridDash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
            for (g in 1..3) {
                val gy = h * (g / 4f)
                drawLine(
                    color = HairlineBorder.copy(alpha = 0.6f),
                    start = Offset(0f, gy),
                    end = Offset(w, gy),
                    strokeWidth = 1f,
                    pathEffect = gridDash
                )
            }

            // Support & Resistance overlays
            technicals?.supportResistance?.supports?.firstOrNull()?.let { sup ->
                if (sup in minPrice..maxPrice) {
                    val sy = yFor(sup)
                    drawLine(
                        color = ProfitEmerald.copy(alpha = 0.5f),
                        start = Offset(0f, sy),
                        end = Offset(w, sy),
                        strokeWidth = 1.5f,
                        pathEffect = gridDash
                    )
                }
            }
            technicals?.supportResistance?.resistances?.firstOrNull()?.let { res ->
                if (res in minPrice..maxPrice) {
                    val ry = yFor(res)
                    drawLine(
                        color = LossCrimson.copy(alpha = 0.5f),
                        start = Offset(0f, ry),
                        end = Offset(w, ry),
                        strokeWidth = 1.5f,
                        pathEffect = gridDash
                    )
                }
            }

            val stepX = w / visibleCandles.size.toFloat()
            val bodyWidth = (stepX * 0.58f).coerceAtLeast(2.5f)

            fun drawSeries(values: List<Double>, color: Color, strokeWidth: Float) {
                if (values.size != visibleCandles.size) return
                val path = Path()
                values.forEachIndexed { idx, v ->
                    val cx = idx * stepX + stepX / 2f
                    val cy = yFor(v)
                    if (idx == 0) path.moveTo(cx, cy) else path.lineTo(cx, cy)
                }
                drawPath(path = path, color = color, style = Stroke(width = strokeWidth, cap = StrokeCap.Round))
            }

            drawSeries(bbUpperVisible, CobaltBlue.copy(alpha = 0.45f), 1.5f)
            drawSeries(bbLowerVisible, CobaltBlue.copy(alpha = 0.45f), 1.5f)

            visibleCandles.forEachIndexed { idx, c ->
                val cx = idx * stepX + stepX / 2f
                val isBull = c.close >= c.open
                val candleColor = if (isBull) ProfitEmerald else LossCrimson
                val highY = yFor(c.high)
                val lowY = yFor(c.low)
                val openY = yFor(c.open)
                val closeY = yFor(c.close)

                drawLine(
                    color = candleColor,
                    start = Offset(cx, highY),
                    end = Offset(cx, lowY),
                    strokeWidth = 1.6f
                )

                val topY = minOf(openY, closeY)
                val botY = maxOf(openY, closeY)
                val rectH = max(2f, botY - topY)
                drawRect(
                    color = candleColor,
                    topLeft = Offset(cx - bodyWidth / 2f, topY),
                    size = Size(bodyWidth, rectH)
                )
            }

            drawSeries(ema20Visible, ElectricCyan, 2.2f)
            drawSeries(ema50Visible, WarningAmber, 2.0f)

            // Crosshair for tapped candle
            selectedIdx?.let { idx ->
                val cx = idx * stepX + stepX / 2f
                drawLine(
                    color = Color.White.copy(alpha = 0.55f),
                    start = Offset(cx, 0f),
                    end = Offset(cx, h),
                    strokeWidth = 1.2f,
                    pathEffect = gridDash
                )
            }
        }
    }
}

@Composable
fun EquityCurveChart(
    points: List<Double>,
    modifier: Modifier = Modifier
) {
    if (points.size < 2) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(110.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(SlateCard)
                .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Execute or close simulated trades to build your equity curve",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        }
        return
    }

    val isPositive = points.last() >= points.first()
    val strokeColor = if (isPositive) ProfitEmerald else LossCrimson

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(120.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(SlateCard)
            .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
            .padding(10.dp)
    ) {
        val minVal = points.minOrNull() ?: 0.0
        val maxVal = points.maxOrNull() ?: 1.0
        val range = max(maxVal - minVal, 1.0)
        val stepX = size.width / (points.size - 1).toFloat()

        val linePath = Path()
        val fillPath = Path()
        points.forEachIndexed { idx, value ->
            val x = idx * stepX
            val y = size.height - ((value - minVal) / range).toFloat() * (size.height * 0.85f) - size.height * 0.075f
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, size.height)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(size.width, size.height)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                listOf(strokeColor.copy(alpha = 0.28f), Color.Transparent)
            )
        )
        drawPath(
            path = linePath,
            color = strokeColor,
            style = Stroke(width = 3f, cap = StrokeCap.Round)
        )
    }
}
