package com.caloriemate.ai

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.work.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val store by lazy { Room.databaseBuilder(this, Db::class.java, "days.db").addMigrations(TO_2).build().store() }
    val prefs by lazy { Prefs(this) }
    val duo by lazy { Duo(this) }
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel("walk", "হাঁটা চলছে", NotificationManager.IMPORTANCE_LOW), NotificationChannel("steps", "সারাদিনের কদম", NotificationManager.IMPORTANCE_MIN),
            NotificationChannel("remind", "রাতের মনে করানো", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel("msg", "প্রিয়জনের মেসেজ", NotificationManager.IMPORTANCE_HIGH), NotificationChannel("listen", "মেসেজের অপেক্ষা", NotificationManager.IMPORTANCE_MIN)))
        Reminder.plan(this)
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("daily", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS).setConstraints(online).build())
    }
    /** Changes a day and sends it a little later, so ten taps make one upload. */
    fun change(day: String, what: suspend Store.() -> Unit) { scope.launch { store.change(day, what); sync(15) } }
    fun sync(delay: Long = 0) = WorkManager.getInstance(this).enqueueUniqueWork("sync", ExistingWorkPolicy.REPLACE,
        OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(online).setInitialDelay(delay, TimeUnit.SECONDS).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build())
    companion object { private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build() }
}
val Context.app get() = applicationContext as App

data class Item(val name: String, val qty: String, val kcal: Int, val protein: Double, val carbs: Double, val fat: Double)
fun readItems(json: String): List<Item> = org.json.JSONArray(json).let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { Item(it.getString("name"), it.optString("qty"), it.getDouble("kcal").roundToInt(), it.optDouble("protein", 0.0), it.optDouble("carbs", 0.0), it.optDouble("fat", 0.0)) } }
fun writeItems(l: List<Item>) = org.json.JSONArray().also { a -> l.forEach { a.put(JSONObject().put("name", it.name).put("qty", it.qty).put("kcal", it.kcal).put("protein", it.protein).put("carbs", it.carbs).put("fat", it.fat)) } }.toString()

class KhataError(val code: String) : Exception(when (code) {
    "app_unknown" -> "খাতা এই ফোনের সংযোগ চিনতে পারছে না। খাতার সেটিংস থেকে আবার যুক্ত করুন।"
    "ai_off" -> "খাতার সেটিংসে DeepSeek-এর key বসানো নেই।"
    "ai_key_bad" -> "DeepSeek-এর key কাজ করছে না। খাতার সেটিংসে নতুন key দিন।"
    "ai_no_balance" -> "DeepSeek অ্যাকাউন্টে টাকা শেষ।"
    "ai_limit" -> "আজ অনেকবার হিসাব চাওয়া হয়েছে। কাল আবার পারবেন, এখন নিজে লিখে যোগ করুন।"
    "ai_down" -> "DeepSeek এখন উত্তর দিচ্ছে না। একটু পরে চেষ্টা করুন বা নিজে লিখে যোগ করুন।"
    "not_food" -> "এতে কোনো খাবার পাওয়া যায়নি। খাবারের নাম আর পরিমাণ লিখুন।"
    "duo_off" -> "দুজনের সংযোগ আর নেই।"
    "duo_waiting" -> "অন্যজন এখনো যুক্ত হননি।"
    "duo_taken" -> "আগের সংযোগ রয়ে গেছে। খাতার সেটিংস → ক্যালরি অ্যাপ থেকে “প্রিয়জনের ফোন” সরিয়ে আবার চেষ্টা করুন।"
    "too_fast" -> "একটু থেমে আবার পাঠান।"
    "offline" -> "ইন্টারনেট বা খাতার সার্ভার পাওয়া যাচ্ছে না।"
    else -> "খাতার সার্ভারে সমস্যা ($code)। একটু পরে আবার চেষ্টা করুন।"
})

/** Talks to the owner's own khata. The provider key lives there, never in this app. */
class Khata(private val p: Pair) {
    suspend fun call(action: String, body: JSONObject = JSONObject()): JSONObject = withContext(Dispatchers.IO) {
        val r = Request.Builder().url("${p.url}/api.php?a=$action").header("X-LifeOS", "1").header("Accept", "application/json")
            .post(body.put("app", p.id).put("token", p.token).toString().toRequestBody("application/json".toMediaType())).build()
        try {
            http.newCall(r).execute().use { a ->
                val j = try { JSONObject(a.body?.string().orEmpty()) } catch (e: org.json.JSONException) { throw KhataError("server ${a.code}") }
                if (!a.isSuccessful) throw KhataError(j.optString("error", "server ${a.code}"))
                j
            }
        } catch (e: IOException) { throw KhataError("offline") }
    }
    suspend fun hello() { call("app_hello", JSONObject()) }
    suspend fun food(text: String): List<Item> = readItems(call("app_food", JSONObject().put("text", text)).getJSONArray("items").toString())
    suspend fun put(day: String, json: String) { val (iv, ct) = Seal.lock(p.key, p.id, day, json); call("app_put", JSONObject().put("day", day).put("iv", iv).put("ct", ct)) }
    companion object { private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(75, TimeUnit.SECONDS).followRedirects(false).build() }
}

class SyncWorker(ctx: Context, w: WorkerParameters) : CoroutineWorker(ctx, w) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app; val pair = app.prefs.pair; var again = false
        // The couple's side is its own matter: trouble with one never holds up the other.
        try { app.duo.sync() } catch (e: KhataError) { again = true }
        val late = if (runAttemptCount > 8) Result.failure() else Result.retry()
        if (pair == null) return if (again) late else Result.success()
        return try {
            for (d in app.store.unsent()) { Khata(pair).put(d.day, dayJson(app.store, d, app.prefs)); app.store.sent(d.day, d.ver) }
            app.prefs.problem.value = ""; if (again) late else Result.success()
        } catch (e: KhataError) {
            app.prefs.problem.value = e.message.orEmpty()
            if (e.code == "app_unknown" && !again) Result.failure() else late
        }
    }
}
