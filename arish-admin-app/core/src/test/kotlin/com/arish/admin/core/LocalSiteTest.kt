package com.arish.admin.core

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import java.util.Base64
import kotlin.test.*

class MemoryCookies : CookieJar {
    val all = mutableMapOf<String, Cookie>()
    override fun loadForRequest(url: HttpUrl) = synchronized(all) { all.values.filter { it.matches(url) } }
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = synchronized(all) { cookies.forEach { all[it.name] = it } }
}

/** Runs against a LOCAL copy of the site (see README). Skipped when ARISH_TEST_URL is unset. */
class LocalSiteTest {
    private val site = System.getProperty("arish.testUrl").orEmpty()
    private val jar = MemoryCookies()
    private val api by lazy { AdminApi(site, jar) { Credentials("admin", "local-pass") } }
    private val png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")

    @BeforeEach fun local() {
        assumeTrue(site.isNotEmpty())
        check(HttpHost.isLocal(site)) { "These tests change data. Refusing to run against $site" }
    }
    private object HttpHost { fun isLocal(u: String) = Regex("^http://(127\\.0\\.0\\.1|localhost)(:\\d+)?/?").containsMatchIn(u) }

    private fun order(code: String) = api.orders(OrderFilter(query = code)).orders.single()
    private fun stock(id: Int) = api.products(ProductFilter(sort = "title")).products.single { it.id == id }.stock
    private fun ProductForm.with(vararg v: Pair<String, String>) = v.toMap().let { m ->
        copy(sections = sections.map { s -> s.copy(fields = s.fields.map { f -> m[f.name]?.let { f.copy(value = it) } ?: f }) })
    }

    @Test fun `wrong password is reported`() {
        val bad = AdminApi(site, MemoryCookies()) { null }
        assertFailsWith<AdminException.BadCredentials> { bad.login(Credentials("admin", "nope")) }
        assertFailsWith<AdminException.NotLoggedIn> { bad.orders() }
    }

    @Test fun `lists filters and pages orders`() {
        val p = api.orders()
        assertEquals(20, p.orders.size); assertEquals(3, p.pages); assertEquals(45, p.total)
        assertEquals(7, p.statuses.size); assertEquals(13, p.tabs.size)
        assertEquals(2, api.orders(OrderFilter(page = 2)).page)
        val packed = api.orders(OrderFilter(status = "packed")).orders
        assertTrue(packed.isNotEmpty() && packed.all { it.status == "packed" })
        assertEquals(emptyList(), api.orders(OrderFilter(query = "zzz-none")).orders)
    }

    @Test fun `reads one order fully`() {
        val o = order("AR-2612-00044")
        assertEquals("গ্রাহক 44", o.customer); assertEquals("9876500044", o.phone)
        assertEquals("44 Park Street & Co", o.detailFields.single { it.name == "ship_address" }.value)
        assertEquals(10 + 1, o.detailFields.size)
        assertEquals("TrxID: TX44", o.payInfo); assertEquals(PanelState.BLOCKED, o.panel)
        assertEquals(1, o.items.size); assertTrue(o.sums.any { it.first == "Total" && it.second == o.total })
        assertEquals(4, o.moneyFields.size); assertEquals(3, o.fulfilFields.size)
        assertTrue("PIN Code: 700044" in o.addressBlock)
    }

    @Test fun `status money courier and details`() {
        val o = order("AR-2612-00036")
        assertEquals("pending", o.status)
        val (r, o2) = api.setStatus(o, "confirm")
        assertTrue(r.ok, r.message); assertEquals("confirmed", o2!!.status)
        val (m, o3) = api.saveMoney(o2, mapOf("discount" to "50", "advance_amount" to "100"))
        assertTrue(m.ok, m.message); assertTrue(o3!!.sums.any { it.first == "Due" })
        val (f, o4) = api.saveFulfilment(o3, mapOf("courier" to "ডাক", "tracking_no" to "T&1=2", "admin_note" to "a\nb"))
        assertTrue(f.ok)
        assertEquals(listOf("ডাক", "T&1=2", "a\nb"), o4!!.fulfilFields.map { it.value })
        val (d, o5) = api.saveDetails(o4, mapOf("cust_name" to "নতুন নাম"))
        assertTrue(d.ok); assertEquals("নতুন নাম", o5!!.customer)
        assertEquals("Kolkata", o5.detailFields.single { it.name == "addr_district" }.value)
        val (bad, _) = api.saveDetails(o5, mapOf("cust_phone" to "1"))
        assertFalse(bad.ok); assertTrue("invalid" in bad.message)
    }

    @Test fun `cancel restocks once and hides cancel`() {
        val o = order("AR-2612-00042") // 1 copy of book 1
        val before = stock(1)
        val (r, o2) = api.cancelOrder(o, "customer asked")
        assertTrue(r.ok); assertEquals("cancelled", o2!!.status); assertFalse(o2.canCancel)
        assertEquals(before + 1, stock(1))
    }

    @Test fun `panel push happens once`() {
        val o = order("AR-2612-00030")
        assertEquals(PanelState.SENDABLE, o.panel)
        val (r, o2) = api.sendToPanel(o)
        assertTrue(r.ok, r.message); assertEquals(PanelState.SENT, o2!!.panel)
        val (again, _) = api.sendToPanel(o)
        assertFalse(again.ok); assertTrue("not sent again" in again.message)
    }

    @Test fun `editing a book keeps every other field`() {
        val f = api.productForm(1)
        assertEquals("লাইন ১\nলাইন <b>২</b> & \"উদ্ধৃতি\"", f.fields.single { it.name == "description" }.value)
        val (r, id) = api.saveProduct(f.with("price" to "555"), emptyList())
        assertTrue(r.ok, r.message); assertEquals(1, id)
        val g = api.productForm(1)
        val ignore = setOf("price", "csrf")
        assertEquals(f.fields.filter { it.name !in ignore }, g.fields.filter { it.name !in ignore })
        assertEquals("555", g.fields.single { it.name == "price" }.value)
        assertEquals(2, g.fields.count { it.name == "remove_gallery[]" && it.imageUrl.startsWith(site) })
    }

    @Test fun `adds a book with cover gallery and stock then deletes it`() {
        val blank = api.productForm(0)
        val cat = blank.fields.single { it.name == "category_id" }.options.last().value
        val (bad, _) = api.saveProduct(blank, emptyList())
        assertFalse(bad.ok); assertTrue("title is required" in bad.message, bad.message)
        val files = listOf(UploadFile("cover", "c.png", "image/png", png),
            UploadFile("gallery[]", "1.png", "image/png", png), UploadFile("gallery[]", "2.png", "image/png", png))
        val (r, id) = api.saveProduct(blank.with("title_bn" to "অ্যাপ টেস্ট বই", "price" to "250", "stock_qty" to "7", "category_id" to cat), files)
        assertTrue(r.ok, r.message); assertTrue(id > 3)
        val p = api.products(ProductFilter(query = "অ্যাপ টেস্ট")).products.single()
        assertEquals(7, p.stock); assertTrue(p.active); assertTrue("cover-" in p.imageUrl)
        assertEquals(2, api.productForm(id).fields.count { it.name == "remove_gallery[]" })
        assertTrue(api.adjustStock(id, -3, "test").ok); assertEquals(4, stock(id))
        assertTrue(api.toggleVisible(id).ok)
        assertFalse(api.products(ProductFilter(query = "অ্যাপ টেস্ট")).products.single().active)
        val (notImg, _) = api.saveProduct(api.productForm(id), listOf(UploadFile("cover", "x.jpg", "image/jpeg", "no".toByteArray())))
        assertFalse(notImg.ok)
        assertTrue(api.deleteProduct(id).ok)
        assertEquals(0, api.products(ProductFilter(query = "অ্যাপ টেস্ট")).total)
    }

    @Test fun `expired session signs in again and applies a change exactly once`() {
        val before = stock(2)
        jar.all.clear()
        assertTrue(api.adjustStock(2, 1, "after expiry").ok)
        assertEquals(before + 1, stock(2))
    }
}
