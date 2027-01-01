package com.caloriemate.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.roundToInt

val MEALS = listOf("সকাল", "দুপুর", "বিকেল", "রাত")

@Entity(indices = [Index("day")]) data class Food(@PrimaryKey(autoGenerate = true) val id: Long = 0, val day: String, val meal: String, val name: String, val qty: String, val kcal: Int, val protein: Double, val carbs: Double, val fat: Double)
/** An answer kept for next time, so the same meal needs no second request. */
@Entity data class Known(@PrimaryKey val key: String, val text: String, val items: String, val used: Long)
/** ver grows with every change of the day; sent is the version the khata already has, shared the one the other phone has. */
@Entity data class Day(@PrimaryKey val day: String, val water: Int = 0, val sleep: Int = 0, val steps: Int = 0, val ver: Int = 0, val sent: Int = 0, @ColumnInfo(defaultValue = "0") val shared: Int = 0)
/** A day of the other one's, opened with the key only the two phones hold. */
@Entity data class Theirs(@PrimaryKey val day: String, val json: String)
@Entity(indices = [Index("day")]) data class Exercise(@PrimaryKey(autoGenerate = true) val id: Long = 0, val day: String, val name: String, val min: Int, val kcal: Int)
@Entity(indices = [Index("day")]) data class Walk(@PrimaryKey(autoGenerate = true) val id: Long = 0, val day: String, val start: Long, val seconds: Long = 0, val meters: Double = 0.0, val kcal: Double = 0.0, val done: Boolean = false)
@Entity(indices = [Index("walk")]) data class Point(@PrimaryKey(autoGenerate = true) val id: Long = 0, val walk: Long, val lat: Double, val lon: Double)

@Dao interface Store {
    @Query("SELECT * FROM Food WHERE day=:d ORDER BY id") fun foods(d: String): Flow<List<Food>>
    @Query("SELECT * FROM Food WHERE day=:d ORDER BY id") suspend fun foodList(d: String): List<Food>
    @Insert suspend fun addFood(f: List<Food>)
    @Query("DELETE FROM Food WHERE id=:id") suspend fun dropFood(id: Long)
    @Query("SELECT * FROM Known WHERE `key`=:k") suspend fun known(k: String): Known?
    @Query("SELECT * FROM Known ORDER BY used DESC LIMIT 12") fun recent(): Flow<List<Known>>
    @Upsert suspend fun remember(k: Known)
    @Query("DELETE FROM Known WHERE `key`=:k") suspend fun forget(k: String)
    @Query("SELECT * FROM Day WHERE day=:d") fun day(d: String): Flow<Day?>
    @Query("SELECT * FROM Day WHERE day=:d") suspend fun dayNow(d: String): Day?
    @Query("SELECT * FROM Day WHERE ver>sent ORDER BY day") suspend fun unsent(): List<Day>
    @Query("SELECT COUNT(*) FROM Day WHERE ver>sent") fun waiting(): Flow<Int>
    @Query("SELECT * FROM Day WHERE ver>shared ORDER BY day") suspend fun unshared(): List<Day>
    @Query("UPDATE Day SET shared=:v WHERE day=:d") suspend fun shared(d: String, v: Int)
    @Query("UPDATE Day SET shared=0") suspend fun shareAgain()
    @Query("SELECT * FROM Day WHERE day BETWEEN :a AND :b") fun days(a: String, b: String): Flow<List<Day>>
    @Query("SELECT * FROM Theirs WHERE day BETWEEN :a AND :b") fun theirs(a: String, b: String): Flow<List<Theirs>>
    @Upsert suspend fun saveTheirs(t: Theirs)
    @Query("DELETE FROM Theirs") suspend fun dropTheirs()
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun newDay(d: Day)
    @Query("UPDATE Day SET ver=ver+1 WHERE day=:d") suspend fun bump(d: String)
    @Query("UPDATE Day SET ver=ver+1") suspend fun bumpAll()
    @Query("UPDATE Day SET sent=:v WHERE day=:d") suspend fun sent(d: String, v: Int)
    @Query("UPDATE Day SET water=MAX(0,water+:n) WHERE day=:d") suspend fun water(d: String, n: Int)
    @Query("UPDATE Day SET sleep=MIN(1440,MAX(0,sleep+:n)) WHERE day=:d") suspend fun sleep(d: String, n: Int)
    @Query("UPDATE Day SET steps=steps+:n WHERE day=:d") suspend fun steps(d: String, n: Int)
    @Query("SELECT * FROM Exercise WHERE day=:d ORDER BY id") fun exercises(d: String): Flow<List<Exercise>>
    @Query("SELECT * FROM Exercise WHERE day=:d ORDER BY id") suspend fun exerciseList(d: String): List<Exercise>
    @Insert suspend fun addExercise(e: Exercise)
    @Query("DELETE FROM Exercise WHERE id=:id") suspend fun dropExercise(id: Long)
    @Insert suspend fun addWalk(w: Walk): Long
    @Update suspend fun saveWalk(w: Walk)
    @Query("SELECT * FROM Walk WHERE day=:d AND done=1 ORDER BY start") fun walks(d: String): Flow<List<Walk>>
    @Query("SELECT * FROM Walk WHERE day=:d AND done=1 ORDER BY start") suspend fun walkList(d: String): List<Walk>
    @Query("SELECT * FROM Walk WHERE done=1 ORDER BY start DESC LIMIT 30") fun lastWalks(): Flow<List<Walk>>
    @Query("SELECT * FROM Walk WHERE done=0") suspend fun openWalks(): List<Walk>
    @Query("DELETE FROM Walk WHERE id=:id") suspend fun dropWalk(id: Long)
    @Query("DELETE FROM Point WHERE walk=:id") suspend fun dropPoints(id: Long)
    @Insert suspend fun addPoint(p: Point)
    @Query("SELECT * FROM Point WHERE walk=:id ORDER BY id") fun points(id: Long): Flow<List<Point>>
    @Query("UPDATE Walk SET seconds=:s, meters=:m, kcal=:k WHERE id=:id AND done=0") suspend fun progress(id: Long, s: Long, m: Double, k: Double)
}
/** Every change of a day goes through here, so the khata always hears about it. */
suspend fun Store.change(d: String, what: suspend Store.() -> Unit) { newDay(Day(d)); what(); bump(d) }
@Database(entities = [Food::class, Known::class, Day::class, Exercise::class, Walk::class, Point::class, Theirs::class], version = 2, exportSchema = false)
abstract class Db : RoomDatabase() { abstract fun store(): Store }
val TO_2 = object : androidx.room.migration.Migration(1, 2) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `Day` ADD COLUMN `shared` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE TABLE IF NOT EXISTS `Theirs` (`day` TEXT NOT NULL, `json` TEXT NOT NULL, PRIMARY KEY(`day`))")
    }
}

/** Settings. The pairing secret is wrapped with a key that never leaves the phone's keystore. */
class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("khata", Context.MODE_PRIVATE)
    var kg: Double
        get() = p.getFloat("kg", 0f).toDouble()
        set(v) = p.edit().putFloat("kg", v.toFloat()).apply()
    var goal: Int
        get() = p.getInt("goal", 0)
        set(v) = p.edit().putInt("goal", v).apply()
    var glasses: Int
        get() = p.getInt("glasses", 8)
        set(v) = p.edit().putInt("glasses", v).apply()
    var countSteps: Boolean
        get() = p.getBoolean("steps", false)
        set(v) = p.edit().putBoolean("steps", v).apply()
    var remind: Boolean
        get() = p.getBoolean("remind", true)
        set(v) = p.edit().putBoolean("remind", v).apply()
    var lastRaw: Long
        get() = p.getLong("raw", -1)
        set(v) = p.edit().putLong("raw", v).apply()
    val paired = MutableStateFlow(pair != null)
    /** Last sync problem, in the owner's words; empty when fine. */
    val problem = MutableStateFlow("")

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("pair", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder("pair", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()); generateKey()
        }
    }
    var pair: Pair?
        get() = read("pair")
        set(v) { keep("pair", v); paired.value = v != null }

    /** The couple: this phone's own id and token with the key only the two phones hold. */
    var duo: Pair?
        get() = read("duo")
        set(v) { keep("duo", v); duoOn.value = v != null }
    val duoOn = MutableStateFlow(duo != null)
    /** What the other phone needs to get in; kept until it has. */
    var invite: Pair?
        get() = read("invite")
        set(v) = keep("invite", v)
    /** The other phone's id, bound into everything it seals. */
    var other: String
        get() = p.getString("other", "")!!
        set(v) = p.edit().putString("other", v).apply()
    var rev: Long
        get() = p.getLong("rev", 0)
        set(v) = p.edit().putLong("rev", v).apply()
    val joined = MutableStateFlow(p.getBoolean("joined", false))
    fun join(on: Boolean) { p.edit().putBoolean("joined", on).apply(); joined.value = on }
    var name: String
        get() = p.getString("name", "")!!
        set(v) = p.edit().putString("name", v).apply()
    val mate = MutableStateFlow(p.getString("mate", "")!!)
    fun nameMate(v: String) { if (v != mate.value) { p.edit().putString("mate", v).apply(); mate.value = v } }
    var tellMe: Boolean
        get() = p.getBoolean("tell", false)
        set(v) = p.edit().putBoolean("tell", v).apply()

    private fun read(name: String): Pair? = p.getString(name, null)?.let { s ->
            try {
                val (iv, ct) = s.split(".").map(Base64.getDecoder()::decode); val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)); parsePair(String(c.doFinal(ct)))
            } catch (e: Exception) { null }
        }
    private fun keep(name: String, v: Pair?) {
        if (v == null) p.edit().remove(name).apply() else {
            val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key()); val e = Base64.getEncoder()
            p.edit().putString(name, e.encodeToString(c.iv) + "." + e.encodeToString(c.doFinal(JSONObject().put("u", v.url).put("i", v.id).put("t", v.token).put("k", v.key).toString().toByteArray()))).apply()
        }
    }
}
fun parsePair(json: String): Pair? = try {
    val j = JSONObject(json); val u = j.getString("u").trimEnd('/')
    require(u.startsWith("https://") || u.startsWith("http://localhost:")); require(Base64.getDecoder().decode(j.getString("k")).size == 32)
    Pair(u, j.getString("i"), j.getString("t"), j.getString("k"))
} catch (e: Exception) { null }
/** The code from the khata: "CM1." and URL-safe base64. */
fun readCode(code: String): Pair? = code.trim().takeIf { it.startsWith("CM1.") }?.let { try { parsePair(String(Base64.getUrlDecoder().decode(it.drop(4)))) } catch (e: Exception) { null } }

/** One day as the khata keeps it. The route stays on the phone. */
suspend fun dayJson(s: Store, d: Day, prefs: Prefs, name: String? = null): String {
    val foods = s.foodList(d.day); val walks = s.walkList(d.day); val hm = DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.US).withZone(ZoneId.systemDefault())
    fun <T> arr(l: List<T>, f: JSONObject.(T) -> Unit) = JSONArray().also { a -> l.forEach { x -> a.put(JSONObject().apply { f(x) }) } }
    return JSONObject().putOpt("name", name).put("v", 1).put("day", d.day).put("water", d.water).put("waterGoal", prefs.glasses).put("sleep", d.sleep).put("steps", d.steps).put("goal", prefs.goal)
        .put("stepKcal", if (prefs.kg > 0) stepKcal(d.steps, walks.sumOf { it.meters }, prefs.kg) else 0)
        .put("food", arr(foods) { put("meal", it.meal); put("name", it.name); put("qty", it.qty); put("kcal", it.kcal); put("protein", it.protein); put("carbs", it.carbs); put("fat", it.fat) })
        .put("exercise", arr(s.exerciseList(d.day)) { put("name", it.name); put("min", it.min); put("kcal", it.kcal) })
        .put("walks", arr(walks) { put("start", hm.format(Instant.ofEpochMilli(it.start))); put("sec", it.seconds); put("m", it.meters.roundToInt()); put("kcal", it.kcal.roundToInt()) }).toString()
}

fun JSONObject.rows(k: String): List<JSONObject> = optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
fun daySum(json: String): Sum = JSONObject(json).run {
    Sum(rows("food").sumOf { it.optInt("kcal") }, rows("walks").sumOf { it.optInt("kcal") } + rows("exercise").sumOf { it.optInt("kcal") } + optInt("stepKcal"),
        optInt("water"), optInt("sleep"), optInt("steps"), rows("walks").sumOf { it.optInt("m") }, rows("exercise").sumOf { it.optInt("min") })
}
