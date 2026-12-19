package com.batraamul.cycling.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.batraamul.cycling.core.Achievements
import com.batraamul.cycling.core.ActivityType
import com.batraamul.cycling.data.DaySummary
import com.batraamul.cycling.data.PeriodSummary
import com.batraamul.cycling.data.Ride
import com.batraamul.cycling.ui.AppViewModel
import com.batraamul.cycling.ui.Fmt
import com.batraamul.cycling.ui.components.ActivityRings
import com.batraamul.cycling.ui.components.AppCard
import com.batraamul.cycling.ui.components.BadgeLadder
import com.batraamul.cycling.ui.components.CalendarHeatmap
import com.batraamul.cycling.ui.components.ChangeChip
import com.batraamul.cycling.ui.components.DayTimeline
import com.batraamul.cycling.ui.components.DonutChart
import com.batraamul.cycling.ui.components.GoalBarChart
import com.batraamul.cycling.ui.components.KeyValue
import com.batraamul.cycling.ui.components.Ring
import com.batraamul.cycling.ui.components.SectionTitle
import com.batraamul.cycling.ui.components.StackedBarChart
import com.batraamul.cycling.ui.components.StatTile
import com.batraamul.cycling.ui.components.StreakDots
import com.batraamul.cycling.ui.components.TimelineBlock
import com.batraamul.cycling.ui.components.TrendLineChart
import com.batraamul.cycling.ui.theme.NumberStyle
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** Daily goals behind the activity rings (steps come from Settings). */
private const val ACTIVE_MIN_GOAL = 30.0
private const val DISTANCE_GOAL_M = 5_000.0

private enum class Span(val label: String) { DAY("Day"), WEEK("Week"), MONTH("Month") }

private data class Range(val from: LocalDate, val to: LocalDate) {
    val days get() = ChronoUnit.DAYS.between(from, to).toInt() + 1
}

private fun rangeOf(span: Span, back: Long, today: LocalDate): Range = when (span) {
    Span.DAY -> today.minusDays(back).let { Range(it, it) }
    Span.WEEK -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(back).let { Range(it, it.plusDays(6)) }
    Span.MONTH -> YearMonth.from(today).minusMonths(back).let { Range(it.atDay(1), it.atEndOfMonth()) }
}

@Composable
fun AnalyticsScreen(vm: AppViewModel, initialSpan: Int = 1, onOpenActivity: (Long) -> Unit = {}) {
    var spanIdx by rememberSaveable { mutableIntStateOf(initialSpan) }
    var back by rememberSaveable { mutableLongStateOf(0L) }
    val span = Span.entries[spanIdx]
    val today = LocalDate.now()
    val range = rangeOf(span, back, today)
    val prev = rangeOf(span, back + 1, today)
    val locale = LocalConfiguration.current.locales[0]

    val cur by remember(range) { vm.repo.period(range.from, range.to) }.collectAsStateWithLifecycle(null)
    val before by remember(prev) { vm.repo.period(prev.from, prev.to) }.collectAsStateWithLifecycle(null)
    val year by remember(today) { vm.repo.period(today.minusDays(364), today) }.collectAsStateWithLifecycle(null)
    val sessions by remember(range) { vm.repo.ridesBetween(range.from, range.to) }.collectAsStateWithLifecycle(emptyList())
    val allTime by vm.repo.allTime.collectAsStateWithLifecycle(null)
    val records by vm.repo.records.collectAsStateWithLifecycle(null)
    val settings by vm.settings.collectAsStateWithLifecycle()
    val stepGoal = (settings?.dailyStepGoal ?: 8000).toDouble()

    val walkColor = MaterialTheme.colorScheme.primary
    val cycleColor = MaterialTheme.colorScheme.secondary
    val runColor = MaterialTheme.colorScheme.tertiary
    val exColor = Color(0xFFEF6C00)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Analysis", style = MaterialTheme.typography.headlineMedium)
        SpanSwitch(spanIdx) { spanIdx = it; back = 0 }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { back++ }) { Text("‹ Earlier") }
            Text(titleFor(span, back, range, locale), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            TextButton(onClick = { back-- }, enabled = back > 0) { Text("Later ›") }
        }
        val c = cur
        if (c == null) { Text("Loading…"); return@Column }
        // Days so far in this period (a running week is judged against the days that have passed).
        val daysSoFar = c.days.count { !it.date.isAfter(today) }.coerceAtLeast(1)

        // -------- rings + motivation
        AppCard {
            ActivityRings(listOf(
                Ring((c.steps / (stepGoal * daysSoFar)).toFloat(), walkColor, "Steps", "${Fmt.steps(c.steps)} / ${Fmt.steps((stepGoal * daysSoFar).toLong())}"),
                Ring((c.activeMinutes / (ACTIVE_MIN_GOAL * daysSoFar)).toFloat(), runColor, "Active minutes", "${c.activeMinutes.toInt()} / ${(ACTIVE_MIN_GOAL * daysSoFar).toInt()} min"),
                Ring((c.totalDistanceM / (DISTANCE_GOAL_M * daysSoFar)).toFloat(), cycleColor, "Distance", "${Fmt.km(c.totalDistanceM, 1)} / ${Fmt.km(DISTANCE_GOAL_M * daysSoFar, 0)} km"),
            ))
            Spacer(Modifier.height(10.dp))
            Text(motivation(span, back, c, before, stepGoal, daysSoFar, today), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary)
        }
        before?.let { b ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val vs = when (span) { Span.DAY -> "vs previous day"; Span.WEEK -> "vs last week"; Span.MONTH -> "vs last month" }
                ChangeChip(Achievements.change(c.steps.toDouble(), b.steps.toDouble()), "steps\n$vs", Modifier.weight(1f))
                ChangeChip(Achievements.change(c.totalDistanceM, b.totalDistanceM), "distance\n$vs", Modifier.weight(1f))
                ChangeChip(Achievements.change(c.activeMinutes, b.activeMinutes), "active time\n$vs", Modifier.weight(1f))
            }
        }

        when (span) {
            Span.DAY -> DayView(c.days.first(), sessions, year, walkColor, cycleColor, runColor, exColor, onOpenActivity)
            Span.WEEK -> WeekView(c, stepGoal, today, locale, walkColor, cycleColor, runColor)
            Span.MONTH -> MonthView(c, range, stepGoal, today, locale, walkColor, cycleColor, runColor)
        }

        // -------- activity mix
        if (span != Span.DAY && (c.totalDistanceM > 0 || c.exerciseMs > 0)) AppCard {
            Text("Where your distance came from", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            DonutChart(listOf("Walking" to c.walkDistanceM, "Cycling" to c.cycleDistanceM, "Running" to c.runDistanceM),
                listOf(walkColor, cycleColor, runColor), centerTop = Fmt.km(c.totalDistanceM, 1), centerBottom = "km total",
                valueText = { "${Fmt.km(it, 1)} km" })
        }

        // -------- streak
        year?.let { y ->
            val stepsByDay = y.days.map { it.steps }
            val st = Achievements.streak(stepsByDay, stepGoal.toLong())
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🔥", fontSize = 40.sp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${st.current}-day streak", style = NumberStyle.copy(fontSize = 26.sp), color = MaterialTheme.colorScheme.onSurface)
                        Text(when {
                            st.current == 0 && !st.todayDone -> "Reach ${Fmt.steps(stepGoal.toLong())} steps today to start a streak."
                            !st.todayDone -> "Reach your goal today to make it ${st.current + 1}!"
                            st.current >= st.best -> "Your best streak ever — keep it going!"
                            else -> "Best: ${st.best} days. ${st.best - st.current + 1} more to beat it."
                        }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(10.dp))
                StreakDots(stepsByDay.takeLast(14).map { it >= stepGoal })
                Text("Last 14 days · gold = step goal reached · best streak ${st.best} days", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        }

        // -------- totals for the period
        SectionTitle("${span.label} totals")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile("Walking", Fmt.km(c.walkDistanceM, 1), "km", Modifier.weight(1f))
            StatTile("Cycling", Fmt.km(c.cycleDistanceM, 1), "km", Modifier.weight(1f), accent = cycleColor)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile("Rides", "${c.rides}", "", Modifier.weight(1f), accent = cycleColor)
            StatTile("Riding time", Fmt.durationShort(c.cycleMovingMs), "", Modifier.weight(1f), accent = cycleColor)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile("Running", Fmt.km(c.runDistanceM, 1), "km", Modifier.weight(1f), accent = runColor)
            StatTile("Exercise", Fmt.durationShort(c.exerciseMs), "", Modifier.weight(1f), accent = exColor)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val avgSpeed = if (c.cycleMovingMs > 0) c.cycleDistanceM / (c.cycleMovingMs / 1000.0) else null
            StatTile("Avg ride speed", Fmt.speedKmh(avgSpeed), "km/h", Modifier.weight(1f), accent = cycleColor)
            StatTile("Calories (est.)", Fmt.kcal(c.kcal), "kcal", Modifier.weight(1f), accent = runColor)
        }

        // -------- personal bests and badges
        SectionTitle("Personal bests")
        records?.let { r ->
            AppCard {
                Record("🚴", "Longest ride", r.longestRide?.let { "${Fmt.km(it.correctedDistanceM)} km" }, r.longestRide, onOpenActivity)
                Record("⚡", "Fastest ride (avg)", r.fastestRide?.let { "${Fmt.speedKmh(it.correctedDistanceM / (it.movingMs / 1000.0))} km/h" }, r.fastestRide, onOpenActivity)
                Record("🏃", "Longest run", r.longestRun?.let { "${Fmt.km(it.correctedDistanceM)} km" }, r.longestRun, onOpenActivity)
                val bestYearDay = year?.days?.maxByOrNull { it.steps }
                Record("👣", "Most steps in a day (last year)", bestYearDay?.takeIf { it.steps > 0 }?.let { "${Fmt.steps(it.steps)} · ${it.date.format(DateTimeFormatter.ofPattern("d MMM", locale))}" }, null, onOpenActivity)
            }
        }
        allTime?.let { a ->
            AppCard {
                val cyc = Achievements.progress(Achievements.CYCLING_KM, a.cycleDistanceM / 1000)
                BadgeLadder("Cycling badges · ${Fmt.km(a.cycleDistanceM, 0)} km total", cyc.earned.map { it.icon to it.title },
                    cyc.next?.let { it.icon to it.title }, cyc.progressToNext.toFloat(),
                    cyc.next?.let { "${Fmt.km(it.threshold * 1000 - a.cycleDistanceM, 1)} km to go" } ?: "All cycling badges earned!")
                Spacer(Modifier.height(14.dp))
                val stp = Achievements.progress(Achievements.STEPS, a.steps.toDouble())
                BadgeLadder("Step badges · ${Fmt.steps(a.steps)} total", stp.earned.map { it.icon to it.title },
                    stp.next?.let { it.icon to it.title }, stp.progressToNext.toFloat(),
                    stp.next?.let { "${Fmt.steps((it.threshold - a.steps).toLong())} steps to go" } ?: "All step badges earned!")
                if (a.runDistanceM > 0) {
                    Spacer(Modifier.height(14.dp))
                    val run = Achievements.progress(Achievements.RUNNING_KM, a.runDistanceM / 1000)
                    BadgeLadder("Running badges · ${Fmt.km(a.runDistanceM, 1)} km total", run.earned.map { it.icon to it.title },
                        run.next?.let { it.icon to it.title }, run.progressToNext.toFloat(),
                        run.next?.let { "${Fmt.km(it.threshold * 1000 - a.runDistanceM, 1)} km to go" } ?: "All running badges earned!")
                }
            }
            SectionTitle("All time")
            AppCard {
                KeyValue("Steps", Fmt.steps(a.steps))
                KeyValue("Walking distance", "${Fmt.km(a.walkDistanceM, 1)} km")
                KeyValue("Cycling distance", "${Fmt.km(a.cycleDistanceM, 1)} km in ${a.rides} rides")
                KeyValue("Running / jogging / treadmill", "${Fmt.km(a.runDistanceM, 1)} km in ${a.runSessions} sessions")
                KeyValue("Exercise", "${Fmt.durationShort(a.exerciseMs)} in ${a.exerciseSessions} sessions")
                Text("Walking and each activity are recorded separately: daily walking pauses during any activity, so no movement is counted twice.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SpanSwitch(selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp)) {
        Span.entries.forEachIndexed { i, s ->
            val on = i == selected
            Box(Modifier.weight(1f).clip(RoundedCornerShape(50))
                .background(if (on) Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary)) else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)))
                .clickable { onSelect(i) }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                Text(s.label, fontWeight = FontWeight.Bold, color = if (on) Color.White else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun titleFor(span: Span, back: Long, r: Range, locale: Locale): String {
    val d = DateTimeFormatter.ofPattern("d MMM", locale)
    return when (span) {
        Span.DAY -> when (back) { 0L -> "Today"; 1L -> "Yesterday"; else -> r.from.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy", locale)) }
        Span.WEEK -> if (back == 0L) "This week" else "${r.from.format(d)} – ${r.to.format(d)}"
        Span.MONTH -> if (back == 0L) "This month" else r.from.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale))
    }
}

/** One encouraging sentence, based on how the period compares with the goal and with last time. */
private fun motivation(span: Span, back: Long, c: PeriodSummary, prev: PeriodSummary?, goal: Double, daysSoFar: Int, today: LocalDate): String {
    val target = goal * daysSoFar
    val current = back == 0L
    return when {
        c.steps == 0L && c.totalDistanceM == 0.0 -> if (current) "A fresh start — every step counts. Let's go! 💪" else "A rest period. Recovery matters too."
        span == Span.DAY && current && c.steps < goal -> "Only ${Fmt.steps((goal - c.steps).toLong())} steps to today's goal — a 10-minute walk does it! 🚶"
        span == Span.DAY && c.steps >= goal * 1.5 -> "Outstanding — ${((c.steps / goal) * 100).toInt()}% of your step goal! 🏆"
        c.steps >= target -> "Goal smashed: ${Fmt.steps(c.steps)} steps. You're on fire! 🔥"
        prev != null && c.totalDistanceM > prev.totalDistanceM && prev.totalDistanceM > 0 ->
            "${Fmt.km(c.totalDistanceM - prev.totalDistanceM, 1)} km more than last ${span.label.lowercase()} — great progress! 📈"
        current && span != Span.DAY -> {
            val left = c.days.count { it.date.isAfter(today) }
            val need = (goal * c.days.size - c.steps).coerceAtLeast(0.0)
            if (left > 0) "${Fmt.steps((need / (left + 1)).toLong())} steps a day for the rest of the ${span.label.lowercase()} reaches your goal. You can do it! 🎯"
            else "Keep moving — you're ${((c.steps / target) * 100).toInt()}% of the way to your goal."
        }
        else -> "You reached ${((c.steps / target) * 100).toInt()}% of your step goal."
    }
}

@Composable
private fun DayView(d: DaySummary, sessions: List<Ride>, year: PeriodSummary?, walk: Color, cycle: Color, run: Color, ex: Color, onOpen: (Long) -> Unit) {
    fun colorOf(t: ActivityType) = when (t) { ActivityType.CYCLING -> cycle; ActivityType.EXERCISE -> ex; else -> run }
    AppCard {
        Text("Your day", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        val zone = ZoneId.systemDefault()
        DayTimeline(sessions.map { r ->
            val st = Instant.ofEpochMilli(r.startTimeMs).atZone(zone)
            val start = if (st.toLocalDate().isBefore(d.date)) 0 else st.hour * 60 + st.minute
            val end = r.endTimeMs?.let { Instant.ofEpochMilli(it).atZone(zone) }?.let { if (it.toLocalDate().isAfter(d.date)) 1440 else it.hour * 60 + it.minute } ?: start + 1
            TimelineBlock(start, end, colorOf(r.type), r.type.icon)
        })
        if (sessions.isEmpty()) Text("No recorded activities — walking is counted in the background.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        sessions.forEach { r ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpen(r.id) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(6.dp).height(34.dp).clip(RoundedCornerShape(3.dp)).background(colorOf(r.type)))
                Spacer(Modifier.width(10.dp))
                Text(r.type.icon, fontSize = 20.sp); Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("${r.type.label} · ${Fmt.dateTime(r.startTimeMs).substringAfter(", ")}", style = MaterialTheme.typography.labelLarge)
                    Text(if (r.type.hasDistance) "${Fmt.km(r.correctedDistanceM)} km · ${Fmt.duration(r.displayTimeMs())}" else Fmt.duration(r.elapsedMs),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
    AppCard {
        DonutChart(listOf("Walking" to d.walkDistanceM, "Cycling" to d.cycleDistanceM, "Running" to d.runDistanceM), listOf(walk, cycle, run),
            centerTop = Fmt.km(d.totalActiveDistanceM, 1), centerBottom = "km today", valueText = { "${Fmt.km(it, 1)} km" })
        year?.let { y ->
            val recent = y.days.filter { it.date.isBefore(d.date) }.takeLast(7)
            if (recent.isNotEmpty()) {
                val avg = recent.sumOf { it.steps } / recent.size
                Spacer(Modifier.height(10.dp))
                KeyValue("Steps vs your 7-day average", "${Fmt.steps(d.steps)} vs ${Fmt.steps(avg)}")
            }
        }
        KeyValue("Active minutes (est.)", "${d.activeMinutes.toInt()} min")
        KeyValue("Calories (est.)", "${Fmt.kcal(d.totalKcal)} kcal")
    }
}

@Composable
private fun WeekView(c: PeriodSummary, goal: Double, today: LocalDate, locale: Locale, walk: Color, cycle: Color, run: Color) {
    val labels = c.days.map { it.date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale).take(2) }
    val todayIdx = c.days.indexOfFirst { it.date == today }
    AppCard {
        Text("Steps per day", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        GoalBarChart(c.days.map { it.steps.toDouble() }, labels, color = walk, goal = goal, highlight = todayIdx,
            valueText = { if (it >= 1000) String.format(Locale.US, "%.1fk", it / 1000) else it.toLong().toString() }, description = "Steps per day this week")
        val met = c.days.count { it.steps >= goal }
        Text("★ Goal reached on $met of 7 days", style = MaterialTheme.typography.bodySmall, color = Color(0xFFE08E00), fontWeight = FontWeight.Bold)
    }
    AppCard {
        Text("Distance per day (km)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        StackedBarChart(c.days.map { listOf(it.walkDistanceM / 1000, it.cycleDistanceM / 1000, it.runDistanceM / 1000) }, listOf(walk, cycle, run),
            listOf("Walking", "Cycling", "Running"), labels, highlight = todayIdx, totalText = { String.format(Locale.US, "%.1f", it) })
    }
    AppCard {
        Text("Active minutes per day", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        GoalBarChart(c.days.map { it.activeMinutes }, labels, color = run, goal = ACTIVE_MIN_GOAL, highlight = todayIdx, height = 140.dp,
            valueText = { it.toInt().toString() }, description = "Active minutes per day this week")
    }
}

@Composable
private fun MonthView(c: PeriodSummary, r: Range, goal: Double, today: LocalDate, locale: Locale, walk: Color, cycle: Color, run: Color) {
    val month = YearMonth.from(r.from)
    AppCard {
        Text("Step calendar", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        val names = (1..7).map { DayOfWeek.of(it).getDisplayName(TextStyle.NARROW, locale) }
        CalendarHeatmap(month, c.days.associate { it.date to it.steps.toDouble() }, goal, walk, today = today, dayNames = names)
    }
    val shown = c.days.filter { !it.date.isAfter(today) }
    AppCard {
        Text("Daily steps and 7-day trend", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        TrendLineChart(shown.map { it.steps.toDouble() }, color = walk, avgWindow = 7, goal = goal,
            xLabels = listOf("1", "${(shown.size + 1) / 2}", "${shown.size}").distinct(),
            yText = { if (it >= 1000) String.format(Locale.US, "%.1fk", it / 1000) else it.toLong().toString() }, description = "Daily steps this month")
        Text("Solid line: daily steps · dashed: 7-day average · gold: goal", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    // Weeks of the month (Mon–Sun, clipped to the month).
    val weeks = c.days.groupBy { it.date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }.toSortedMap().values.toList()
    AppCard {
        Text("Distance per week (km)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        StackedBarChart(weeks.map { w -> listOf(w.sumOf { it.walkDistanceM } / 1000, w.sumOf { it.cycleDistanceM } / 1000, w.sumOf { it.runDistanceM } / 1000) },
            listOf(walk, cycle, run), listOf("Walking", "Cycling", "Running"),
            weeks.map { w -> w.first().date.format(DateTimeFormatter.ofPattern("d MMM", locale)) },
            highlight = weeks.indexOfFirst { w -> w.any { it.date == today } }, totalText = { String.format(Locale.US, "%.1f", it) })
        val best = c.days.maxByOrNull { it.steps }
        if (best != null && best.steps > 0) KeyValue("Best day", "${best.date.format(DateTimeFormatter.ofPattern("EEE d MMM", locale))} · ${Fmt.steps(best.steps)} steps")
        KeyValue("Active days", "${c.days.count { it.steps > 0 || it.activities > 0 }} of ${shown.size}")
        KeyValue("Daily average", "${Fmt.steps(if (shown.isEmpty()) 0 else c.steps / shown.size)} steps")
    }
}

@Composable
private fun Record(icon: String, label: String, value: String?, ride: Ride?, onOpen: (Long) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).then(if (ride != null) Modifier.clickable { onOpen(ride.id) } else Modifier)
        .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(40.dp).height(40.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFFFB300).copy(alpha = 0.18f))
            .border(1.dp, Color(0xFFFFB300).copy(alpha = 0.5f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { Text(icon, fontSize = 20.sp) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value ?: "Not yet — go set one!", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            ride?.let { Text(Fmt.date(it.startTimeMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (ride != null) Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
    }
}
