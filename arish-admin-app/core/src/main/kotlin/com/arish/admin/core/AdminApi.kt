package com.arish.admin.core

import okhttp3.ConnectionPool
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

class Credentials(val username: String, val password: String)

/**
 * Talks to the website through the very same pages and forms a browser uses, so every
 * change goes through the site's own login, CSRF check, validation and activity log.
 * Nothing has to be installed on the website for this to work.
 *
 * All calls block; run them off the main thread.
 */
class AdminApi(
    baseUrl: String,
    cookies: CookieJar,
    private val credentials: () -> Credentials?,
) {
    private val base: HttpUrl = baseUrl.trimEnd('/').plus("/").toHttpUrl()

    private val reader = OkHttpClient.Builder()
        .cookieJar(cookies)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    // A write must never be sent twice (stock would change twice, an order would reach the
    // Panel twice), so: no silent retries, and a fresh connection each time.
    private val writer = reader.newBuilder()
        .retryOnConnectionFailure(false)
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .writeTimeout(120, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    @Volatile private var csrf: String? = null
    private val loginLock = Any()

    private class Page(val doc: Document, val redirected: Boolean)

    // ── session ──────────────────────────────────────────────────────────

    fun login(c: Credentials) = synchronized(loginLock) {
        val first = fetch(url("admin_login.php"))
        if (!Parsers.isLogin(first.doc)) { csrf = Parsers.csrf(first.doc); return@synchronized }
        val token = Parsers.csrf(first.doc) ?: throw AdminException.Unreadable("sign-in page")
        val body = FormBody.Builder().add("csrf", token).add("username", c.username).add("password", c.password).build()
        val page = send(url("admin_login.php"), body)
        if (Parsers.isLogin(page.doc)) {
            val why = page.doc.selectFirst(".notice")?.text().orEmpty()
            throw AdminException.BadCredentials(why.ifEmpty { "Could not sign in." })
        }
        csrf = Parsers.csrf(page.doc)
    }

    fun logout() {
        runCatching { postForm("admin.php", listOf("act" to "logout")) }
        csrf = null
    }

    /** Makes sure the session cookie is valid, e.g. before showing a page in the web view. */
    fun ensureSession() { get("admin_product_edit.php") }

    // ── orders ───────────────────────────────────────────────────────────

    fun orders(f: OrderFilter = OrderFilter()): OrdersPage = Parsers.orders(
        get("admin.php", "status" to f.status, "q" to f.query, "day" to f.day, "pg" to f.page.toString())
    )

    fun setStatus(o: Order, act: String) = orderPost(o, "act" to act)
    fun cancelOrder(o: Order, reason: String) = orderPost(o, "act" to "cancel", "reason" to reason)
    fun sendToPanel(o: Order) = orderPost(o, "act" to "push_panel")
    fun saveDetails(o: Order, values: Map<String, String>) = saveFields(o, "details", o.detailFields, values)
    fun saveMoney(o: Order, values: Map<String, String>) = saveFields(o, "money", o.moneyFields, values)
    fun saveFulfilment(o: Order, values: Map<String, String>) = saveFields(o, "fulfil", o.fulfilFields, values)

    private fun saveFields(o: Order, act: String, fields: List<FormField>, values: Map<String, String>): Pair<ActionResult, Order?> {
        if (fields.isEmpty()) throw AdminException.Unreadable("order")
        return orderPost(o, "act" to act, *fields.map { it.name to browserText(values[it.name] ?: it.value) }.toTypedArray())
    }

    /** Returns what the site said plus the order as it now stands. */
    private fun orderPost(o: Order, vararg fields: Pair<String, String>): Pair<ActionResult, Order?> {
        // `ret` is where the site sends us back to: ask for just this order.
        val ret = "?q=" + o.code
        val page = postForm("admin.php", listOf("id" to o.id.toString(), "ret" to ret) + fields)
        val fresh = runCatching { Parsers.orders(page.doc).orders.firstOrNull { it.id == o.id } }.getOrNull()
        return result(page) to fresh
    }

    // ── books ────────────────────────────────────────────────────────────

    fun products(f: ProductFilter = ProductFilter()): ProductsPage = Parsers.products(
        get("admin_products.php", "q" to f.query, "cat" to f.category, "sort" to f.sort, "pg" to f.page.toString())
    )

    fun toggleVisible(id: Int) = productPost(id, "toggle")
    fun toggleFeatured(id: Int) = productPost(id, "feature")
    fun deleteProduct(id: Int) = productPost(id, "delete")
    private fun productPost(id: Int, act: String) =
        result(postForm("admin_products.php", listOf("act" to act, "id" to id.toString())))

    fun adjustStock(id: Int, delta: Int, reason: String) = result(
        postForm("admin_stock.php", listOf("act" to "adjust", "id" to id.toString(), "delta" to delta.toString(), "reason" to reason))
    )

    /** id 0 = an empty form for a new book. */
    fun productForm(id: Int): ProductForm =
        Parsers.productForm(get("admin_product_edit.php", "id" to if (id == 0) "" else id.toString()), id)

    /** Saves a book. Returns the result and the book's id (0 if it was not saved). */
    fun saveProduct(form: ProductForm, files: List<UploadFile>): Pair<ActionResult, Int> {
        val page = post(url("admin_product_edit.php", "id" to if (form.isNew) "" else form.id.toString())) { token ->
            MultipartBody.Builder().setType(MultipartBody.FORM).apply {
                for (f in form.fields) when (f.type) {
                    FormField.Type.FILE -> files.filter { it.fieldName == f.name }.forEach {
                        addFormDataPart(f.name, it.fileName, it.bytes.toRequestBody(it.mime.toMediaTypeOrNull()))
                    }
                    FormField.Type.CHECKBOX -> if (f.checked) addFormDataPart(f.name, f.value)
                    else -> addFormDataPart(f.name, if (f.name == "csrf") token else browserText(f.value))
                }
            }.build()
        }
        val res = result(page)
        if (!res.ok) return res to 0
        val id = Regex("[?&]id=(\\d+)").find(page.doc.location())?.groupValues?.get(1)?.toIntOrNull() ?: form.id
        return res to id
    }

    // ── plumbing ─────────────────────────────────────────────────────────

    fun url(path: String, vararg q: Pair<String, String>): HttpUrl =
        base.newBuilder().addPathSegments(path).apply {
            q.filter { it.second.isNotEmpty() }.forEach { addQueryParameter(it.first, it.second) }
        }.build()

    /** Browsers submit line breaks as CRLF; do the same so the stored text does not change shape. */
    private fun browserText(s: String) = s.replace("\r\n", "\n").replace("\n", "\r\n")

    private fun result(p: Page): ActionResult {
        val n = Parsers.notice(p.doc)
        // The site redirects after every change it accepts, and re-renders the form when it does not.
        val ok = p.redirected && n?.first !in setOf("danger", "warn", "urgent")
        return ActionResult(ok, n?.second ?: if (ok) "Saved." else "The website did not accept the change.")
    }

    private fun get(path: String, vararg q: Pair<String, String>): Document {
        val u = url(path, *q)
        var page = fetch(u)
        if (Parsers.isLogin(page.doc)) {
            login(credentials() ?: throw AdminException.NotLoggedIn())
            page = fetch(u)
            if (Parsers.isLogin(page.doc)) throw AdminException.NotLoggedIn()
        }
        Parsers.csrf(page.doc)?.let { csrf = it }
        return page.doc
    }

    private fun postForm(path: String, fields: List<Pair<String, String>>) = post(url(path)) { token ->
        FormBody.Builder().add("csrf", token).apply { fields.forEach { add(it.first, it.second) } }.build()
    }

    /**
     * Sends a change. It is repeated only when the site provably ignored the first attempt:
     * it answered with the login page, or its CSRF token differs from the one we sent.
     */
    private fun post(u: HttpUrl, body: (String) -> RequestBody): Page {
        val token = csrf ?: run { ensureSession(); csrf } ?: throw AdminException.Unreadable("admin page")
        val first = send(u, body(token))
        val current = Parsers.csrf(first.doc)
        val loggedOut = Parsers.isLogin(first.doc)
        if (!loggedOut && (first.redirected || current == null || current == token)) return first
        val retryToken = if (loggedOut) { csrf = null; ensureSession(); csrf } else current
        csrf = retryToken
        val second = send(u, body(retryToken ?: throw AdminException.NotLoggedIn()))
        if (Parsers.isLogin(second.doc)) throw AdminException.NotLoggedIn()
        return second
    }

    private fun fetch(u: HttpUrl) = try {
        execute(reader, Request.Builder().url(u))
    } catch (e: IOException) {
        throw AdminException.Offline(e)
    }

    private fun send(u: HttpUrl, body: RequestBody) = try {
        execute(writer, Request.Builder().url(u).post(body))
    } catch (e: UnknownHostException) {
        throw AdminException.Offline(e)
    } catch (e: ConnectException) {
        throw AdminException.Offline(e)
    } catch (e: IOException) {
        throw AdminException.Unconfirmed(e)
    }

    private fun execute(client: OkHttpClient, rb: Request.Builder): Page =
        client.newCall(rb.header("User-Agent", "ArishAdminApp/1.0 (Android)").build()).execute().use { r ->
            if (!r.isSuccessful) throw AdminException.Server(r.code)
            val loc = r.request.url.toString()
            Page(Jsoup.parse(r.body!!.string(), loc), r.priorResponse?.isRedirect == true)
        }
}
