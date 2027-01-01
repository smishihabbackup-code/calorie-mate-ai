package com.caloriemate.ai

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.time.LocalDate
import java.util.Base64
import kotlin.math.max
import kotlin.math.min

/** A code that came in through an invitation link and waits for a yes. */
val invited = MutableStateFlow<String?>(null)
val openTalk = MutableStateFlow(false)
const val DAY = "দিন"; const val WEEK = "সপ্তাহ"; const val TALK = "মেসেজ"

/** until is on the phone's own running clock, so setting the time changes nothing. */
data class Msg(val id: String, val mine: Boolean, val text: String, val until: Long, val seen: Boolean) { val left get() = (until - SystemClock.elapsedRealtime() + 999) / 1000 }

/** Two phones that show each other their days and talk. The server carries only what the two can open. Messages live in memory alone. */
class Duo(private val app: App) {
    private val p = app.prefs; private val turn = Mutex()
    val msgs = MutableStateFlow<List<Msg>>(emptyList()); val unread = MutableStateFlow(0); val lost = MutableStateFlow(0)
    @Volatile var front = false
    private var heard = 0L

    suspend fun invite(name: String) {
        val own = p.pair ?: throw KhataError("app_unknown"); p.name = name
        val r = Khata(own).call("duo_new"); val key = Seal.newKey()
        clear(); p.invite = Pair(own.url, r.getString("id"), r.getString("token"), key); p.other = r.getString("id"); p.duo = own.copy(key = key)
    }
    fun link(): String? { val i = p.invite ?: return null; val me = p.duo ?: return null
        return i.url + "/join/#CM2." + Base64.getUrlEncoder().withoutPadding().encodeToString(JSONObject().put("u", i.url).put("i", i.id).put("t", i.token).put("k", i.key).put("o", me.id).toString().toByteArray()) }

    /** This phone makes its own token first and keeps it, so a lost answer can be asked for again. */
    suspend fun join(code: String, name: String) {
        val (i, owner) = readInvite(code) ?: throw KhataError("bad_code")
        val old = p.invite?.takeIf { it.id == i.id }; val mine = old ?: i.copy(token = Seal.hex(32)).also { p.invite = it }
        Khata(i).call("duo_join", JSONObject().put("next", mine.token))
        clear(); p.name = name; p.other = owner; p.duo = mine; p.join(true); app.sync()
    }
    private suspend fun clear() { app.store.dropTheirs(); app.store.shareAgain(); p.rev = 0; p.join(false); p.nameMate(""); p.invite = null; msgs.value = emptyList(); unread.value = 0; lost.value = 0 }
    suspend fun end() { p.duo?.let { Khata(it).call("duo_end") }; drop() }
    /** The tie is gone, and with it everything of the other one's on this phone. */
    suspend fun drop() { p.duo = null; p.other = ""; clear(); TalkService.stop(app) }
    private suspend fun <T> asked(f: suspend () -> T): T? = try { f() } catch (e: KhataError) { if (e.code == "duo_off" || e.code == "app_unknown") { drop(); null } else throw e }

    suspend fun sync(): Unit = turn.withLock { asked<Unit> {
        while (true) {
            val me = p.duo ?: return@asked
            val r = Khata(me).call("duo_get", JSONObject().put("since", p.rev)); val got = r.rows("days")
            if (r.getBoolean("joined") && !p.joined.value) { p.invite = null; p.join(true) }
            for (d in got) {
                val day = d.getString("day")
                runCatching { Seal.open(me.key, "duo|" + p.other, day, d.getString("iv"), d.getString("ct")).also { JSONObject(it) } }.onSuccess { app.store.saveTheirs(Theirs(day, it)); JSONObject(it).optString("name").let { n -> if (n.isNotBlank()) p.nameMate(n.take(30)) } }
                p.rev = d.getLong("rev")
            }
            if (got.size < 50) break
        }
        if (p.joined.value) for (d in app.store.unshared()) {
            val me = p.duo ?: return@asked; val (iv, ct) = Seal.lock(me.key, "duo|" + me.id, d.day, dayJson(app.store, d, p, p.name))
            Khata(me).call("duo_put", JSONObject().put("day", d.day).put("iv", iv).put("ct", ct)); app.store.shared(d.day, d.ver)
        }
        Unit
    }; Unit }

    /** Fetches what is there now; look says the owner has the messages on screen. */
    suspend fun talk(look: Boolean) { asked<Unit> {
        val me = p.duo ?: return@asked; val r = Khata(me).call("duo_talk", JSONObject().put("look", look)); val now = SystemClock.elapsedRealtime(); val had = msgs.value.associateBy { it.id }
        val l = r.rows("msgs").mapNotNull { m ->
            val id = m.getString("id"); val mine = m.getBoolean("mine"); val until = now + (MSG_SECONDS - m.getInt("age")) * 1000L
            val text = had[id]?.text ?: runCatching { Seal.open(me.key, "msg|" + if (mine) me.id else p.other, id, m.getString("iv"), m.getString("ct")) }.getOrNull() ?: return@mapNotNull null
            Msg(id, mine, text, min(until, had[id]?.until ?: until), m.getBoolean("seen"))
        }
        heard = now; prune(); msgs.value = l; unread.value = if (look) 0 else l.count { !it.mine && !it.seen }
    } }
    suspend fun say(id: String, text: String) { val me = p.duo ?: throw KhataError("duo_off"); val (iv, ct) = Seal.lock(me.key, "msg|" + me.id, id, text)
        asked { Khata(me).call("duo_say", JSONObject().put("id", id).put("iv", iv).put("ct", ct)) } ?: throw KhataError("duo_off"); talk(true) }
    /** Lets go of what is over. An own message that was never on the other's screen is counted, if this phone was listening till the end. */
    fun prune() {
        val now = SystemClock.elapsedRealtime(); val (over, still) = msgs.value.partition { it.until <= now }; if (over.isEmpty()) return
        lost.value += over.count { it.mine && !it.seen && it.until - heard < 15_000 }; msgs.value = still; unread.value = min(unread.value, still.count { !it.mine })
    }
}
/** An invitation, from the code or from the whole link. */
fun readInvite(code: String): kotlin.Pair<Pair, String>? = try {
    val j = String(Base64.getUrlDecoder().decode(code.trim().substringAfter('#').also { require(it.startsWith("CM2.")) }.drop(4))); parsePair(j)?.let { it to JSONObject(j).getString("o") }
} catch (e: Exception) { null }

/** Looks for messages while the app is in the background, if the owner switched it on. */
class TalkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO); private var job: Job? = null; private val told = HashSet<String>()
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        try { ServiceCompat.startForeground(this, 4, note("listen", "মেসেজের অপেক্ষায় আছে", "“আমরা” থেকে বন্ধ করা যায়"), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0) } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        if (!wanted(this)) { stopSelf(); return START_NOT_STICKY }
        if (job == null) job = scope.launch { while (wanted(this@TalkService)) { if (!app.duo.front) { runCatching { app.duo.talk(false) }; tell() }; delay(20_000) }; stopSelf() }
        return START_STICKY
    }
    /** Says only that there is one, and goes away together with it. */
    private fun tell() {
        val new = app.duo.msgs.value.filter { !it.mine && !it.seen }; val last = new.lastOrNull { it.id !in told } ?: return
        told.clear(); told += new.map { it.id }; if (app.duo.front) return
        val open = PendingIntent.getActivity(this, 5, Intent(this, MainActivity::class.java).putExtra(TALK, true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        getSystemService(NotificationManager::class.java).notify(5, NotificationCompat.Builder(this, "msg").setSmallIcon(R.drawable.ic_note).setColor(0xFFA61C28.toInt())
            .setContentTitle("নতুন মেসেজ এসেছে").setContentText("৫ মিনিটের মধ্যে দেখে নিন").setContentIntent(open).setAutoCancel(true).setTimeoutAfter(max(1000, last.left * 1000)).build())
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
    companion object {
        const val TALK = "talk"
        fun wanted(c: Context) = c.app.prefs.tellMe && c.app.prefs.joined.value && Reminder.allowed(c)
        fun start(c: Context) { if (wanted(c)) runCatching { ContextCompat.startForegroundService(c, Intent(c, TalkService::class.java)) } }
        fun stop(c: Context) { c.stopService(Intent(c, TalkService::class.java)) }
    }
}

/* ---------- screens ---------- */

/** Keeps the couple's things fresh while the app is on screen. */
@Composable fun DuoPulse(look: Boolean) {
    val app = LocalContext.current.app; val on by app.prefs.duoOn.collectAsState(); val joined by app.prefs.joined.collectAsState(); val owner = LocalLifecycleOwner.current
    LaunchedEffect(on, joined, look) { if (on) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
        if (look) app.getSystemService(NotificationManager::class.java).cancel(5)
        var n = 0
        while (true) { withContext(Dispatchers.IO) { runCatching { if (joined) app.duo.talk(look) }; val wait = if (!joined) 1 else if (look) 15 else 3; if (n++ % wait == 0) runCatching { app.duo.sync() } }; delay(if (look) 4_000L else if (joined) 20_000L else 6_000L) }
    } }
    LaunchedEffect(Unit) { while (true) { delay(1000); app.duo.prune() } }
}
@Composable private fun mine() = if (isSystemInDarkTheme()) Color(0xFFE0616B) else Color(0xFFA61C28)
@Composable private fun theirs() = if (isSystemInDarkTheme()) Color(0xFF3987E5) else Color(0xFF2A78D6)
@Composable private fun mateName(): String { val n by LocalContext.current.app.prefs.mate.collectAsState(); return n.ifBlank { "প্রিয়জন" } }

@Composable fun DuoTab(date: LocalDate, back: Int, go: (LocalDate) -> Unit, page: String, turn: (String) -> Unit, say: (String) -> Unit, settings: () -> Unit) {
    val joined by LocalContext.current.app.prefs.joined.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Choice(listOf(DAY, WEEK, TALK), page, turn)
        if (page == WEEK) WeekPage(joined) else if (joined) DayPage(date, back, go) else ConnectPage(say, settings)
    }
}

@Composable private fun ConnectPage(say: (String) -> Unit, settings: () -> Unit) {
    val ctx = LocalContext.current; val app = ctx.app; val scope = rememberCoroutineScope(); val on by app.prefs.duoOn.collectAsState(); val paired by app.prefs.paired.collectAsState()
    var name by rememberSaveable { mutableStateOf(app.prefs.name) }; var busy by remember { mutableStateOf(false) }; var code by remember { mutableStateOf("") }; val focus = LocalFocusManager.current
    fun run(f: suspend () -> Unit) { focus.clearFocus(); busy = true; scope.launch { try { withContext(Dispatchers.IO) { f() } } catch (e: Exception) { say(e.message ?: "কাজটা করা যায়নি।") } finally { busy = false } } }
    Big("দুজনে একসাথে")
    val link = remember(on) { if (on) app.duo.link() else null }
    if (link != null) {
        Leaf("প্রিয়জনকে যুক্ত করুন", Icons.Outlined.QrCode2) {
            Soft("তাঁর ফোনের ক্যামেরা দিয়ে এই QR স্ক্যান করুন, অথবা লিংকটা পাঠান। সেখান থেকেই অ্যাপ নামানো আর যুক্ত হওয়া যাবে।")
            Qr(link)
            Button({ ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "CalorieMate একসাথে ব্যবহার করার আমন্ত্রণ:\n$link"), null)) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("লিংক পাঠান") }
            Soft("আমন্ত্রণ একবারই চলে, ২৪ ঘণ্টা পর বাতিল হয়। তিনি যুক্ত হলে এই পাতা নিজেই বদলে যাবে।")
            TextButton({ run { app.duo.end() } }, enabled = !busy) { Text("আমন্ত্রণ বাতিল করুন") }
        }
    } else if (paired) Leaf("প্রিয়জনকে যুক্ত করুন", Icons.Outlined.FavoriteBorder) {
        Soft("যুক্ত হলে দুজন একে অন্যের খাবার, পানি, ঘুম, হাঁটা ও ব্যায়ামের হিসাব দেখতে পাবেন, আর মেসেজ পাঠাতে পারবেন। ওজন আর হাঁটার পথ দেখা যায় না।")
        OutlinedTextField(name, { name = it.take(30) }, Modifier.fillMaxWidth(), label = { Text("আপনার নাম") }, singleLine = true)
        Button({ run { app.duo.invite(name.trim()) } }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy && name.isNotBlank()) { Text("আমন্ত্রণ বানান") }
    } else {
        Leaf("আমন্ত্রণ পেয়েছেন?", Icons.Outlined.FavoriteBorder) {
            Soft("পাওয়া লিংকটা এই ফোনে খুলে “অ্যাপ খুলে যুক্ত হন” চাপুন। কাজ না হলে লিংকটা কপি করে এখানে বসান।")
            OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), label = { Text("আমন্ত্রণের লিংক") }, singleLine = true)
            Button({ invited.value = code; code = "" }, enabled = code.isNotBlank()) { Text("যুক্ত হন") }
        }
        Leaf("আপনি আমন্ত্রণ পাঠাতে চান?") { Soft("আগে সেটিংস থেকে নিজের খাতার সাথে অ্যাপ যুক্ত করুন।"); OutlinedButton(settings) { Text("সেটিংসে যান") } }
    }
}
@Composable private fun Qr(text: String) {
    val m = remember(text) { com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, mapOf(com.google.zxing.EncodeHintType.MARGIN to 0, com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.L)) }
    Box(Modifier.fillMaxWidth(), Alignment.Center) { Canvas(Modifier.widthIn(max = 320.dp).fillMaxWidth().aspectRatio(1f).background(Color.White, RoundedCornerShape(8.dp)).padding(18.dp).semantics { contentDescription = "আমন্ত্রণের QR" }) {
        val c = (size.width / m.width).toInt().coerceAtLeast(1).toFloat(); val o = (size.width - c * m.width) / 2
        for (y in 0 until m.height) for (x in 0 until m.width) if (m.get(x, y)) drawRect(Color.Black, Offset(o + x * c, o + y * c), Size(c, c))
    } }
}
@Composable fun JoinDialog(say: (String) -> Unit, done: () -> Unit) {
    val app = LocalContext.current.app; val code = invited.collectAsState().value ?: return; val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(app.prefs.name) }; var busy by remember { mutableStateOf(false) }; var problem by remember { mutableStateOf("") }
    val inv = remember(code) { readInvite(code) }
    val stop = when { inv == null -> "লিংকটা পুরো আসেনি। আবার পাঠাতে বলুন।"; inv.second == app.prefs.pair?.id -> "এটা আপনার নিজের আমন্ত্রণ। প্রিয়জনের ফোনে খুলতে হবে।"; app.prefs.joined.value -> "এই ফোন আগে থেকেই একজনের সাথে যুক্ত। আগে সেটিংস থেকে সেই সংযোগ কাটুন।"; else -> null }
    fun close() { if (!busy) invited.value = null }
    AlertDialog(::close, title = { Text("দুজনে যুক্ত হবেন?") }, text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (stop != null) Text(stop) else {
            Text("যুক্ত হলে এই ফোনে লেখা খাবার, পানি, ঘুম, হাঁটা ও ব্যায়ামের হিসাব আমন্ত্রণ পাঠানো মানুষটা দেখতে পাবেন, আপনিও তাঁরটা দেখবেন। আগে লেখা দিনগুলোও যাবে। ওজন আর হাঁটার পথ যায় না।")
            OutlinedTextField(name, { name = it.take(30) }, label = { Text("আপনার নাম") }, singleLine = true)
            if (problem.isNotEmpty()) Text(problem, color = MaterialTheme.colorScheme.error)
        }
    } }, confirmButton = { if (stop == null) TextButton({
        busy = true; problem = ""
        scope.launch { try { withContext(Dispatchers.IO) { app.duo.join(code, name.trim()) }; invited.value = null; say("দুজনে যুক্ত হয়েছেন"); done() } catch (e: Exception) {
            problem = if (e is KhataError && e.code in listOf("app_unknown", "duo_taken", "duo_off")) "আমন্ত্রণটা আর চলে না। নতুন করে পাঠাতে বলুন।" else e.message ?: "যুক্ত করা যায়নি।" } finally { busy = false } }
    }, enabled = !busy && name.isNotBlank()) { Text("যুক্ত হন") } else TextButton(::close) { Text("ঠিক আছে") } }, dismissButton = { if (stop == null) TextButton(::close, enabled = !busy) { Text("না, থাক") } })
}

/** The two side by side; the marks carry the colour, the words stay plain. */
@Composable private fun Compare(names: List<String>, rows: List<kotlin.Pair<String, List<String>>>) {
    val marks = listOf(mine(), theirs())
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Spacer(Modifier.weight(1.1f)); names.forEachIndexed { i, n -> Row(Modifier.weight(1f), Arrangement.End, Alignment.CenterVertically) { if (names.size > 1) { Box(Modifier.size(10.dp).background(marks[i], CircleShape)); Spacer(Modifier.width(6.dp)) }; Text(n, fontWeight = FontWeight.Bold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) } } }
    rows.forEach { (t, v) -> Row(Modifier.fillMaxWidth().heightIn(min = 34.dp), verticalAlignment = Alignment.CenterVertically) { Soft(t, Modifier.weight(1.1f)); v.forEach { Text(it, Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End) } } }
}
private fun n(v: Int?, unit: String = "") = if (v == null || v == 0) "–" else bn(v) + unit
private fun t(min: Int?) = if (min == null || min == 0) "–" else if (min % 60 == 0) "${bn(min / 60)} ঘ" else if (min < 60) "${bn(min)} মি" else "${bn(min / 60)} ঘ ${bn(min % 60)} মি"

/** Both sides of some days, each as the day's own record. */
@Composable private fun both(a: LocalDate, b: LocalDate): kotlin.Pair<Map<String, String>, Map<String, String>> {
    val app = LocalContext.current.app
    val own by remember(a, b) { app.store.days(a.toString(), b.toString()).map { l -> l.associate { it.day to dayJson(app.store, it, app.prefs) } } }.collectAsStateWithLifecycle(emptyMap())
    val far by remember(a, b) { app.store.theirs(a.toString(), b.toString()).map { l -> l.associate { it.day to it.json } } }.collectAsStateWithLifecycle(emptyMap())
    return own to far
}
@Composable private fun DayPage(date: LocalDate, back: Int, go: (LocalDate) -> Unit) {
    val (own, far) = both(date, date); val name = mateName(); val a = own[date.toString()]?.let(::daySum) ?: Sum(); val json = far[date.toString()]; val b = json?.let(::daySum) ?: Sum()
    DayBar(date, back, go)
    Leaf { Compare(listOf("আমি", name), listOf("খাবার, ক্যালরি" to listOf(n(a.eaten), n(b.eaten)), "খরচ, ক্যালরি" to listOf(n(a.burned), n(b.burned)), "পানি, গ্লাস" to listOf(n(a.water), n(b.water)), "ঘুম" to listOf(t(a.sleep), t(b.sleep)), "কদম" to listOf(n(a.steps), n(b.steps)),
        "হাঁটা" to listOf(a, b).map { if (it.meters == 0) "–" else km(it.meters.toDouble()) }, "ব্যায়াম" to listOf(t(a.sport), t(b.sport)))) }
    Leaf("$name যা খেয়েছেন", Icons.Outlined.Restaurant) {
        val food = json?.let { JSONObject(it).rows("food") }.orEmpty()
        if (food.isEmpty()) Soft("এই দিনের খাবার এখনো আসেনি।")
        MEALS.forEach { m -> food.filter { it.optString("meal") == m }.takeIf { it.isNotEmpty() }?.let { l -> Text(m, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold); l.forEach { Line(it.optString("name"), it.optString("qty"), bn(it.optInt("kcal"))) } } }
    }
    Soft("তাঁর নতুন হিসাব আসতে এক-দুই মিনিট লাগতে পারে।")
}

private val WEEKDAYS = listOf("সোম", "মঙ্গল", "বুধ", "বৃহঃ", "শুক্র", "শনি", "রবি")
@Composable private fun WeekPage(joined: Boolean) {
    var ago by rememberSaveable { mutableIntStateOf(0) }; val today = LocalDate.now(); val end = today.minusDays(7L * ago); val days = (6 downTo 0).map { end.minusDays(it.toLong()) }
    val (own, far) = both(days.first(), end); val names = if (joined) listOf("আমি", mateName()) else listOf("আমি")
    val sides = (if (joined) listOf(own, far) else listOf(own)).map { s -> days.map { d -> s[d.toString()]?.let(::daySum) ?: Sum() } }
    var on by rememberSaveable(ago) { mutableIntStateOf(6) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Big(if (ago == 0) "এই সপ্তাহ" else if (ago == 1) "গত সপ্তাহ" else "${bn(ago)} সপ্তাহ আগে"); Soft("${nice(days.first())} – ${nice(end)}") }
        IconButton({ ago++ }, enabled = ago < 52) { Icon(Icons.Outlined.ChevronLeft, "আগের সপ্তাহ") }; IconButton({ ago-- }, enabled = ago > 0) { Icon(Icons.Outlined.ChevronRight, "পরের সপ্তাহ") }
    }
    // Today is still going on and would pull every mean down.
    fun mid(f: (Sum) -> Int) = sides.map { s -> mean(s.take(if (ago == 0) 6 else 7).map(f)) }
    Leaf("দিনে গড়ে", Icons.Outlined.Insights) {
        Compare(names, listOf("খাবার, ক্যালরি" to mid { it.eaten }.map { n(it) }, "খরচ, ক্যালরি" to mid { it.burned }.map { n(it) }, "পানি, গ্লাস" to mid { it.water }.map { n(it) }, "ঘুম" to mid { it.sleep }.map { t(it) }, "কদম" to mid { it.steps }.map { n(it) }))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Compare(names, listOf("মোট হাঁটা" to sides.map { s -> s.sumOf { it.meters }.let { if (it == 0) "–" else km(it.toDouble()) } }, "মোট ব্যায়াম" to sides.map { s -> t(s.sumOf { it.sport }) }, "লেখা হয়েছে" to sides.map { s -> n(s.count { !it.empty }, " দিন") }))
        Soft(if (ago == 0) "যেদিন লেখা হয়নি সেদিন গড়ে ধরা হয়নি, আজকের দিনও না।" else "যেদিন লেখা হয়নি সেদিন গড়ে ধরা হয়নি।")
    }
    Soft("নিচের চার্টে কোনো দিনের ওপর চাপলে সেদিনের সংখ্যা দেখা যাবে।")
    val show: @Composable (String, (Sum) -> Int, (Int) -> String) -> Unit = { title, f, say -> Bars(title, names, days, sides.map { it.map(f) }, on, { on = it }, say) }
    show("খাবার, ক্যালরি", { it.eaten }, { bn(it) }); show("খরচ, ক্যালরি", { it.burned }, { bn(it) }); show("পানি, গ্লাস", { it.water }, { bn(it) }); show("ঘুম, ঘণ্টা", { it.sleep }, { t(it) }); show("কদম", { it.steps }, { bn(it) })
}
@Composable private fun Bars(title: String, names: List<String>, days: List<LocalDate>, sides: List<List<Int>>, on: Int, pick: (Int) -> Unit, say: (Int) -> String) {
    if (sides.all { s -> s.all { it == 0 } }) return
    val hour = title.startsWith("ঘুম"); val top = (sides.maxOf { it.max() }).let { if (hour) ceiling((it + 59) / 60) * 60 else ceiling(it) }
    val marks = listOf(mine(), theirs()); val grid = MaterialTheme.colorScheme.outlineVariant; val wash = MaterialTheme.colorScheme.secondaryContainer
    Leaf(title) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Soft(WEEKDAYS[days[on].dayOfWeek.value - 1])
            names.forEachIndexed { i, x -> Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(10.dp).background(marks[i], RoundedCornerShape(2.dp))); Spacer(Modifier.width(6.dp)); Text("$x ${sides[i][on].let { if (it == 0) "–" else say(it) }}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) } }
        }
        Row {
            Column(Modifier.height(130.dp).width(40.dp).padding(end = 6.dp), Arrangement.SpaceBetween, Alignment.End) { listOf(top, top / 2, 0).forEach { Text(bn(if (hour) it / 60 else it), fontSize = 12.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
            Canvas(Modifier.weight(1f).height(130.dp).padding(vertical = 7.dp).pointerInput(days) { detectTapGestures { pick((it.x / size.width * 7).toInt().coerceIn(0, 6)) } }.semantics { contentDescription = "$title: " + names.indices.joinToString("; ") { i -> names[i] + " " + days.indices.joinToString(", ") { d -> WEEKDAYS[days[d].dayOfWeek.value - 1] + " " + say(sides[i][d]) } } }) {
                val slot = size.width / 7; val gap = 2.dp.toPx(); val w = min(18.dp.toPx(), (slot * .72f - gap * (sides.size - 1)) / sides.size); val all = w * sides.size + gap * (sides.size - 1); val r = 4.dp.toPx()
                drawRect(wash, Offset(slot * on, 0f), Size(slot, size.height))
                for (y in listOf(0f, size.height / 2, size.height)) drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                sides.forEachIndexed { i, s -> s.forEachIndexed { d, v -> if (v > 0) {
                    val h = max(2.dp.toPx(), size.height * v / top); val x = slot * d + (slot - all) / 2 + i * (w + gap); val c = CornerRadius(min(r, h))
                    drawPath(Path().apply { addRoundRect(RoundRect(Rect(x, size.height - h, x + w, size.height), c, c, CornerRadius.Zero, CornerRadius.Zero)) }, marks[i])
                } } }
            }
        }
        Row(Modifier.padding(start = 40.dp)) { days.forEach { Text(WEEKDAYS[it.dayOfWeek.value - 1], Modifier.weight(1f), fontSize = 12.sp, textAlign = TextAlign.Center, maxLines = 1, softWrap = false, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    }
}

@Composable fun TalkPage(m: Modifier, say: (String) -> Unit, turn: (String) -> Unit) {
    val ctx = LocalContext.current; val app = ctx.app; val scope = rememberCoroutineScope(); val all by app.duo.msgs.collectAsState(); val lost by app.duo.lost.collectAsState()
    var text by rememberSaveable { mutableStateOf("") }; var id by rememberSaveable { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }
    val beat by produceState(0) { while (true) { delay(1000); value++ } }; val list = remember(all, beat) { all.filter { it.left > 0 } }; val at = rememberLazyListState()
    LaunchedEffect(list.size) { if (list.isNotEmpty()) at.animateScrollToItem(list.size - 1) }
    var tell by remember { mutableStateOf(app.prefs.tellMe && Reminder.allowed(ctx)) }
    fun turnTell(on: Boolean) { app.prefs.tellMe = on; tell = on; if (on) TalkService.start(ctx) else TalkService.stop(ctx) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (Reminder.allowed(ctx)) turnTell(true) else say("ফোনের সেটিংসে এই অ্যাপের নোটিফিকেশন চালু করুন।") }
    Column(m.fillMaxSize().padding(16.dp), Arrangement.spacedBy(10.dp)) {
        Choice(listOf(DAY, WEEK, TALK), TALK, turn)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(mateName(), fontWeight = FontWeight.Bold, fontSize = 19.sp); Soft("পাঠানোর ৫ মিনিট পর মুছে যায়") }
            Text("নোটিফিকেশন", fontSize = 14.sp); Spacer(Modifier.width(8.dp))
            Switch(tell, { on -> if (!on) turnTell(false) else if (Reminder.allowed(ctx)) turnTell(true) else if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else say("ফোনের সেটিংসে এই অ্যাপের নোটিফিকেশন চালু করুন।") }, Modifier.semantics { contentDescription = "মেসেজ এলে জানান" })
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), at, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom)) {
            if (list.isEmpty()) item { Soft("এখন কোনো মেসেজ নেই।", Modifier.fillMaxWidth().padding(24.dp)) }
            items(list, key = { it.id }) { x -> Column(Modifier.fillMaxWidth(), horizontalAlignment = if (x.mine) Alignment.End else Alignment.Start) {
                Text(x.text, Modifier.widthIn(max = 290.dp).background(if (x.mine) Cloth else MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 9.dp), if (x.mine) Color.White else MaterialTheme.colorScheme.onSurface, 17.sp, lineHeight = 25.sp)
                Text((if (x.mine) (if (x.seen) "দেখেছেন · " else "পৌঁছেছে, দেখেননি · ") else "") + clock(x.left), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
        }
        if (lost > 0) Row(Modifier.fillMaxWidth().clickable { app.duo.lost.value = 0 }, verticalAlignment = Alignment.CenterVertically) { Text("${bn(lost)}টা মেসেজ দেখার আগেই মুছে গেছে।", Modifier.weight(1f), MaterialTheme.colorScheme.error, 15.sp); Icon(Icons.Outlined.Close, "সরান", Modifier.size(18.dp)) }
        Row(verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(text, { text = it.take(500); id = "" }, Modifier.weight(1f), placeholder = { Text("মেসেজ লিখুন") }, maxLines = 4, shape = RoundedCornerShape(24.dp))
            Spacer(Modifier.width(8.dp))
            FilledIconButton({ val x = text.trim(); if (id.isEmpty()) id = Seal.hex(12); val k = id; busy = true
                scope.launch { try { withContext(Dispatchers.IO) { app.duo.say(k, x) }; if (id == k) { text = ""; id = "" } } catch (e: Exception) { say(e.message ?: "পাঠানো যায়নি।") } finally { busy = false } }
            }, Modifier.size(56.dp), enabled = !busy && text.isNotBlank()) { Icon(Icons.AutoMirrored.Outlined.Send, "পাঠান") }
        }
    }
}

@Composable fun DuoSettings(say: (String) -> Unit) {
    val app = LocalContext.current.app; val joined by app.prefs.joined.collectAsState(); if (!joined) return
    val scope = rememberCoroutineScope(); var name by remember { mutableStateOf(app.prefs.name) }; var cut by remember { mutableStateOf(false) }; val focus = LocalFocusManager.current
    Leaf("আমরা দুজন", Icons.Outlined.FavoriteBorder) {
        Text("${mateName()}-এর সাথে যুক্ত আছেন")
        OutlinedTextField(name, { name = it.take(30) }, Modifier.fillMaxWidth(), label = { Text("আপনার নাম, যেটা তিনি দেখবেন") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ app.prefs.name = name.trim(); app.change(LocalDate.now().toString()) {}; focus.clearFocus(); say("সেভ হয়েছে") }, enabled = name.isNotBlank()) { Text("নাম সেভ করুন") }; OutlinedButton({ cut = true }) { Text("সংযোগ কাটুন") } }
    }
    if (cut) AlertDialog({ cut = false }, title = { Text("দুজনের সংযোগ কাটবেন?") }, text = { Text("একে অন্যের হিসাব আর মেসেজ দুই ফোন থেকেই মুছে যাবে। নিজের হিসাব থেকে যাবে। আবার যুক্ত হতে নতুন আমন্ত্রণ লাগবে।") },
        confirmButton = { TextButton({ cut = false; scope.launch { try { withContext(Dispatchers.IO) { app.duo.end() }; say("সংযোগ কাটা হয়েছে") } catch (e: Exception) { if (e is KhataError && e.code in listOf("app_unknown", "duo_off")) app.duo.drop() else say(e.message ?: "কাটা যায়নি।") } } }) { Text("দুজনের সংযোগ কাটুন") } }, dismissButton = { TextButton({ cut = false }) { Text("না, থাক") } })
}
