package com.caloriemate.ai

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.*

/** Energy cost of walking by speed, 2024 Adult Compendium of Physical Activities (level, firm ground). */
fun walkMet(kmh: Double): Double = when {
    kmh < 3.2 -> 2.3
    kmh < 4.0 -> 2.8
    kmh < 4.5 -> 3.0
    kmh < 5.6 -> 3.8
    kmh < 6.4 -> 4.8
    kmh < 7.2 -> 5.5
    kmh < 8.0 -> 7.0
    else -> 8.5
}
fun kcal(met: Double, kg: Double, seconds: Double) = met * kg * seconds / 3600

/** Steps taken outside recorded walks, at about 0.7 m a step and an easy 4 km/h. */
fun stepKcal(steps: Int, walkedMeters: Double, kg: Double): Int {
    val meters = max(0.0, steps * 0.7 - walkedMeters)
    return kcal(2.8, kg, meters / (4000.0 / 3600)).roundToInt()
}

fun metersBetween(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
    val dLat = Math.toRadians(bLat - aLat); val dLon = Math.toRadians(bLon - aLon)
    val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(aLat)) * cos(Math.toRadians(bLat)) * sin(dLon / 2).pow(2)
    return 2 * 6371000 * asin(min(1.0, sqrt(h)))
}

/**
 * Turns noisy GPS fixes into distance, moving time and calories. Fixes are smoothed first and only a move clearly
 * larger than the noise counts, so standing still adds next to nothing and noise does not lengthen a walk.
 */
class Tracker(private val kg: Double) {
    private class Fix(val lat: Double, val lon: Double, val at: Long)
    var meters = 0.0; private set
    var movingSeconds = 0.0; private set
    var burned = 0.0; private set
    var speed = 0.0; private set // smoothed, m/s
    var lat = 0.0; private set // smoothed position
    var lon = 0.0; private set
    private var raw: Fix? = null
    private var last: Fix? = null
    private var jumps = 0

    /** @return true when the smoothed position has become a new point of the route. */
    fun add(newLat: Double, newLon: Double, accuracy: Float, at: Long): Boolean {
        if (accuracy > 30f) return false
        val now = Fix(newLat, newLon, at); val before = raw; val from = last
        if (before == null || from == null) { raw = now; last = now; lat = newLat; lon = newLon; return true }
        val gap = (at - before.at) / 1000.0
        if (gap <= 0) return false
        if (metersBetween(before.lat, before.lon, newLat, newLon) / gap > 7 + accuracy / gap) {
            // A ride or a wild fix. If it lasts, go on from the new place without counting the way there.
            if (++jumps >= 4) { raw = now; last = now; lat = newLat; lon = newLon; jumps = 0; speed = 0.0 }
            return false
        }
        jumps = 0; raw = now
        val a = 1 - 0.65.pow(gap / 2)
        lat += a * (newLat - lat); lon += a * (newLon - lon)
        val d = metersBetween(from.lat, from.lon, lat, lon); val dt = (at - from.at) / 1000.0
        if (d < max(8.0, min(accuracy, 20f).toDouble())) { if (dt > 30) speed = 0.0; return false }
        last = Fix(lat, lon, at)
        val v = d / dt
        if (v < 0.5) { speed = 0.0; return false } // drift while standing
        speed = if (speed == 0.0) v else speed * 0.6 + v * 0.4
        meters += d; movingSeconds += dt; burned += kcal(walkMet(speed * 3.6), kg, dt)
        return true
    }
}

/** What the khata's connect screen hands over: address, this phone's token and the key only the two share. */
data class Pair(val url: String, val id: String, val token: String, val key: String)

object Seal {
    private val rnd = java.security.SecureRandom()
    /** AES-256-GCM. The phone's id and the date are bound in, so a day cannot be passed off as another. */
    fun lock(key: String, id: String, day: String, text: String): kotlin.Pair<String, String> {
        val iv = ByteArray(12).also(rnd::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(Base64.getDecoder().decode(key), "AES"), GCMParameterSpec(128, iv))
        c.updateAAD("$id|$day".toByteArray())
        val e = Base64.getEncoder()
        return e.encodeToString(iv) to e.encodeToString(c.doFinal(text.toByteArray()))
    }
    fun open(key: String, id: String, day: String, iv: String, ct: String): String {
        val d = Base64.getDecoder(); val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(d.decode(key), "AES"), GCMParameterSpec(128, d.decode(iv)))
        c.updateAAD("$id|$day".toByteArray())
        return String(c.doFinal(d.decode(ct)))
    }
    fun newKey(): String = Base64.getEncoder().encodeToString(ByteArray(32).also(rnd::nextBytes))
    fun hex(bytes: Int) = ByteArray(bytes).also(rnd::nextBytes).joinToString("") { "%02x".format(it) }
}

/** What a day still lacks. The afternoon meal is optional, so it is never asked for. */
fun missing(meals: Set<String>, water: Int, sleep: Int): List<String> =
    listOf("সকাল", "দুপুর", "রাত").filter { it !in meals } + listOfNotNull(if (water == 0) "পানি" else null, if (sleep == 0) "ঘুম" else null)
fun missingName(m: String) = when (m) { "সকাল" -> "সকালের খাবার"; "দুপুর" -> "দুপুরের খাবার"; "রাত" -> "রাতের খাবার"; else -> m }
val ASK_AT: java.time.LocalTime = java.time.LocalTime.of(23, 30)
/** The next half past eleven at night that is still ahead. */
fun nextAsk(now: java.time.LocalDateTime): java.time.LocalDateTime = now.toLocalDate().atTime(ASK_AT).let { if (it.isAfter(now)) it else it.plusDays(1) }

/** One day in numbers, the same for the owner and for the other phone. */
data class Sum(val eaten: Int = 0, val burned: Int = 0, val water: Int = 0, val sleep: Int = 0, val steps: Int = 0, val meters: Int = 0, val sport: Int = 0) { val empty get() = this == Sum() }
/** The mean of the days that have something written; a day left out is not a zero. */
fun mean(l: List<Int>): Int? = l.filter { it > 0 }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
/** A round number at or above the largest bar, with a round half. */
fun ceiling(v: Int): Int { if (v <= 4) return 4; var p = 1; while (p * 10 <= v) p *= 10; return (if (p == 1) listOf(6, 8, 10) else listOf(1, 2, 3, 4, 5, 6, 8, 10)).map { it * p }.first { it >= v } }
const val MSG_SECONDS = 300

private val digits = "০১২৩৪৫৬৭৮৯"
fun bn(v: Any) = v.toString().map { if (it in '0'..'9') digits[it - '0'] else it }.joinToString("")
fun latin(s: String) = s.map { val i = digits.indexOf(it); if (i >= 0) '0' + i else it }.joinToString("")
fun foodKey(s: String) = latin(s.lowercase()).replace(Regex("[\\s,।.]+"), " ").trim()
fun hours(min: Int) = listOfNotNull(if (min >= 60) "${bn(min / 60)} ঘণ্টা" else null, if (min % 60 > 0 || min == 0) "${bn(min % 60)} মিনিট" else null).joinToString(" ")
fun km(m: Double) = bn("%.2f".format(java.util.Locale.US, m / 1000)) + " কিমি"
fun clock(s: Long) = bn(if (s >= 3600) "%d:%02d:%02d".format(java.util.Locale.US, s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(java.util.Locale.US, s / 60, s % 60))
