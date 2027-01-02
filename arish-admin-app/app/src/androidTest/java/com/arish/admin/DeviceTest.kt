package com.arish.admin

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.arish.admin.core.Credentials
import com.arish.admin.core.FormField
import com.arish.admin.core.FormSection
import com.arish.admin.core.Product
import com.arish.admin.core.ProductForm
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Things only a real Android system can prove. Needs no website and no network. */
@RunWith(AndroidJUnit4::class)
class DeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val book = Product(1, "বই", "", "", "₹ 1", "", 12, "", "0", true, false, "", "")

    @Test fun stockDialogReducesStock() {
        var got: Pair<Int, String>? = null
        ui.setContent { MaterialTheme { StockDialog(book, {}) { d, r -> got = d to r } } }
        ui.onNodeWithText("Add stock").assertIsNotEnabled()
        ui.onNodeWithText("Copies").performTextInput("৫")
        ui.onNodeWithText("Reduce").performClick()
        ui.onNodeWithText("In stock now: 12 → 7").assertExists()
        ui.onNodeWithText("Reduce stock").performClick()
        assertEquals(-5 to "Reduced from app", got)
    }

    @Test fun confirmOverAFocusedForm() {
        var open by mutableStateOf(false); var yes = false
        ui.setContent {
            MaterialTheme {
                Column { FieldEditor(FormField("a", "Title", FormField.Type.TEXT)) {} }
                if (open) Confirm("Discard changes?", "text", "Discard", { open = false }) { yes = true }
            }
        }
        ui.onNodeWithText("Title").performClick(); open = true
        ui.onNodeWithText("Discard").performClick()
        ui.onNodeWithText("Discard changes?").assertDoesNotExist(); assertTrue(yes)
    }

    /** A filled-in edit form must settle, scroll, accept changes and still offer Save. */
    @Test fun editFormWithAFilledInBook() {
        val vm = AdminVm(context.applicationContext as ArishApp)
        fun f(n: String, l: String, t: FormField.Type = FormField.Type.TEXT, v: String = "", img: String = "") = FormField(n, l, t, v, imageUrl = img)
        val cats = listOf(FormField.Option("1", "গল্প"), FormField.Option("2", "কবিতা"))
        vm.form.data = ProductForm(1, listOf(
            FormSection("Basic", listOf(
                f("id", "", FormField.Type.HIDDEN, "1"), f("title_bn", "Title (Bengali)", v = "“উচ্চতর গণিত” প্রথম খণ্ড — সম্পূর্ণ নতুন সংস্করণ ২০২৭"),
                f("category_id", "Category", FormField.Type.SELECT, "2").copy(options = cats),
                f("short_desc", "Short description", FormField.Type.MULTILINE, "বাংলা বর্ণনা। ".repeat(30)),
                f("price", "Sale price (MRP)", FormField.Type.NUMBER, "250"), f("stock_qty", "Stock quantity", FormField.Type.NUMBER, "12"),
                f("is_active", "Show on shop", FormField.Type.CHECKBOX).copy(checked = true))),
            FormSection("Images & Sample", listOf(f("cover", "Cover", FormField.Type.FILE),
                f("gallery", "Gallery", FormField.Type.FILE).copy(multiple = true),
                f("remove_gallery[]", "Remove", FormField.Type.CHECKBOX, "a"), f("remove_gallery[]", "Remove", FormField.Type.CHECKBOX, "b"))),
        ))
        ui.setContent { MaterialTheme { BookFormScreen(vm, 1) } }
        ui.onNodeWithText("Essentials").assertExists()
        ui.onNodeWithText("Save changes").assertIsNotEnabled()
        ui.onNodeWithText("কবিতা").performScrollTo().performClick(); ui.onNodeWithText("গল্প").performClick()
        ui.onNodeWithText("Images & Sample").performScrollTo().performClick()
        ui.onAllNodesWithText("Remove").assertCountEquals(2)
        // performScrollTo would only move the sideways row of images; swipe the page itself to its end.
        repeat(3) { ui.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeUp() } }
        ui.onAllNodesWithText("Remove").onFirst().assertIsDisplayed().performClick()
        ui.onNodeWithText("Keep").assertExists()
        ui.onNodeWithText("Stock quantity").performScrollTo().performTextReplacement("১৫")
        ui.onNodeWithText("Save changes").assertIsEnabled()
        ui.runOnIdle {
            assertEquals(setOf("category_id" to "1", "stock_qty" to "15", "remove_gallery[]" to "a"), vm.edits.values.map { it.name to it.value }.toSet())
        }
    }

    @Test fun passwordSurvivesTheRealKeystoreEncrypted() {
        val s = Store(context)
        s.credentials = Credentials("u", "গোপন-pass")
        assertEquals("গোপন-pass", Store(context).credentials!!.password)
        assertTrue("pass" !in context.getSharedPreferences("arish", 0).getString("pass", "")!!)
        s.credentials = null; assertNull(s.credentials)
    }

    @Test fun sessionCookieIsSharedWithTheWebView() {
        val u = "https://example.com/admin.php".toHttpUrl()
        WebViewCookies.saveFromResponse(u, listOf(Cookie.parse(u, "PHPSESSID=abc; path=/; secure; HttpOnly")!!))
        assertEquals("abc", WebViewCookies.loadForRequest(u).single { it.name == "PHPSESSID" }.value)
    }

    @Test fun appStartsAtSignIn() {
        Store(context).credentials = null
        ActivityScenario.launch(MainActivity::class.java).use { it.onActivity { a -> assertTrue(!a.isFinishing) } }
    }
}
