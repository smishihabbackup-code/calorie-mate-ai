package com.arish.admin

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.arish.admin.core.Credentials
import com.arish.admin.core.OrderFilter
import com.arish.admin.core.ProductFilter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Random

/**
 * Dialogs are covered by DeviceTest on an emulator: under Robolectric a stock Material dialog
 * combined with a text field never reports idle.
 *
 * Drives the real screens against a LOCAL copy of the site. Skipped unless built with -ParishSite=http://127.0.0.1:…
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xhdpi")
class AppFlowTest {
    @get:Rule val ui = createEmptyComposeRule()
    private lateinit var screen: ActivityScenario<MainActivity>
    private val app get() = ApplicationProvider.getApplicationContext<ArishApp>()

    @Before fun setUp() {
        assumeTrue(BuildConfig.SITE.startsWith("http://127.0.0.1"))
        FakeKeystore.install()
        // androidx keeps the first Application of the process; a test run creates one per test.
        androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory::class.java.declaredFields
            .single { it.name.equals("sInstance", true) || it.name == "_instance" }.apply { isAccessible = true }.set(null, null)
        app.store.credentials = null; app.store.lastSeenOrder = 0
        androidx.test.espresso.IdlingPolicies.setMasterPolicyTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    private fun shot(name: String) {
        val dir = System.getProperty("shots").orEmpty(); if (dir.isEmpty()) return
        screen.onActivity { a ->
            val v = a.window.decorView
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(b))
            File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    private fun await(text: String) = try {
        ui.waitUntil(20_000) { ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: ComposeTimeoutException) {
        shot("failed"); throw AssertionError("Never saw \"$text\". See failed.png", e)
    }
    private fun gone(text: String) = ui.waitUntil(20_000) { ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isEmpty() }
    private fun signIn() { app.store.credentials = Credentials("admin", "local-pass") }

    @Test fun signInThenProcessAnOrder() {
        ActivityScenario.launch(MainActivity::class.java).also { screen = it }.use {
            await("Username")
            ui.onNodeWithText("Username").performTextInput("admin")
            ui.onNodeWithText("Password").performTextInput("wrong")
            ui.onNodeWithText("Sign in").performClick()
            await("Wrong username or password"); shot("1-signin")
            ui.onNodeWithText("Password").performTextReplacement("local-pass")
            ui.onNodeWithText("Sign in").performClick()
            await("45 orders"); shot("2-orders")
            assertNotEquals("local-pass", app.getSharedPreferences("arish", 0).getString("pass", ""))
            ui.onNodeWithText("Order no., name, mobile, tracking").performTextInput("AR-2612-00045")
            await("1 orders")
            ui.onAllNodesWithText("গ্রাহক 45").onFirst().performClick()
            await("Change status"); shot("3-order")
            ui.onNodeWithText("Confirm").performClick()
            await("Order status updated"); gone("Updating")
            assertEquals("confirmed", app.api.orders(OrderFilter(query = "AR-2612-00045")).orders.single().status)
            ui.onNodeWithText("Courier and note").performScrollTo().performClick()
            ui.onNodeWithText("Courier").performScrollTo().performTextInput("DTDC"); shot("4-courier")
            ui.onNodeWithText("Save").performScrollTo().performClick()
            await("Courier and note saved")
            assertEquals("DTDC", app.api.orders(OrderFilter(query = "AR-2612-00045")).orders.single().fulfilFields[0].value)
        }
    }

    @Test fun publishABook() {
        signIn()
        ActivityScenario.launch(MainActivity::class.java).also { screen = it }.use {
            await("45 orders")
            ui.onNodeWithText("Add book").performClick()
            await("Essentials"); shot("5-add-book")
            ui.onNodeWithText("Publish book").assertIsNotEnabled()
            ui.onNodeWithText("Title (Bengali) *").performTextInput("স্ক্রিন টেস্ট বই")
            ui.onNodeWithText("Publish book").performClick(); await("Enter the sale price")
            ui.onNodeWithText("Sale price (MRP) *").performScrollTo().performTextInput("২৫০")
            ui.onNodeWithText("Stock quantity").performScrollTo().performTextInput("12")
            ui.onNodeWithText("Publish book").performClick()
            await("Book added successfully")
            ui.onNodeWithText("Books").performClick()
            await("স্ক্রিন টেস্ট বই"); gone("Saving"); shot("6-books")
            val p = app.api.products(ProductFilter(query = "স্ক্রিন টেস্ট")).products.single()
            assertEquals(12, p.stock); assertEquals("₹ 250", p.price); assertTrue(p.active)
            app.api.deleteProduct(p.id)
            ui.onNodeWithText("More").performClick(); await("Panel Transfers"); shot("7-more")
        }
    }

    @Test fun editFormShowsCurrentImages() {
        signIn()
        ActivityScenario.launch(MainActivity::class.java).also { screen = it }.use {
            await("45 orders")
            ui.onNodeWithText("Books").performClick(); await("গল্পগুচ্ছ")
            ui.onNodeWithText("উচ্চতর গণিত", substring = true).performClick(); await("Essentials"); shot("8-edit")
            ui.onNodeWithText("Images & Sample").performScrollTo().performClick()
            ui.onAllNodesWithText("Remove").assertCountEquals(2)
            ui.onAllNodesWithText("Remove").onFirst().performScrollTo().performClick(); shot("9-gallery")
            ui.onNodeWithText("Keep").assertExists()
        }
    }

    @Test fun watcherNotifiesOnlyAboutNewOrders() = runBlocking {
        signIn(); shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val nm = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        suspend fun run() = assertEquals(ListenableWorker.Result.success(), TestListenableWorkerBuilder<OrderWatcher>(app).build().doWork())
        run(); assertEquals(0, nm.size()); assertEquals(45, app.store.lastSeenOrder)
        app.store.lastSeenOrder = 43; run()
        assertEquals("2 new orders", nm.allNotifications.single().extras.getString("android.title"))
        run(); assertEquals(1, nm.size())
    }

    @Test fun hugePhotosAreShrunkBelowTheSiteLimit() {
        val big = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        val r = Random(1); val px = IntArray(4000) { 0 }
        for (y in 0 until 3000) { for (x in px.indices) px[x] = r.nextInt() or (0xFF shl 24); big.setPixels(px, 0, 4000, 0, y, 4000, 1) }
        val f = File(app.cacheDir, "big.jpg").apply { outputStream().use { big.compress(Bitmap.CompressFormat.JPEG, 95, it) } }
        assertTrue(f.length() > 4 * 1024 * 1024)
        val u = Images.photo(app, Uri.fromFile(f), "cover", 1)
        assertTrue("was ${u.bytes.size}", u.bytes.size < 4 * 1024 * 1024)
        val o = BitmapFactory.decodeByteArray(u.bytes, 0, u.bytes.size)
        assertEquals(1800, maxOf(o.width, o.height)); assertEquals(1350, minOf(o.width, o.height))
    }
}
