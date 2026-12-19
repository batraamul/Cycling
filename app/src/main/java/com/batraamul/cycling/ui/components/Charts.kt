package com.batraamul.cycling.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.batraamul.cycling.ui.theme.NumberStyle
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/*
 * Charts drawn directly on a Compose Canvas — no chart library, so nothing extra in the APK and every
 * chart follows the active theme's colours. Each chart animates once when its data appears (not
 * continuously, which would cost battery) and carries a text description for TalkBack.
 */

/** Plays 0 → 1 once per [key]; charts multiply heights/arcs by it for a short "grow" animation. */
@Composable
fun rememberGrow(key: Any?): Float {
    val a = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { a.animateTo(1f, tween(650)) }
    return a.value
}

private fun DrawScope.label(tm: TextMeasurer, text: String, at: Offset, color: Color, size: Float = 11f, bold: Boolean = false, align: Float = 0.5f) {
    val r = tm.measure(text, TextStyle(color = color, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal))
    drawText(r, topLeft = Offset(at.x - r.size.width * align, at.y - r.size.height / 2f))
}

// ----------------------------------------------------------------------------------------- rings

data class Ring(val progress: Float, val color: Color, val label: String, val value: String)

/**
 * Concentric activity rings (outer = first). Past 100 % the ring keeps going round in a darker shade,
 * so overachieving is visible.
 */
@Composable
fun ActivityRings(rings: List<Ring>, modifier: Modifier = Modifier, size: Dp = 168.dp, stroke: Dp = 16.dp, center: @Composable () -> Unit = {}) {
    val grow = rememberGrow(rings.map { it.progress })
    Row(modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = rings.joinToString { "${it.label} ${it.value}" } },
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(size)) {
                val s = stroke.toPx(); val gap = s * 0.28f
                rings.forEachIndexed { i, r ->
                    val inset = s / 2 + i * (s + gap)
                    val arc = Size(this.size.width - 2 * inset, this.size.height - 2 * inset)
                    if (arc.width <= 0) return@forEachIndexed
                    val tl = Offset(inset, inset)
                    drawArc(r.color.copy(alpha = 0.18f), -90f, 360f, false, tl, arc, style = Stroke(s))
                    val p = (r.progress * grow).coerceAtLeast(0f)
                    drawArc(Brush.sweepGradient(listOf(lerp(r.color, Color.White, 0.25f), r.color, r.color)), -90f, 360f * min(p, 1f), false, tl, arc,
                        style = Stroke(s, cap = StrokeCap.Round))
                    if (p > 1f) drawArc(lerp(r.color, Color.Black, 0.3f), -90f, 360f * min(p - 1f, 1f), false, tl, arc, style = Stroke(s, cap = StrokeCap.Round))
                }
            }
            center()
        }
        Spacer(Modifier.width(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rings.forEach { r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(r.color))
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(r.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(r.value, style = NumberStyle.copy(fontSize = 17.sp), color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}

// ----------------------------------------------------------------------------------------- bars

/**
 * Bars with an optional dashed goal line; bars that reach the goal get a star. [highlight] marks
 * today; other bars are slightly faded.
 */
@Composable
fun GoalBarChart(
    values: List<Double>, labels: List<String>, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary,
    goal: Double? = null, highlight: Int = -1, height: Dp = 170.dp, valueText: (Double) -> String = { "" },
    description: String = "Bar chart",
) {
    val tm = rememberTextMeasurer()
    val grow = rememberGrow(values)
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val gold = Color(0xFFFFB300)
    val maxV = max(max(values.maxOrNull() ?: 0.0, goal ?: 0.0) * 1.12, 1e-9)
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        val top = 22.dp.toPx(); val bottom = 20.dp.toPx()
        val h = size.height - top - bottom
        val n = values.size.coerceAtLeast(1)
        val slot = size.width / n; val bw = min(slot * 0.62f, 34.dp.toPx())
        fun y(v: Double) = top + h - (v / maxV * h).toFloat()
        // light horizontal guides
        for (g in 1..3) drawLine(ink.copy(alpha = 0.10f), Offset(0f, top + h * g / 4), Offset(size.width, top + h * g / 4))
        values.forEachIndexed { i, v ->
            val x = i * slot + (slot - bw) / 2
            val bh = ((v / maxV * h) * grow).toFloat().coerceAtLeast(if (v > 0) 3f else 1.5f)
            val c = if (highlight < 0 || i == highlight) color else color.copy(alpha = 0.55f)
            drawRoundRect(Brush.verticalGradient(listOf(lerp(c, Color.White, 0.22f), c), startY = top + h - bh, endY = top + h),
                Offset(x, top + h - bh), Size(bw, bh), CornerRadius(bw / 3.2f))
            val met = goal != null && v >= goal && v > 0
            if (v > 0) label(tm, if (met) "★ ${valueText(v)}".trim() else valueText(v), Offset(x + bw / 2, top + h - bh - 9.dp.toPx()),
                if (met) lerp(gold, Color.Black, 0.15f) else ink, 10f, met)
            label(tm, labels.getOrElse(i) { "" }, Offset(x + bw / 2, size.height - bottom / 2), if (i == highlight) color else ink, 11f, i == highlight)
        }
        goal?.let { g ->
            val gy = y(g)
            drawLine(gold, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)))
            label(tm, "goal", Offset(size.width - 2.dp.toPx(), gy - 8.dp.toPx()), gold, 10f, true, align = 1f)
        }
    }
}

/** Bars split into coloured parts (e.g. walking / cycling / running distance per day). */
@Composable
fun StackedBarChart(stacks: List<List<Double>>, colors: List<Color>, names: List<String>, labels: List<String>, modifier: Modifier = Modifier,
                    height: Dp = 160.dp, highlight: Int = -1, totalText: (Double) -> String = { "" }) {
    val tm = rememberTextMeasurer()
    val grow = rememberGrow(stacks)
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val maxV = max(stacks.maxOfOrNull { it.sum() } ?: 0.0, 1e-9) * 1.12
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = "Stacked bars: " + names.joinToString() }) {
            val top = 18.dp.toPx(); val bottom = 20.dp.toPx(); val h = size.height - top - bottom
            val n = stacks.size.coerceAtLeast(1); val slot = size.width / n; val bw = min(slot * 0.62f, 34.dp.toPx())
            for (g in 1..3) drawLine(ink.copy(alpha = 0.10f), Offset(0f, top + h * g / 4), Offset(size.width, top + h * g / 4))
            stacks.forEachIndexed { i, parts ->
                val x = i * slot + (slot - bw) / 2
                var yTop = top + h
                parts.forEachIndexed { k, v ->
                    if (v <= 0) return@forEachIndexed
                    val ph = (v / maxV * h * grow).toFloat()
                    drawRect(colors[k], Offset(x, yTop - ph), Size(bw, ph))
                    yTop -= ph
                }
                val total = parts.sum()
                if (total > 0) label(tm, totalText(total), Offset(x + bw / 2, yTop - 9.dp.toPx()), ink, 10f)
                label(tm, labels.getOrElse(i) { "" }, Offset(x + bw / 2, size.height - bottom / 2), if (i == highlight) colors[0] else ink, 11f, i == highlight)
            }
        }
        Legend(names, colors)
    }
}

@Composable
fun Legend(names: List<String>, colors: List<Color>, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
        names.forEachIndexed { i, n ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(colors[i]))
                Spacer(Modifier.width(5.dp))
                Text(n, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ----------------------------------------------------------------------------------------- lines

/**
 * Line + soft area fill. [avgWindow] > 1 adds a dashed rolling average (e.g. 7-day trend), [goal]
 * a gold line. [xLabels] are shown under evenly spaced positions (use few).
 */
@Composable
fun TrendLineChart(
    values: List<Double>, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary, height: Dp = 170.dp,
    avgWindow: Int = 0, goal: Double? = null, xLabels: List<String> = emptyList(), yText: (Double) -> String = { "" },
    showMean: Boolean = false, description: String = "Line chart",
) {
    val tm = rememberTextMeasurer()
    val grow = rememberGrow(values)
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val gold = Color(0xFFFFB300)
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        if (values.size < 2) { label(tm, "Not enough data yet", Offset(size.width / 2, size.height / 2), ink, 12f); return@Canvas }
        val top = 16.dp.toPx(); val bottom = if (xLabels.isEmpty()) 6.dp.toPx() else 20.dp.toPx(); val left = 2.dp.toPx()
        val h = size.height - top - bottom; val w = size.width - left
        val maxV = max(max(values.max(), goal ?: 0.0) * 1.12, 1e-9)
        fun pt(i: Int, v: Double) = Offset(left + w * i / (values.size - 1), top + h - (v / maxV * h * grow).toFloat())
        for (g in 1..3) drawLine(ink.copy(alpha = 0.10f), Offset(0f, top + h * g / 4), Offset(size.width, top + h * g / 4))
        val line = Path(); val area = Path()
        values.forEachIndexed { i, v -> val p = pt(i, v); if (i == 0) { line.moveTo(p.x, p.y); area.moveTo(p.x, top + h); area.lineTo(p.x, p.y) } else { line.lineTo(p.x, p.y); area.lineTo(p.x, p.y) } }
        area.lineTo(pt(values.lastIndex, 0.0).x, top + h); area.close()
        drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), color.copy(alpha = 0.02f)), startY = top, endY = top + h))
        drawPath(line, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (avgWindow > 1) {
            val avg = Path()
            values.indices.forEach { i ->
                val from = max(0, i - avgWindow + 1); val a = values.subList(from, i + 1).average()
                val p = pt(i, a); if (i == 0) avg.moveTo(p.x, p.y) else avg.lineTo(p.x, p.y)
            }
            drawPath(avg, lerp(color, Color.Black, 0.35f), style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
        }
        if (showMean) {
            val m = values.average(); val y = pt(0, m).y
            drawLine(ink.copy(alpha = 0.6f), Offset(0f, y), Offset(size.width, y), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
            label(tm, "avg ${yText(m)}", Offset(size.width - 2.dp.toPx(), y - 8.dp.toPx()), ink, 10f, true, align = 1f)
        }
        goal?.let { g ->
            val y = pt(0, g).y
            drawLine(gold, Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)))
        }
        val iMax = values.indices.maxBy { values[it] }
        val pm = pt(iMax, values[iMax])
        drawCircle(Color.White, 6.dp.toPx(), pm); drawCircle(color, 4.dp.toPx(), pm)
        label(tm, yText(values[iMax]), Offset(pm.x.coerceIn(24.dp.toPx(), size.width - 24.dp.toPx()), pm.y - 11.dp.toPx()), color, 11f, true)
        xLabels.forEachIndexed { k, s ->
            val x = if (xLabels.size == 1) size.width / 2 else left + w * k / (xLabels.size - 1)
            label(tm, s, Offset(x.coerceIn(14.dp.toPx(), size.width - 14.dp.toPx()), size.height - bottom / 2), ink, 10f)
        }
    }
}

// ----------------------------------------------------------------------------------------- calendar

/**
 * Month calendar where each day's colour shows how active it was. Days that reached the goal get a
 * gold ring; today is outlined. Tap a day to see it.
 */
@Composable
fun CalendarHeatmap(month: YearMonth, values: Map<LocalDate, Double>, goal: Double, color: Color, modifier: Modifier = Modifier,
                    today: LocalDate = LocalDate.now(), dayNames: List<String>, onDay: (LocalDate) -> Unit = {}) {
    val first = month.atDay(1)
    val offset = first.dayOfWeek.value - 1         // Monday-first
    val cells = offset + month.lengthOfMonth()
    val rows = ceil(cells / 7.0).toInt()
    val maxV = max(values.values.maxOrNull() ?: 0.0, goal)
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val empty = MaterialTheme.colorScheme.surfaceVariant
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            dayNames.forEach { Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = ink) }
        }
        for (r in 0 until rows) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (c in 0 until 7) {
                    val idx = r * 7 + c - offset
                    if (idx < 0 || idx >= month.lengthOfMonth()) { Spacer(Modifier.weight(1f)); continue }
                    val date = first.plusDays(idx.toLong())
                    val v = values[date] ?: 0.0
                    val f = if (maxV <= 0) 0f else (v / maxV).toFloat().coerceIn(0f, 1f)
                    val future = date.isAfter(today)
                    val bg = when { future -> empty.copy(alpha = 0.4f); v <= 0 -> empty; else -> lerp(color.copy(alpha = 0.25f), color, f) }
                    val met = v >= goal && v > 0
                    Box(
                        Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(8.dp)).background(bg)
                            .then(if (met) Modifier.border(2.dp, Color(0xFFFFB300), RoundedCornerShape(8.dp)) else Modifier)
                            .then(if (date == today) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(8.dp)) else Modifier)
                            .clickable(enabled = !future) { onDay(date) }
                            .semantics { contentDescription = "$date: ${v.toLong()}" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("${date.dayOfMonth}", style = MaterialTheme.typography.labelMedium, fontWeight = if (met) FontWeight.Bold else FontWeight.Normal,
                            color = if (f > 0.55f && !future) contentColorOn(color) else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            Text("Less ", style = MaterialTheme.typography.labelSmall, color = ink)
            listOf(0f, 0.25f, 0.5f, 0.75f, 1f).forEach { f ->
                Box(Modifier.padding(horizontal = 1.5.dp).size(12.dp).clip(RoundedCornerShape(3.dp))
                    .background(if (f == 0f) empty else lerp(color.copy(alpha = 0.25f), color, f)))
            }
            Text(" More   ", style = MaterialTheme.typography.labelSmall, color = ink)
            Box(Modifier.size(12.dp).border(2.dp, Color(0xFFFFB300), RoundedCornerShape(3.dp)))
            Text(" goal met", style = MaterialTheme.typography.labelSmall, color = ink)
        }
    }
}

// ----------------------------------------------------------------------------------------- donut

@Composable
fun DonutChart(slices: List<Pair<String, Double>>, colors: List<Color>, modifier: Modifier = Modifier, size: Dp = 132.dp,
               centerTop: String = "", centerBottom: String = "", valueText: (Double) -> String = { "" }) {
    val grow = rememberGrow(slices)
    val total = slices.sumOf { it.second }
    Row(modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = slices.joinToString { "${it.first} ${valueText(it.second)}" } },
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(size)) {
                val s = 22.dp.toPx(); val arc = Size(this.size.width - s, this.size.height - s); val tl = Offset(s / 2, s / 2)
                if (total <= 0) { drawArc(Color.Gray.copy(alpha = 0.2f), 0f, 360f, false, tl, arc, style = Stroke(s)); return@Canvas }
                var start = -90f
                slices.forEachIndexed { i, (_, v) ->
                    val sweep = (v / total * 360f * grow).toFloat()
                    if (sweep > 0) drawArc(colors[i], start, (sweep - 1.5f).coerceAtLeast(0.5f), false, tl, arc, style = Stroke(s))
                    start += sweep
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(centerTop, style = NumberStyle.copy(fontSize = 20.sp), color = MaterialTheme.colorScheme.onSurface)
                Text(centerBottom, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            slices.forEachIndexed { i, (name, v) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(colors[i]))
                    Spacer(Modifier.width(8.dp))
                    Text("$name  ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(valueText(v), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                    if (total > 0) Text("  ${(v / total * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

// ----------------------------------------------------------------------------------------- timeline

data class TimelineBlock(val startMinute: Int, val endMinute: Int, val color: Color, val icon: String)

/** A 24-hour strip with a coloured block for each session of the day. */
@Composable
fun DayTimeline(blocks: List<TimelineBlock>, modifier: Modifier = Modifier) {
    val tm = rememberTextMeasurer()
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val track = MaterialTheme.colorScheme.surfaceVariant
    Canvas(modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = "${blocks.size} sessions in the day" }) {
        val barTop = 18.dp.toPx(); val barH = 22.dp.toPx()
        drawRoundRect(track, Offset(0f, barTop), Size(size.width, barH), CornerRadius(barH / 2))
        // night shading 22:00–06:00
        val night = Color.Black.copy(alpha = 0.07f)
        drawRect(night, Offset(0f, barTop), Size(size.width * 6 / 24f, barH)); drawRect(night, Offset(size.width * 22 / 24f, barTop), Size(size.width * 2 / 24f, barH))
        blocks.forEach { b ->
            val x0 = size.width * b.startMinute / 1440f; val x1 = max(size.width * b.endMinute / 1440f, x0 + 5.dp.toPx())
            drawRoundRect(b.color, Offset(x0, barTop), Size(x1 - x0, barH), CornerRadius(5.dp.toPx()))
            label(tm, b.icon, Offset((x0 + x1) / 2, barTop - 9.dp.toPx()), Color.Unspecified, 12f)
        }
        listOf(0, 6, 12, 18, 24).forEach { hr ->
            val x = size.width * hr / 24f
            drawLine(ink.copy(alpha = 0.4f), Offset(x, barTop + barH), Offset(x, barTop + barH + 4.dp.toPx()))
            label(tm, if (hr == 24) "24" else "%02d".format(hr), Offset(x.coerceIn(8.dp.toPx(), size.width - 8.dp.toPx()), barTop + barH + 12.dp.toPx()), ink, 10f)
        }
    }
}

// ----------------------------------------------------------------------------------------- splits

/** Horizontal bars, one per kilometre; the fastest is gold. */
@Composable
fun SplitBars(rows: List<Triple<String, Double, String>>, color: Color, modifier: Modifier = Modifier, higherIsBetter: Boolean = true) {
    if (rows.isEmpty()) return
    val best = if (higherIsBetter) rows.maxOf { it.second } else rows.minOf { it.second }
    val maxV = rows.maxOf { it.second }.coerceAtLeast(1e-9)
    // Bars start from 80 % of the slowest split, so small differences between kilometres stay visible.
    val base = rows.minOf { it.second } * 0.8
    val grow = rememberGrow(rows)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        rows.forEach { (name, v, text) ->
            val isBest = v == best
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.width(44.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Box(Modifier.weight(1f).height(20.dp)) {
                    Box(Modifier.fillMaxWidth(((v - base) / (maxV - base).coerceAtLeast(1e-9) * grow).toFloat().coerceIn(0.04f, 1f)).height(20.dp).clip(RoundedCornerShape(6.dp))
                        .background(if (isBest) Color(0xFFFFB300) else color))
                }
                Text(if (isBest) "$text ★" else text, Modifier.width(86.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isBest) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

// ----------------------------------------------------------------------------------------- motivation

/** "▲ 12 %" in green or "▼ 5 %" in red; "new" when there is nothing to compare with. */
@Composable
fun ChangeChip(pct: Double?, label: String, modifier: Modifier = Modifier) {
    val (text, c) = when {
        pct == null -> "new" to MaterialTheme.colorScheme.primary
        pct >= 0.5 -> "▲ ${pct.toInt()}%" to Color(0xFF2E9E5B)
        pct <= -0.5 -> "▼ ${(-pct).toInt()}%" to Color(0xFFD9534F)
        else -> "= same" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(c.copy(alpha = 0.12f)).border(1.dp, c.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
        .padding(horizontal = 10.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, color = c, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** Little dots for the last N days: filled gold = goal reached. */
@Composable
fun StreakDots(done: List<Boolean>, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        done.forEachIndexed { i, d ->
            Box(Modifier.size(if (i == done.lastIndex) 14.dp else 11.dp).clip(CircleShape)
                .background(if (d) Color(0xFFFFB300) else MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, if (d) Color(0xFFE08E00) else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), CircleShape))
        }
    }
}

@Composable
fun BadgeLadder(title: String, earned: List<Pair<String, String>>, next: Pair<String, String>?, progress: Float, progressText: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            earned.takeLast(5).forEach { (icon, name) ->
                Column(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xFFFFB300).copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(icon, fontSize = 22.sp)
                    Text(name, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2)
                }
            }
            if (earned.isEmpty()) Text("No badges yet — the first one is close!", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (next != null) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(next.first, fontSize = 20.sp, modifier = Modifier.padding(end = 8.dp))
                Column(Modifier.weight(1f)) {
                    Text("Next: ${next.second}", style = MaterialTheme.typography.labelLarge)
                    LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                        color = Color(0xFFFFB300), trackColor = MaterialTheme.colorScheme.surfaceVariant)
                    Text(progressText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
