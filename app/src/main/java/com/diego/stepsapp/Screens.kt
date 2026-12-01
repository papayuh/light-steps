package com.diego.stepsapp

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.runtime.saveable.Saver
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

private val DAY_INITIAL = DateTimeFormatter.ofPattern("ccccc", Locale.ENGLISH)
private val DAY_ROW = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.ENGLISH)
private val DAY_SHORT = DateTimeFormatter.ofPattern("EEE MMM d", Locale.ENGLISH)
private val CLOCK = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
private val SHORT_DATE = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)

/** One horizontal inset for every screen; the wordmark sits 4dp left of it to offset Selawik's side bearing. */
internal val ScreenInset = 24.dp

/** The app's whole type scale: Selawik Light for numbers and titles, mono for metadata. */
internal object StepsType {
    val Hero = TextStyle(fontFamily = SelawikFontFamily, fontWeight = FontWeight.Light, fontSize = 104.sp, lineHeight = 112.sp, letterSpacing = (-1).sp)
    val Stat = TextStyle(fontFamily = SelawikFontFamily, fontWeight = FontWeight.Light, fontSize = 56.sp, lineHeight = 60.sp, letterSpacing = (-0.5).sp)
    val Title = TextStyle(fontFamily = SelawikFontFamily, fontWeight = FontWeight.Light, fontSize = 28.sp, lineHeight = 34.sp)
    val Pivot = TextStyle(fontFamily = SelawikFontFamily, fontWeight = FontWeight.Light, fontSize = 24.sp, lineHeight = 30.sp)
    val Label = TextStyle(fontFamily = SelawikFontFamily, fontWeight = FontWeight.Light, fontSize = 20.sp, lineHeight = 26.sp)
    val Body = TextStyle(fontFamily = SelawikFontFamily, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 22.sp)
    val Meta = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.3.sp)
    val MetaSmall = Meta.copy(fontSize = 10.sp, lineHeight = 12.sp, letterSpacing = 0.2.sp)
}

internal fun formatSteps(steps: Long): String = "%,d".format(Locale.ENGLISH, steps)

internal fun systemFirstDayOfWeek(): DayOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek

@Composable
fun StepsScaffold(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    onOpenSettings: () -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = ScreenInset - 4.dp, end = 8.dp, top = 8.dp),
            ) {
                WordmarkTabs(
                    words = listOf("today", "history"),
                    activeIndex = selectedTab,
                    onSelect = onSelectTab,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        Icons.Outlined.Settings,
                        contentDescription = "Settings",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    ) { padding ->
        content(Modifier.padding(padding))
    }
}

// ---------------------------------------------------------------- today

/** The quiet line under the number: when the sensor last spoke, or why it can't. */
internal fun sensorStatus(snapshot: StepsSnapshot, sensorPresent: Boolean, zone: ZoneId = ZoneId.systemDefault()): String {
    if (!sensorPresent) return "no step counter on this phone · counting unavailable"
    val at = snapshot.lastSampleAt?.atZone(zone) ?: return "waiting for the sensor's first reading"
    // A stale time means the sensor has gone quiet (sensor toggle, battery
    // restriction, force-stop) or simply that no steps were taken since.
    return when {
        at.toLocalDate() == snapshot.today -> "updated " + CLOCK.format(at).lowercase()
        snapshot.todaySteps == 0L -> "nothing counted yet today · last reading " + SHORT_DATE.format(at).lowercase()
        else -> "last reading " + SHORT_DATE.format(at).lowercase()
    }
}

@Composable
fun TodayScreen(snapshot: StepsSnapshot, sensorPresent: Boolean = true) {
    val steps = snapshot.todaySteps
    // Rolls to a new total when a sensor batch lands while the screen is open;
    // starts at the real value, never counts up from zero.
    val shown = remember { Animatable(steps.toFloat()) }
    LaunchedEffect(steps) { shown.animateTo(steps.toFloat(), tween(650, easing = FastOutSlowInEasing)) }
    val heroSize = if (steps >= 100_000) 72.sp else StepsType.Hero.fontSize
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = ScreenInset),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            // A clipped number reads as a different, plausible number: shrink it to fit instead.
            val measurer = rememberTextMeasurer()
            val base = StepsType.Hero.copy(fontSize = heroSize, lineHeight = heroSize * 1.08f)
            val final = formatSteps(steps)
            val fit = remember(final, base, constraints.maxWidth, measurer) {
                val natural = measurer.measure(final, base, maxLines = 1).size.width
                if (natural > constraints.maxWidth) constraints.maxWidth.toFloat() / natural * 0.98f else 1f
            }
            Text(
                text = formatSteps(shown.value.roundToLong()),
                style = if (fit == 1f) base else base.copy(fontSize = base.fontSize * fit, lineHeight = base.lineHeight * fit),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.semantics { contentDescription = "$final steps today" },
            )
        }
        Text(
            text = "steps today",
            style = StepsType.Label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = sensorStatus(snapshot, sensorPresent),
            style = StepsType.Meta,
            textAlign = TextAlign.Center,
            color = if (sensorPresent) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary,
        )
        Spacer(Modifier.weight(1.25f))
        GoalProgress(steps = steps, goal = snapshot.goal)
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun GoalProgress(steps: Long, goal: Int) {
    val target = if (goal <= 0) 0f else (steps.toFloat() / goal).coerceIn(0f, 1f)
    val fraction by animateFloatAsState(target, tween(650, easing = FastOutSlowInEasing), label = "goal")
    val done = goal > 0 && steps >= goal
    Column(Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(3.dp)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)),
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth()) {
            Text(
                text = when {
                    goal <= 0 -> "no daily goal"
                    done -> "goal reached · ${formatSteps(goal.toLong())}"
                    else -> "${(target * 100).toInt()}% of ${formatSteps(goal.toLong())}"
                },
                style = StepsType.Meta,
                color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = when {
                    goal <= 0 -> ""
                    done && steps > goal -> "+${formatSteps(steps - goal)}"
                    done -> ""
                    else -> "${formatSteps(goal - steps)} to go"
                },
                style = StepsType.Meta,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------------------------------------------------------------- history

private val LocalDateSaver = Saver<LocalDate, Long>(save = { it.toEpochDay() }, restore = { LocalDate.ofEpochDay(it) })

@Composable
fun HistoryScreen(snapshot: StepsSnapshot, firstDayOfWeek: DayOfWeek = remember { systemFirstDayOfWeek() }) {
    var span by rememberSaveable { mutableStateOf(Span.Week) }
    // Switching week <-> month keeps you near the same dates.
    var anchor by rememberSaveable(stateSaver = LocalDateSaver) { mutableStateOf(snapshot.today) }
    val firstRecorded = snapshot.dayTotals.keys.minOrNull()
    Column(Modifier.fillMaxSize()) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.padding(start = ScreenInset, end = ScreenInset, top = 4.dp),
        ) {
            Span.entries.forEach { s ->
                PivotWord(
                    word = s.name.lowercase(),
                    active = s == span,
                    onClick = { span = s },
                )
            }
        }
        AnimatedContent(
            targetState = span,
            transitionSpec = { fadeIn(tween(220, delayMillis = 60)) togetherWith fadeOut(tween(120)) },
            label = "span",
        ) { s ->
            PeriodPager(
                snapshot = snapshot,
                span = s,
                firstRecorded = firstRecorded,
                firstDayOfWeek = firstDayOfWeek,
                anchor = anchor,
                onAnchor = { anchor = it },
            )
        }
    }
}

@Composable
private fun PivotWord(word: String, active: Boolean, onClick: () -> Unit) {
    val alpha by animateFloatAsState(if (active) 1f else 0.35f, tween(180), label = "pivot")
    Text(
        text = word,
        style = StepsType.Pivot,
        color = MaterialTheme.colorScheme.onBackground.copy(alpha = alpha),
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .semantics { selected = active }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(vertical = 9.dp),
    )
}

@Composable
private fun PeriodPager(
    snapshot: StepsSnapshot,
    span: Span,
    firstRecorded: LocalDate?,
    firstDayOfWeek: DayOfWeek,
    anchor: LocalDate,
    onAnchor: (LocalDate) -> Unit,
) {
    val today = snapshot.today
    val periods = remember(span, firstRecorded, today, firstDayOfWeek) {
        periodsThrough(firstRecorded, today, span, firstDayOfWeek)
    }
    val pager = rememberPagerState(
        initialPage = periods.indexOfFirst { anchor in it }.takeIf { it >= 0 } ?: periods.lastIndex,
    ) { periods.size }
    LaunchedEffect(pager, periods) {
        snapshotFlow { pager.settledPage }.collect { page ->
            periods.getOrNull(page)?.let { onAnchor(if (today in it) today else it.start) }
        }
    }
    val scope = rememberCoroutineScope()
    val unit = span.name.lowercase()
    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = ScreenInset, end = ScreenInset - 12.dp, top = 12.dp),
        ) {
            AnimatedContent(
                targetState = pager.currentPage.coerceIn(periods.indices),
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    (slideInHorizontally(tween(220)) { dir * it / 8 } + fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(tween(160)) { -dir * it / 8 } + fadeOut(tween(160)))
                },
                label = "periodTitle",
                modifier = Modifier.weight(1f),
            ) { page ->
                val period = periods[page]
                Column {
                    Text(periodTitle(period, today, firstDayOfWeek), style = StepsType.Title, color = MaterialTheme.colorScheme.onBackground)
                    Text(periodRange(period, today), style = StepsType.Meta, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(
                enabled = pager.currentPage > 0,
                colors = colors,
                onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } },
            ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "previous $unit") }
            IconButton(
                enabled = pager.currentPage < periods.lastIndex,
                colors = colors,
                onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
            ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "next $unit") }
        }
        HorizontalPager(
            state = pager,
            key = { periods[it].start.toEpochDay() },
            verticalAlignment = Alignment.Top,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            PeriodPage(periods[page], snapshot, firstRecorded)
        }
    }
}

@Composable
private fun PeriodPage(period: Period, snapshot: StepsSnapshot, firstRecorded: LocalDate?) {
    val today = snapshot.today
    val goal = snapshot.goal
    val stats = remember(period, snapshot) { periodStats(period, snapshot.dayTotals, today, firstRecorded, goal) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = ScreenInset, end = ScreenInset, top = 20.dp, bottom = 32.dp),
    ) {
        if (stats.trackedDays.isEmpty()) {
            item { NothingRecorded() }
            return@LazyColumn
        }
        item { PeriodSummary(stats, today) }
        item {
            PeriodChart(
                period = period,
                totals = snapshot.dayTotals,
                tracked = stats.trackedDays.toSet(),
                today = today,
                goal = goal,
                best = stats.bestDay,
                modifier = Modifier.padding(top = 28.dp),
            )
        }
        if (goal > 0) item { GoalLegend(goal) }
        item { Spacer(Modifier.height(20.dp)) }
        items(stats.trackedDays.asReversed(), key = { it.toEpochDay() }) { day ->
            DayRow(
                day = day,
                steps = snapshot.dayTotals[day] ?: 0L,
                goal = goal,
                isToday = day == today,
                isBest = day == stats.bestDay,
            )
        }
        val started = firstRecorded?.takeIf { it in period && it != period.start }
        if (started != null) {
            item {
                Text(
                    text = "counting began " + SHORT_DATE.format(started).lowercase(),
                    style = StepsType.Meta,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun NothingRecorded() {
    Column(Modifier.padding(top = 40.dp)) {
        Text("nothing recorded yet", style = StepsType.Title, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(8.dp))
        Text(
            "each day's total lands here once the sensor has counted steps",
            style = StepsType.Meta,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PeriodSummary(stats: PeriodStats, today: LocalDate) {
    Column {
        Text(
            text = stats.average?.let(::formatSteps) ?: "—",
            style = StepsType.Stat,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = when (val n = stats.averageDays) {
                0 -> "daily average · after the first full day"
                1 -> "daily average · 1 day"
                else -> "daily average · $n days"
            },
            style = StepsType.Meta,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        MetaLine(
            "best",
            stats.bestDay?.let {
                (if (it == today) "today" else DAY_SHORT.format(it).lowercase()) + "  " + formatSteps(stats.bestSteps)
            } ?: "—",
        )
        MetaLine("total", formatSteps(stats.total))
        MetaLine("at goal", "${stats.goalDays} of ${stats.trackedDays.size} " + if (stats.trackedDays.size == 1) "day" else "days")
    }
}

@Composable
private fun MetaLine(key: String, value: String) {
    Row(Modifier.padding(vertical = 2.dp)) {
        Text(key, style = StepsType.Meta, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(72.dp))
        Text(value, style = StepsType.Meta, color = MaterialTheme.colorScheme.onBackground)
    }
}

/**
 * Daily bars for one week or month. Bars at or over the goal take the accent;
 * the rest stay ink. Days outside tracking (before the first record, after
 * today) draw nothing, so a sparse history reads as sparse, not as zeros.
 */
@Composable
private fun PeriodChart(
    period: Period,
    totals: Map<LocalDate, Long>,
    tracked: Set<LocalDate>,
    today: LocalDate,
    goal: Int,
    best: LocalDate?,
    modifier: Modifier = Modifier,
) {
    val days = period.days
    val measurer = rememberTextMeasurer()
    val colors = MaterialTheme.colorScheme
    val grow = remember(period) { Animatable(0f) }
    LaunchedEffect(period) { grow.animateTo(1f, tween(500, easing = FastOutSlowInEasing)) }
    val peak = days.filter { it in tracked }.maxOfOrNull { totals[it] ?: 0L } ?: 0L
    val scaleMax = max(max(peak, goal.toLong()), 1L).toFloat()
    val week = period.span == Span.Week
    val labelStyle = StepsType.MetaSmall
    Canvas(
        modifier
            .fillMaxWidth()
            .height(if (week) 200.dp else 180.dp)
            .semantics { contentDescription = "daily steps chart" },
    ) {
        val labelBand = 22.dp.toPx()
        val topBand = 18.dp.toPx()
        val bottom = size.height - labelBand
        val chartHeight = bottom - topBand
        val slot = size.width / days.size
        val barWidth = if (week) slot * 0.5f else max(slot * 0.62f, 2.dp.toPx())
        val corner = CornerRadius(min(3.dp.toPx(), barWidth / 2))
        drawLine(colors.outline, Offset(0f, bottom), Offset(size.width, bottom), strokeWidth = 1.dp.toPx())
        // Goal line first, so bars that clear it read as standing over it.
        if (goal > 0) {
            val y = bottom - chartHeight * (goal / scaleMax)
            drawLine(
                color = colors.onSurfaceVariant.copy(alpha = 0.7f),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
            )
        }
        days.forEachIndexed { i, day ->
            val cx = slot * (i + 0.5f)
            val steps = totals[day] ?: 0L
            if (day in tracked && steps > 0) {
                val h = chartHeight * (steps / scaleMax) * grow.value
                val met = goal > 0 && steps >= goal
                drawRoundRect(
                    color = if (met) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.42f),
                    topLeft = Offset(cx - barWidth / 2, bottom - h),
                    size = Size(barWidth, h),
                    cornerRadius = corner,
                )
                if (day == best) {
                    val label = measurer.measure(formatSteps(steps), labelStyle.copy(color = colors.onBackground))
                    val x = (cx - label.size.width / 2f).coerceIn(0f, size.width - label.size.width)
                    drawText(label, topLeft = Offset(x, bottom - h - label.size.height - 3.dp.toPx()))
                }
            }
            val text = when {
                week -> DAY_INITIAL.format(day).lowercase()
                day.dayOfMonth % 7 == 1 -> day.dayOfMonth.toString()
                else -> null
            }
            if (text != null) {
                val color = when {
                    day == today -> colors.primary
                    day in tracked -> colors.onSurfaceVariant
                    else -> colors.onSurfaceVariant.copy(alpha = 0.4f)
                }
                val label = measurer.measure(text, labelStyle.copy(color = color, fontSize = if (week) 12.sp else 10.sp))
                drawText(label, topLeft = Offset(cx - label.size.width / 2f, bottom + 6.dp.toPx()))
            }
        }
        if (!week && today in period) {
            // Month labels only every 7th day; today still gets a marker under its bar.
            drawCircle(colors.primary, radius = 2.dp.toPx(), center = Offset(slot * (days.indexOf(today) + 0.5f), size.height - 2.dp.toPx()))
        }
    }
}

@Composable
private fun GoalLegend(goal: Int) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 10.dp)) {
        Canvas(Modifier.size(width = 16.dp, height = 8.dp)) {
            drawLine(
                color.copy(alpha = 0.7f),
                Offset(0f, size.height / 2),
                Offset(size.width, size.height / 2),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text("goal ${formatSteps(goal.toLong())}", style = StepsType.Meta, color = color)
    }
}

@Composable
private fun DayRow(day: LocalDate, steps: Long, goal: Int, isToday: Boolean, isBest: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (isToday) "today" else DAY_ROW.format(day).lowercase(),
            style = StepsType.Body,
            color = MaterialTheme.colorScheme.onBackground,
        )
        if (isBest) {
            Spacer(Modifier.width(10.dp))
            Text("best", style = StepsType.Meta, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.weight(1f))
        if (goal > 0 && steps >= goal) {
            GoalDot()
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text = formatSteps(steps),
            style = StepsType.Body,
            color = if (steps > 0) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun GoalDot() {
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier = Modifier.size(6.dp).semantics { contentDescription = "goal reached" }) {
        drawCircle(color = color)
    }
}
