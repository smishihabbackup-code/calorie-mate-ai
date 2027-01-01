package com.caloriemate.ai

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val Light = lightColorScheme(primary = Color(0xFFA61C28), onPrimary = Color.White, background = Color(0xFFF4F2F3), onBackground = Color(0xFF211A1B), surface = Color(0xFFF4F2F3), onSurface = Color(0xFF211A1B),
    onSurfaceVariant = Color(0xFF655A5C), surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color.White, surfaceContainerLow = Color.White, outline = Color(0xFF8C7F82), outlineVariant = Color(0xFFE0D8DA), secondaryContainer = Color(0xFFF9E9EA), onSecondaryContainer = Color(0xFFA61C28), error = Color(0xFFA61C28), tertiary = Color(0xFF1D7F4E))
private val Dark = darkColorScheme(primary = Color(0xFFF59AA0), onPrimary = Color(0xFF3A0A0F), background = Color(0xFF141112), onBackground = Color(0xFFF1EBEC), surface = Color(0xFF141112), onSurface = Color(0xFFF1EBEC),
    onSurfaceVariant = Color(0xFFB3A6A9), surfaceContainer = Color(0xFF1F1A1C), surfaceContainerHigh = Color(0xFF1F1A1C), surfaceContainerHighest = Color(0xFF1F1A1C), surfaceContainerLow = Color(0xFF1F1A1C), outline = Color(0xFF8C7F82), outlineVariant = Color(0xFF3A3134), secondaryContainer = Color(0xFF351D21), onSecondaryContainer = Color(0xFFF59AA0), error = Color(0xFFF59AA0), tertiary = Color(0xFF4FBF86))
val Cloth = Color(0xFFA61C28)

/** A pairing code that came in through a link and waits for the owner's yes. */
private val offered = MutableStateFlow<Pair?>(null)
/** The day on screen; null follows today. */
private val picked = MutableStateFlow<String?>(null)
private val fromNote = MutableStateFlow(false)
private var seen: LocalDate = LocalDate.now()
private const val OLDEST = 365L

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) take(intent)
        // A walk cut short by the system or a flat battery keeps what it had.
        if (WalkService.live.value == null) app.scope.launch { app.store.openWalks().forEach { app.store.close(it) } }
        setContent { MaterialTheme(if (isSystemInDarkTheme()) Dark else Light) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Main() } } }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); take(intent) }
    override fun onStart() {
        super.onStart(); app.duo.front = true; StepService.start(this); TalkService.start(this); app.sync()
        // Coming back on another day starts at today, so nothing lands on an old day by accident.
        if (seen != LocalDate.now()) { seen = LocalDate.now(); picked.value = null }
    }
    override fun onStop() { app.duo.front = false; super.onStop() }
    private fun take(i: Intent?) {
        if (i == null || i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        i.getStringExtra(Reminder.DAY)?.let { picked.value = it; seen = LocalDate.now(); fromNote.value = true }
        if (i.hasExtra(TalkService.TALK)) openTalk.value = true
        i.data?.takeIf { it.scheme == "caloriemate" }?.let { u -> u.getQueryParameter("c")?.let { if (u.host == "join") invited.value = it else offered.value = readCode(it) } }
    }
}

@Composable fun Main() {
    val ctx = LocalContext.current; val app = ctx.app; val scope = rememberCoroutineScope(); val bar = remember { SnackbarHostState() }; val focus = LocalFocusManager.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val today by produceState(LocalDate.now()) { while (true) { delay(2_000); value = LocalDate.now() } }
    val chosen by picked.collectAsState(); val day = chosen?.let(LocalDate::parse) ?: today; val back = ChronoUnit.DAYS.between(day, today).toInt() // days before today
    val go: (LocalDate) -> Unit = { picked.value = if (it >= LocalDate.now()) null else it.toString() }
    var want by remember { mutableStateOf<String?>(null) } // the meal a "still missing" button asked for
    val noted by fromNote.collectAsState()
    LaunchedEffect(noted) { if (noted) { tab = 0; fromNote.value = false } }
    var page by rememberSaveable { mutableStateOf(DAY) }; val unread by app.duo.unread.collectAsState(); val talk by openTalk.collectAsState(); val joined by app.prefs.joined.collectAsState()
    LaunchedEffect(talk) { if (talk) { tab = 3; page = TALK; openTalk.value = false } }
    DuoPulse(tab == 3 && page == TALK)
    val say: (String) -> Unit = { scope.launch { bar.currentSnackbarData?.dismiss(); bar.showSnackbar(it) } }
    val offer by offered.collectAsState()
    offer?.let { p ->
        AlertDialog({ offered.value = null }, title = { Text("খাতার সাথে যুক্ত করবেন?") }, text = { Text("প্রতিদিনের হিসাব এনক্রিপ্ট হয়ে এই ঠিকানায় যাবে:\n${p.url.substringAfter("://")}") },
            confirmButton = { TextButton({ offered.value = null; connect(app, p, say) }) { Text("যুক্ত করুন") } }, dismissButton = { TextButton({ offered.value = null }) { Text("না, থাক") } })
    }
    JoinDialog(say) { tab = 3; page = DAY }
    Scaffold(containerColor = MaterialTheme.colorScheme.background, snackbarHost = { SnackbarHost(bar) }, bottomBar = {
        NavigationBar(containerColor = Cloth) {
            listOf("আজ" to Icons.Outlined.Today, "খাবার" to Icons.Outlined.Restaurant, "হাঁটা" to Icons.AutoMirrored.Outlined.DirectionsWalk, "আমরা" to Icons.Outlined.FavoriteBorder, "সেটিংস" to Icons.Outlined.Settings).forEachIndexed { i, (t, ic) ->
                NavigationBarItem(tab == i, { tab = i; want = null; if (i == 0) picked.value = null }, { if (i == 3 && unread > 0) BadgedBox({ Badge(containerColor = Color.White, contentColor = Cloth) { Text(bn(unread)) } }) { Icon(ic, "নতুন মেসেজ") } else Icon(ic, null) }, label = { Text(t, fontSize = 14.sp, maxLines = 1, softWrap = false) }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Cloth, indicatorColor = Color.White, selectedTextColor = Color.White, unselectedIconColor = Color.White, unselectedTextColor = Color.White))
            }
        }
    }) { pad ->
        LaunchedEffect(tab) { focus.clearFocus() }
        if (tab == 3 && page == TALK && joined) TalkPage(Modifier.padding(pad).consumeWindowInsets(pad).imePadding(), say) { page = it }
        else key(tab) { LazyColumn(Modifier.padding(pad).fillMaxSize().imePadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (tab) { 0 -> item(key = "today") { TodayTab(day, back, go) { t, m -> want = m; tab = t } }; 1 -> item(key = "food") { FoodTab(day, back, go, want, say) { want = null; tab = 0 } }; 2 -> item(key = "walk") { WalkTab(say) }; 3 -> item(key = "us") { DuoTab(day, back, go, page, { page = it }, say) { tab = 4 } }; else -> item(key = "set") { SettingsTab(say) } }
        } }
    }
}
private fun connect(app: App, p: Pair, say: (String) -> Unit) { app.scope.launch { try { Khata(p).hello(); app.prefs.pair = p; app.prefs.problem.value = ""; app.store.bumpAll(); app.sync(); say("খাতার সাথে যুক্ত হয়েছে") } catch (e: Exception) { say(e.message ?: "যুক্ত করা যায়নি।") } } }

/* ---------- pieces ---------- */

@Composable fun Leaf(title: String? = null, icon: ImageVector? = null, end: @Composable () -> Unit = {}, body: @Composable ColumnScope.() -> Unit) = Card(Modifier.fillMaxWidth(), RoundedCornerShape(12.dp), CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer), border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) {
        if (title != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { if (icon != null) { Icon(icon, null, Modifier.size(20.dp), MaterialTheme.colorScheme.primary); Spacer(Modifier.width(8.dp)) }; Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 17.sp); end() }
        body()
    }
}
@Composable fun Soft(t: String, m: Modifier = Modifier) = Text(t, m, MaterialTheme.colorScheme.onSurfaceVariant, 15.sp, lineHeight = 22.sp)
@Composable fun Big(t: String) = Text(t, fontSize = 26.sp, fontWeight = FontWeight.Bold, lineHeight = 34.sp)
@Composable fun Line(title: String, sub: String, end: String, drop: (() -> Unit)? = null) = Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(title, fontSize = 16.sp); if (sub.isNotBlank()) Soft(sub) }
    Text(end, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    if (drop != null) IconButton(drop) { Icon(Icons.Outlined.Close, "$title সরান", Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant) }
}
@Composable fun Choice(list: List<String>, on: String, pick: (String) -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) { list.forEach { FilterChip(it == on, { pick(it) }, { Text(it, Modifier.fillMaxWidth(), fontSize = 15.sp, maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }, Modifier.weight(1f).heightIn(min = 44.dp)) } }
@Composable fun NumberField(v: String, label: String, m: Modifier = Modifier, decimal: Boolean = false, set: (String) -> Unit) = OutlinedTextField(v, { s -> set(latin(s).filter { it.isDigit() || decimal && it == '.' }.take(6)) }, m, label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number))
private val MONTHS = listOf("জানুয়ারি", "ফেব্রুয়ারি", "মার্চ", "এপ্রিল", "মে", "জুন", "জুলাই", "আগস্ট", "সেপ্টেম্বর", "অক্টোবর", "নভেম্বর", "ডিসেম্বর")
fun nice(d: LocalDate) = "${bn(d.dayOfMonth)} ${MONTHS[d.monthValue - 1]}"

private const val DAY_MS = 86_400_000L
/** The day everything below belongs to: one step with the arrows, any day through the calendar. */
@OptIn(ExperimentalMaterial3Api::class) @Composable fun DayBar(date: LocalDate, back: Int, go: (LocalDate) -> Unit) {
    var cal by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(onClickLabel = "তারিখ বাছুন") { cal = true }, verticalAlignment = Alignment.CenterVertically) {
            Column { Big(when (back) { 0 -> "আজ"; 1 -> "গতকাল"; else -> "${bn(back)} দিন আগে" }); Soft(nice(date)) }
            Spacer(Modifier.width(12.dp)); Icon(Icons.Outlined.CalendarMonth, "তারিখ বাছুন", tint = MaterialTheme.colorScheme.primary)
        }
        IconButton({ go(date.minusDays(1)) }, enabled = back < OLDEST) { Icon(Icons.Outlined.ChevronLeft, "আগের দিন") }
        IconButton({ go(date.plusDays(1)) }, enabled = back > 0) { Icon(Icons.Outlined.ChevronRight, "পরের দিন") }
    }
    if (cal) {
        val last = date.plusDays(back.toLong()); val first = last.minusDays(OLDEST)
        val st = rememberDatePickerState(date.toEpochDay() * DAY_MS, yearRange = first.year..last.year, selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis / DAY_MS in first.toEpochDay()..last.toEpochDay()
            override fun isSelectableYear(year: Int) = year in first.year..last.year
        })
        DatePickerDialog({ cal = false }, confirmButton = { TextButton({ cal = false; st.selectedDateMillis?.let { go(LocalDate.ofEpochDay(it / DAY_MS)) } }) { Text("এই দিন") } }, dismissButton = { TextButton({ cal = false }) { Text("বাতিল") } }) { DatePicker(st, title = null, showModeToggle = false) }
    }
}

/* ---------- today ---------- */

@Composable private fun TodayTab(date: LocalDate, back: Int, go: (LocalDate) -> Unit, open: (Int, String?) -> Unit) {
    val app = LocalContext.current.app; val day = date.toString(); val s = app.store
    val loaded by remember(day) { s.foods(day) }.collectAsStateWithLifecycle(null); val foods = loaded.orEmpty(); val d by remember(day) { s.day(day) }.collectAsStateWithLifecycle(null)
    val sports by remember(day) { s.exercises(day) }.collectAsStateWithLifecycle(emptyList()); val walks by remember(day) { s.walks(day) }.collectAsStateWithLifecycle(emptyList())
    val kg = app.prefs.kg; val goal = app.prefs.goal; val eaten = foods.sumOf { it.kcal }
    val stepBurn = if (kg > 0) stepKcal(d?.steps ?: 0, walks.sumOf { it.meters }, kg) else 0
    val burned = walks.sumOf { it.kcal }.roundToInt() + sports.sumOf { it.kcal } + stepBurn
    var sport by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DayBar(date, back, go)
        val left = missing(foods.map { it.meal }.toSet(), d?.water ?: 0, d?.sleep ?: 0)
        if (loaded != null && left.isNotEmpty() && (back > 0 || LocalTime.now().hour >= 21)) Leaf("এখনো বাকি", Icons.Outlined.EditCalendar) {
            left.filter { it in MEALS }.forEach { m -> OutlinedButton({ open(1, m) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("${missingName(m)} লিখুন") } }
            left.filter { it !in MEALS }.takeIf { it.isNotEmpty() }?.let { Soft("${it.joinToString(" ও ")} লেখা হয়নি। একটু নিচে লিখতে পারবেন।") }
        }
        if (kg <= 0) Leaf("আগে আপনার ওজন দিন", Icons.Outlined.MonitorWeight) { Soft("ওজন ছাড়া হাঁটা ও ব্যায়ামের ক্যালরি হিসাব করা যায় না।"); Button({ open(4, null) }) { Text("সেটিংসে যান") } }
        Card(Modifier.fillMaxWidth(), RoundedCornerShape(12.dp), CardDefaults.cardColors(Cloth, Color.White)) {
            Column(Modifier.padding(18.dp), Arrangement.spacedBy(8.dp)) {
                Text("খাবার থেকে পেয়েছেন", fontSize = 15.sp); Text("${bn(eaten)} ক্যালরি", fontSize = 34.sp, fontWeight = FontWeight.Bold, lineHeight = 42.sp)
                if (goal > 0) { LinearProgressIndicator({ min(1f, eaten / goal.toFloat()) }, Modifier.fillMaxWidth().height(8.dp), Color.White, Color.White.copy(alpha = .3f), drawStopIndicator = {}); Text(if (eaten <= goal) "লক্ষ্য ${bn(goal)}, বাকি ${bn(goal - eaten)}" else "লক্ষ্য ${bn(goal)}, ${bn(eaten - goal)} বেশি", fontSize = 15.sp) }
                Text("হাঁটা ও ব্যায়ামে খরচ প্রায় ${bn(burned)} ক্যালরি", fontSize = 15.sp)
            }
        }
        Leaf("খাবার", Icons.Outlined.Restaurant, { TextButton({ open(1, null) }) { Text("যোগ করুন") } }) {
            if (foods.isEmpty()) Soft("এখনো কিছু যোগ করা হয়নি।")
            MEALS.forEach { m -> foods.filter { it.meal == m }.takeIf { it.isNotEmpty() }?.let { l ->
                Row { Text(m, Modifier.weight(1f), MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold); Text("${bn(l.sumOf { it.kcal })} ক্যালরি", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) }
                l.forEach { f -> Line(f.name, f.qty, bn(f.kcal)) { app.change(day) { dropFood(f.id) } } } } }
            if (foods.isNotEmpty()) Soft("প্রোটিন ${bn(foods.sumOf { it.protein }.roundToInt())} গ্রাম · কার্ব ${bn(foods.sumOf { it.carbs }.roundToInt())} গ্রাম · ফ্যাট ${bn(foods.sumOf { it.fat }.roundToInt())} গ্রাম")
        }
        Leaf("পানি", Icons.Outlined.WaterDrop) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Big("${bn(d?.water ?: 0)} গ্লাস"); Soft("লক্ষ্য ${bn(app.prefs.glasses)} গ্লাস") }
                OutlinedIconButton({ app.change(day) { water(day, -1) } }, enabled = (d?.water ?: 0) > 0, modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.Remove, "এক গ্লাস কমান") }
                Spacer(Modifier.width(10.dp)); FilledIconButton({ app.change(day) { water(day, 1) } }, modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.Add, "এক গ্লাস পানি") }
            }
        }
        Leaf("ঘুম", Icons.Outlined.Bedtime) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Big(if ((d?.sleep ?: 0) == 0) "লেখা হয়নি" else hours(d!!.sleep)); Soft(if (back == 0) "গত রাতে কতক্ষণ" else "এর আগের রাতে কতক্ষণ") }
                OutlinedIconButton({ app.change(day) { sleep(day, -30) } }, enabled = (d?.sleep ?: 0) > 0, modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.Remove, "আধা ঘণ্টা কমান") }
                Spacer(Modifier.width(10.dp)); FilledIconButton({ app.change(day) { sleep(day, if ((d?.sleep ?: 0) == 0) 420 else 30) } }, modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.Add, "আধা ঘণ্টা বাড়ান") }
            }
        }
        Leaf("হাঁটা ও ব্যায়াম", Icons.Outlined.FitnessCenter, { TextButton({ sport = true }) { Text("ব্যায়াম যোগ") } }) {
            if (app.prefs.countSteps || (d?.steps ?: 0) > 0) Line("${bn(d?.steps ?: 0)} কদম", "সারাদিনের মোট", if (stepBurn > 0) "+${bn(stepBurn)}" else "")
            walks.forEach { Line("হাঁটা ${km(it.meters)}", hours((it.seconds / 60).toInt()), bn(it.kcal.roundToInt())) { app.change(day) { dropWalk(it.id); dropPoints(it.id) } } }
            sports.forEach { e -> Line(e.name, hours(e.min), bn(e.kcal)) { app.change(day) { dropExercise(e.id) } } }
            if (walks.isEmpty() && sports.isEmpty()) Soft(if (back == 0) "হাঁটা মাপতে নিচে “হাঁটা” চাপুন।" else "সেদিনের হাঁটাও “ব্যায়াম যোগ” থেকে লিখতে পারেন।")
        }
    }
    if (sport) SportDialog(kg, { sport = false }) { n, m, k -> sport = false; app.change(day) { addExercise(Exercise(day = day, name = n, min = m, kcal = k)) } }
}
private val EFFORT = listOf("হালকা" to 2.5, "মাঝারি" to 4.5, "কড়া" to 7.0)
@Composable private fun SportDialog(kg: Double, close: () -> Unit, add: (String, Int, Int) -> Unit) {
    var name by remember { mutableStateOf("") }; var min by remember { mutableStateOf("") }; var effort by remember { mutableStateOf("মাঝারি") }
    val m = min.toIntOrNull() ?: 0; val k = kcal(EFFORT.first { it.first == effort }.second, kg, m * 60.0).roundToInt()
    AlertDialog(close, title = { Text("ব্যায়াম যোগ") }, text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(name, { name = it }, label = { Text("কী করেছেন") }, singleLine = true); NumberField(min, "কত মিনিট") { min = it }
        Choice(EFFORT.map { it.first }, effort) { effort = it }; Soft("হালকা: সহজে কথা বলা যায়। মাঝারি: শ্বাস দ্রুত হয়। কড়া: কথা বলতে কষ্ট হয়."); if (kg > 0 && m > 0) Text("প্রায় ${bn(k)} ক্যালরি", fontWeight = FontWeight.Bold)
    } }, confirmButton = { TextButton({ add(name.trim().ifBlank { "ব্যায়াম" }, min(m, 1440), k) }, enabled = m > 0) { Text("যোগ করুন") } }, dismissButton = { TextButton(close) { Text("বাতিল") } })
}

/* ---------- food ---------- */

@Composable private fun FoodTab(date: LocalDate, back: Int, go: (LocalDate) -> Unit, want: String?, say: (String) -> Unit, done: () -> Unit) {
    val app = LocalContext.current.app; val scope = rememberCoroutineScope(); val day = date.toString(); val own by app.prefs.paired.collectAsState(); val ours by app.prefs.joined.collectAsState(); val paired = own || ours
    val recent by remember { app.store.recent() }.collectAsStateWithLifecycle(emptyList())
    var meal by rememberSaveable { mutableStateOf(want ?: LocalTime.now().hour.let { MEALS[if (it in 4..10) 0 else if (it in 11..15) 1 else if (it in 16..18) 2 else 3] }) }
    var text by rememberSaveable { mutableStateOf("") }; var asked by remember { mutableStateOf("") }; var items by remember { mutableStateOf<List<Item>>(emptyList()) }; var busy by remember { mutableStateOf(false) }; var problem by remember { mutableStateOf("") }; var remembered by remember { mutableStateOf(false) }
    var byHand by remember { mutableStateOf(false) }
    // The clock says nothing about an earlier day, so start at its first empty meal.
    LaunchedEffect(day) { if (want == null && back > 0) missing(app.store.foodList(day).map { it.meal }.toSet(), 1, 1).firstOrNull()?.let { meal = it } }
    val focus = LocalFocusManager.current
    fun ask(fresh: Boolean) {
        focus.clearFocus()
        val t = text.trim(); if (t.isEmpty()) { problem = "কী খেয়েছেন লিখুন।"; return }
        busy = true; problem = ""
        scope.launch {
            try {
                val old = if (fresh) null else app.store.known(foodKey(t)); remembered = old != null
                val pair = app.prefs.pair ?: app.prefs.duo
                items = old?.let { readItems(it.items) } ?: Khata(pair ?: throw KhataError("app_unknown")).food(t); asked = t
            } catch (e: Exception) { problem = if (e is KhataError && e.code == "app_unknown" && app.prefs.pair == null) { app.duo.drop(); "প্রিয়জনের সাথে সংযোগ আর নেই, তাই এখন নিজে লিখে যোগ করতে হবে।" } else e.message ?: "হিসাব করা যায়নি।" } finally { busy = false }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DayBar(date, back, go)
        Soft(if (back == 0) "খাবার আজকের হিসাবে যাবে" else "খাবার ${nice(date)}-এর হিসাবে যাবে")
        Choice(MEALS, meal) { meal = it }
        OutlinedTextField(text, { text = it.take(400) }, Modifier.fillMaxWidth(), label = { Text("কী খেয়েছেন") }, placeholder = { Text("২টা রুটি, ১টা ডিম ভাজি, ১ কাপ দুধ চা") }, minLines = 3)
        if (!paired) Soft("ক্যালরি হিসাবের জন্য আগে সেটিংস থেকে খাতার সাথে যুক্ত করুন। নিজে লিখে এখনই যোগ করা যাবে।")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ ask(false) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !busy && paired) { if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("ক্যালরি হিসাব করুন") }
            OutlinedButton({ byHand = true }, Modifier.heightIn(min = 48.dp)) { Text("নিজে লিখুন") }
        }
        if (problem.isNotEmpty()) Text(problem, color = MaterialTheme.colorScheme.error, fontSize = 15.sp)
        if (items.isNotEmpty()) Leaf("মিলিয়ে দেখুন") {
            items.forEachIndexed { i, x -> Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(x.name, fontSize = 16.sp); Soft(x.qty) }
                NumberField(if (x.kcal == 0) "" else x.kcal.toString(), "ক্যালরি", Modifier.width(110.dp)) { v -> items = items.toMutableList().also { it[i] = x.copy(kcal = min(v.toIntOrNull() ?: 0, 9999)) } }
                IconButton({ items = items.filterIndexed { n, _ -> n != i } }) { Icon(Icons.Outlined.Close, "${x.name} বাদ দিন", Modifier.size(18.dp)) }
            } }
            Text("মোট ${bn(items.sumOf { it.kcal })} ক্যালরি", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Soft(if (remembered) "আগেরবারের সেভ করা হিসাব।" else "এটা আনুমানিক। ভুল মনে হলে সংখ্যাটা বদলে নিন।")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ val l = items; val t = asked; val m = meal
                    app.change(day) { addFood(l.map { Food(day = day, meal = m, name = it.name, qty = it.qty, kcal = it.kcal, protein = it.protein, carbs = it.carbs, fat = it.fat) }); remember(Known(foodKey(t), t, writeItems(l), System.currentTimeMillis())) }
                    items = emptyList(); text = ""; say("$m-এর খাবারে যোগ হয়েছে"); done() }, Modifier.weight(1f)) { Text("যোগ করুন") }
                if (remembered && paired) OutlinedButton({ ask(true) }, enabled = !busy) { Text("নতুন হিসাব") }
            }
        }
        if (recent.isNotEmpty() && items.isEmpty()) Leaf("আগে যা খেয়েছেন", Icons.Outlined.History) {
            recent.forEach { k -> Row(Modifier.fillMaxWidth().clickable { text = k.text; items = readItems(k.items); asked = k.text; remembered = true }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(k.text, Modifier.weight(1f), fontSize = 16.sp); Text(bn(readItems(k.items).sumOf { it.kcal }), fontWeight = FontWeight.SemiBold)
                IconButton({ app.scope.launch { app.store.forget(k.key) } }) { Icon(Icons.Outlined.Close, "${k.text} ভুলে যান", Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant) } } }
        }
    }
    if (byHand) {
        var n by remember { mutableStateOf(text.trim()) }; var k by remember { mutableStateOf("") }
        AlertDialog({ byHand = false }, title = { Text("নিজে লিখুন") }, text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { OutlinedTextField(n, { n = it }, label = { Text("খাবার") }); NumberField(k, "ক্যালরি") { k = it } } },
            confirmButton = { TextButton({ byHand = false; val c = min(k.toInt(), 9999); val name = n.trim(); val m = meal; app.change(day) { addFood(listOf(Food(day = day, meal = m, name = name, qty = "", kcal = c, protein = 0.0, carbs = 0.0, fat = 0.0))); remember(Known(foodKey(name), name, writeItems(listOf(Item(name, "", c, 0.0, 0.0, 0.0))), System.currentTimeMillis())) }; text = ""; say("$m-এর খাবারে যোগ হয়েছে"); done() }, enabled = n.isNotBlank() && (k.toIntOrNull() ?: 0) > 0) { Text("যোগ করুন") } }, dismissButton = { TextButton({ byHand = false }) { Text("বাতিল") } })
    }
}

/* ---------- walk ---------- */

@Composable private fun WalkTab(say: (String) -> Unit) {
    val ctx = LocalContext.current; val app = ctx.app; val live by WalkService.live.collectAsState(); val old by remember { app.store.lastWalks() }.collectAsStateWithLifecycle(emptyList())
    var shown by remember { mutableStateOf<Walk?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (ctx.can(Manifest.permission.ACCESS_FINE_LOCATION)) WalkService.start(ctx) else say("হাঁটা মাপতে লোকেশনের অনুমতি লাগবে। “Precise” আর “While using the app” দিন।")
    }
    fun start() {
        if (app.prefs.kg <= 0) { say("আগে সেটিংসে আপনার ওজন দিন।"); return }
        if (ctx.can(Manifest.permission.ACCESS_FINE_LOCATION)) WalkService.start(ctx)
        else ask.launch(listOfNotNull(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null).toTypedArray())
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Big("হাঁটা")
        val l = live
        if (l == null) Leaf { Soft("বাইরে বেরিয়ে শুরু চাপুন, তারপর ফোন পকেটে রাখতে পারেন। স্ক্রিন বন্ধ থাকলেও মাপতে থাকবে।"); Button({ start() }, Modifier.fillMaxWidth().height(60.dp)) { Text("হাঁটা শুরু", fontSize = 20.sp) } }
        else {
            val now by produceState(System.currentTimeMillis(), l.start) { while (true) { value = System.currentTimeMillis(); delay(1000) } }
            Leaf {
                if (l.gpsOff) Text("ফোনের লোকেশন বন্ধ। ওপর থেকে টেনে Location চালু করুন।", color = MaterialTheme.colorScheme.error) else if (!l.fixed) Soft("GPS খুঁজছে। খোলা আকাশের নিচে এক মিনিটের মতো লাগতে পারে।")
                Text(km(l.meters), fontSize = 44.sp, fontWeight = FontWeight.Bold, lineHeight = 54.sp)
                Row { listOf("সময়" to clock(max(0, now - l.start) / 1000), "গতি" to bn("%.1f".format(java.util.Locale.US, l.speed * 3.6)) + " কিমি/ঘ", "ক্যালরি" to bn(l.kcal.roundToInt())).forEach { (a, b) -> Column(Modifier.weight(1f)) { Soft(a); Text(b, fontSize = 19.sp, fontWeight = FontWeight.Bold) } } }
                if (l.walk > 0) Route(l.walk)
                Button({ WalkService.stop(ctx); say(if (l.meters < 20) "২০ মিটারের কম হাঁটা রাখা হয়নি।" else "হাঁটা সেভ হয়েছে") }, Modifier.fillMaxWidth().height(60.dp)) { Text("হাঁটা শেষ", fontSize = 20.sp) }
            }
        }
        if (old.isNotEmpty()) Leaf("আগের হাঁটা", Icons.Outlined.History) { old.forEach { w -> Row(Modifier.fillMaxWidth().clickable { shown = w }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(km(w.meters), fontSize = 16.sp); Soft("${nice(LocalDate.parse(w.day))} · ${hours((w.seconds / 60).toInt())}") }; Text("${bn(w.kcal.roundToInt())} ক্যালরি", fontWeight = FontWeight.SemiBold) } } }
    }
    shown?.let { w -> AlertDialog({ shown = null }, title = { Text(km(w.meters)) }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Route(w.id); Soft("${nice(LocalDate.parse(w.day))} · হাঁটার সময় ${hours((w.seconds / 60).toInt())} · গড় ${bn("%.1f".format(java.util.Locale.US, if (w.seconds > 0) w.meters / w.seconds * 3.6 else 0.0))} কিমি/ঘণ্টা"); Soft("হাঁটার পথ শুধু এই ফোনেই থাকে।") } }, confirmButton = { TextButton({ shown = null }) { Text("বন্ধ করুন") } }) }
}
/** The shape of the route, north up, without any map service. */
@Composable private fun Route(walk: Long) {
    val app = LocalContext.current.app; val pts by remember(walk) { app.store.points(walk) }.collectAsStateWithLifecycle(emptyList()); val c = MaterialTheme.colorScheme.primary; val end = MaterialTheme.colorScheme.tertiary
    if (pts.size < 3) return
    Canvas(Modifier.fillMaxWidth().height(170.dp).background(MaterialTheme.colorScheme.background, RoundedCornerShape(8.dp)).padding(14.dp).semantics { contentDescription = "হাঁটার পথ" }) {
        val lat0 = pts.minOf { it.lat }; val lat1 = pts.maxOf { it.lat }; val lon0 = pts.minOf { it.lon }; val lon1 = pts.maxOf { it.lon }; val sq = cos(Math.toRadians(lat0))
        val w = (lon1 - lon0) * sq; val h = lat1 - lat0; val k = min(if (w > 0) size.width / w else Double.MAX_VALUE, if (h > 0) size.height / h else Double.MAX_VALUE).let { if (it == Double.MAX_VALUE) 1.0 else it }
        fun at(p: Point) = Offset(((p.lon - lon0) * sq * k + (size.width - w * k) / 2).toFloat(), ((lat1 - p.lat) * k + (size.height - h * k) / 2).toFloat())
        val path = Path().apply { pts.forEachIndexed { i, p -> val o = at(p); if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } }
        drawPath(path, c, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)); drawCircle(end, 6.dp.toPx(), at(pts.first())); drawCircle(c, 6.dp.toPx(), at(pts.last()))
    }
}

/* ---------- settings ---------- */

@Composable private fun SettingsTab(say: (String) -> Unit) {
    val ctx = LocalContext.current; val app = ctx.app; val p = app.prefs; val paired by p.paired.collectAsState(); val problem by p.problem.collectAsState(); val waiting by remember { app.store.waiting() }.collectAsStateWithLifecycle(0)
    var kg by remember { mutableStateOf(if (p.kg > 0) "%.1f".format(java.util.Locale.US, p.kg).removeSuffix(".0") else "") }; var goal by remember { mutableStateOf(if (p.goal > 0) p.goal.toString() else "") }; var glasses by remember { mutableStateOf(p.glasses.toString()) }
    var steps by remember { mutableStateOf(p.countSteps) }; var code by remember { mutableStateOf("") }; var cut by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun turnSteps(on: Boolean) { p.countSteps = on; steps = on; if (on) StepService.start(ctx) else StepService.stop(ctx) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (ctx.canCountSteps) turnSteps(true) else say("কদম গুনতে Physical activity-র অনুমতি লাগবে।") }
    var remind by remember { mutableStateOf(p.remind) }; var allowed by remember { mutableStateOf(Reminder.allowed(ctx)) }
    LifecycleResumeEffect(Unit) { allowed = Reminder.allowed(ctx); onPauseOrDispose {} }
    fun turnRemind(on: Boolean) { p.remind = on; remind = on; Reminder.plan(ctx) }
    fun openNotes() = ctx.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName))
    val askNote = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = Reminder.allowed(ctx); if (allowed) turnRemind(true) else openNotes() }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Big("সেটিংস")
        Leaf("আপনার মাপ", Icons.Outlined.MonitorWeight) {
            NumberField(kg, "ওজন, কেজি", Modifier.fillMaxWidth(), true) { kg = it }; NumberField(goal, "দিনে কত ক্যালরি খেতে চান (না দিলেও চলে)", Modifier.fillMaxWidth()) { goal = it }; NumberField(glasses, "দিনে কত গ্লাস পানি", Modifier.fillMaxWidth()) { glasses = it }
            Button({ val w = kg.toDoubleOrNull() ?: 0.0; if (w !in 25.0..300.0) say("ওজনটা কেজিতে ঠিক করে লিখুন।") else { p.kg = w; p.goal = min(goal.toIntOrNull() ?: 0, 9999); p.glasses = (glasses.toIntOrNull() ?: 8).coerceIn(1, 30); app.change(LocalDate.now().toString()) {}; focus.clearFocus(); say("সেভ হয়েছে") } }) { Text("সেভ করুন") }
        }
        Leaf("আমার খাতা", Icons.Outlined.MenuBook) {
            if (paired) {
                Text(if (problem.isNotEmpty()) problem else if (waiting > 0) "${bn(waiting)} দিনের হিসাব পাঠানো বাকি" else "যুক্ত আছে, সব হিসাব পাঠানো হয়েছে", color = if (problem.isEmpty()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ app.sync(); say("পাঠানো হচ্ছে") }) { Text("এখনই পাঠান") }; OutlinedButton({ cut = true }) { Text("সংযোগ কাটুন") } }
            } else if (p.joined.collectAsState().value) Soft("প্রিয়জনের খাতার মাধ্যমে ক্যালরি হিসাব হয়। আলাদা করে কিছু যুক্ত করতে হবে না।")
            else {
                Soft("এই ফোনেই খাতা খুলে সেটিংস → ক্যালরি অ্যাপ → “অ্যাপ যুক্ত করুন” চাপুন। কাজ না হলে সেখানকার কোডটা কপি করে এখানে বসান।")
                OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), label = { Text("সংযোগের কোড") }, singleLine = true)
                Button({ readCode(code)?.let { offered.value = it; code = "" } ?: say("কোডটা ঠিক নয়। খাতা থেকে আবার কপি করুন।") }, enabled = code.isNotBlank()) { Text("যুক্ত করুন") }
            }
        }
        DuoSettings(say)
        Leaf("সারাদিনের কদম", Icons.AutoMirrored.Outlined.DirectionsWalk, { if (StepService.has(ctx)) Switch(steps, { on -> if (!on) turnSteps(false) else if (ctx.canCountSteps) turnSteps(true) else ask.launch(listOfNotNull(Manifest.permission.ACTIVITY_RECOGNITION, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null).toTypedArray()) }, Modifier.semantics { contentDescription = "সারাদিনের কদম গুনুন" }) }) {
            Soft(if (StepService.has(ctx)) "হাঁটা শুরু না চাপলেও সারাদিনের কদম গোনা হবে। চালু থাকলে একটা ছোট নোটিফিকেশন থাকে।" else "এই ফোনে কদম গোনার সেন্সর নেই। “হাঁটা” থেকে GPS দিয়ে মাপা যাবে।")
        }
        Leaf("রাতে মনে করানো", Icons.Outlined.Notifications, { Switch(remind && allowed, { on -> if (!on) turnRemind(false) else if (allowed) turnRemind(true) else if (Build.VERSION.SDK_INT >= 33) askNote.launch(Manifest.permission.POST_NOTIFICATIONS) else { turnRemind(true); openNotes() } }, Modifier.semantics { contentDescription = "রাতে মনে করান" }) }) {
            Soft("দিনের কোনো খাবার, পানি বা ঘুম লেখা বাকি থাকলে রাত সাড়ে ১১টায় নোটিফিকেশন আসবে। সব লেখা থাকলে আসবে না।")
            if (remind && !allowed) { Text("ফোনে এই অ্যাপের নোটিফিকেশন বন্ধ আছে।", color = MaterialTheme.colorScheme.error, fontSize = 15.sp); OutlinedButton({ openNotes() }) { Text("নোটিফিকেশন চালু করুন") } }
        }
        Leaf("ফোন অ্যাপ বন্ধ করে দিলে", Icons.Outlined.BatteryFull) {
            Soft("স্ক্রিন বন্ধ করলে হাঁটা মাপা থেমে গেলে, বা রাতের নোটিফিকেশন না এলে, নিচের বোতাম চেপে Battery → Unrestricted বেছে দিন।")
            OutlinedButton({ ctx.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", ctx.packageName, null))) }) { Text("অ্যাপের সেটিং খুলুন") }
        }
        Soft("সংস্করণ ${bn(ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "")}। ক্যালরির সব হিসাব আনুমানিক, চিকিৎসার পরামর্শ নয়।")
    }
    if (cut) AlertDialog({ cut = false }, title = { Text("সংযোগ কাটবেন?") }, text = { Text("ফোনের হিসাব ফোনেই থাকবে, নতুন হিসাব খাতায় যাবে না। খাতার সেটিংস থেকেও এই ফোনটা সরিয়ে দিন।") }, confirmButton = { TextButton({ cut = false; p.pair = null }) { Text("সংযোগ কাটুন") } }, dismissButton = { TextButton({ cut = false }) { Text("না, থাক") } })
}
