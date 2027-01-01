package com.caloriemate.ai

import org.junit.Assert.*
import org.junit.Test
import java.util.Base64
import java.util.Random
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class CalcTest {
    private val perMeter = 1 / 111195.0
    @Test fun steadyWalk() { // 30 min at 5 km/h with 4 m of noise
        val t = Tracker(70.0); val r = Random(1); var at = 0L; var m = 0.0
        while (at <= 1800_000) { t.add(23.0 + (m + r.nextGaussian() * 1.5) * perMeter, 90.0 + r.nextGaussian() * 1.5 * perMeter, 8f, at); at += 2000; m += 5000.0 / 1800 * 1 }
        assertEquals(2500.0, t.meters, 100.0); assertEquals(1800.0, t.movingSeconds, 60.0); assertEquals(133.0, t.burned, 16.0)
    }
    @Test fun standingStillIsNotAWalk() {
        val t = Tracker(70.0); val r = Random(2)
        for (i in 0..900) t.add(23.0 + r.nextGaussian() * 2 * perMeter, 90.0 + r.nextGaussian() * 2 * perMeter, 12f, i * 2000L)
        assertTrue("drift ${t.meters}", t.meters < 60)
    }
    @Test fun aRideIsNotCounted() {
        val t = Tracker(70.0); for (i in 0..60) t.add(23.0 + i * 30 * perMeter, 90.0, 5f, i * 2000L) // 54 km/h
        assertTrue("ride ${t.meters}", t.meters < 20)
    }
    @Test fun jumpsAndPoorFixesIgnored() {
        val t = Tracker(70.0)
        t.add(23.0, 90.0, 5f, 0); assertFalse(t.add(23.01, 90.0, 5f, 2000)); assertFalse(t.add(23.0001, 90.0, 80f, 9000)); assertEquals(0.0, t.meters, 0.0)
    }
    @Test fun metGrowsWithSpeed() { var last = 0.0; for (v in 1..9) { assertTrue(walkMet(v.toDouble()) >= last); last = walkMet(v.toDouble()) }; assertEquals(3.8, walkMet(5.0), 0.0) }
    @Test fun walkedStepsCountOnce() { assertEquals(0, stepKcal(1000, 700.0, 70.0)); assertTrue(stepKcal(5000, 700.0, 70.0) > 100) }
    @Test fun boxOpensOnlyForItsDay() {
        val key = Base64.getEncoder().encodeToString(ByteArray(32) { 7 }); val (iv, ct) = Seal.lock(key, "app1", "2026-01-02", "ভাত")
        fun open(aad: String): String { val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(2, SecretKeySpec(ByteArray(32) { 7 }, "AES"), GCMParameterSpec(128, Base64.getDecoder().decode(iv))); c.updateAAD(aad.toByteArray()); return String(c.doFinal(Base64.getDecoder().decode(ct))) }
        assertEquals("ভাত", open("app1|2026-01-02")); assertThrows(Exception::class.java) { open("app1|2026-01-03") }
    }
    @Test fun whatADayLacks() {
        assertEquals(listOf("সকাল", "দুপুর", "রাত", "পানি", "ঘুম"), missing(emptySet(), 0, 0)); assertEquals(listOf("দুপুর", "ঘুম"), missing(setOf("সকাল", "রাত"), 3, 0))
        assertEquals(emptyList<String>(), missing(setOf("সকাল", "দুপুর", "রাত"), 1, 30))
    }
    @Test fun asksAtHalfPastEleven() {
        fun next(s: String) = nextAsk(java.time.LocalDateTime.parse(s)).toString()
        assertEquals("2026-12-31T23:30", next("2026-12-31T08:00")); assertEquals("2027-01-01T23:30", next("2026-12-31T23:30")); assertEquals("2027-01-01T23:30", next("2027-01-01T00:10"))
    }
    @Test fun bengali() { assertEquals("২ রুটি", bn("2 রুটি")); assertEquals(foodKey("২টা  রুটি, ডিম"), foodKey("2টা রুটি ডিম।")); assertEquals("৭ ঘণ্টা ৩০ মিনিট", hours(450)); assertEquals("০ মিনিট", hours(0)) }
    @Test fun sealedForTheOther() {
        val k = Seal.newKey(); val (iv, ct) = Seal.lock(k, "duo|app-1", "2026-12-01", "ভালো")
        assertEquals("ভালো", Seal.open(k, "duo|app-1", "2026-12-01", iv, ct))
        assertThrows(Exception::class.java) { Seal.open(k, "duo|app-2", "2026-12-01", iv, ct) }
        assertThrows(Exception::class.java) { Seal.open(Seal.newKey(), "duo|app-1", "2026-12-01", iv, ct) }
        assertEquals(64, Seal.hex(32).length)
    }
    @Test fun weekNumbers() {
        assertNull(mean(listOf(0, 0))); assertEquals(1500, mean(listOf(1000, 0, 2000)))
        assertEquals(listOf(4, 6, 10, 20, 2000, 2000, 3000, 20000), listOf(3, 5, 10, 11, 1999, 2000, 2001, 10400).map(::ceiling))
    }
}
