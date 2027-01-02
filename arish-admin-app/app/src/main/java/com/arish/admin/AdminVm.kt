package com.arish.admin

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.arish.admin.core.ActionResult
import com.arish.admin.core.AdminException
import com.arish.admin.core.Credentials
import com.arish.admin.core.FormField
import com.arish.admin.core.NavTab
import com.arish.admin.core.Order
import com.arish.admin.core.OrderFilter
import com.arish.admin.core.OrdersPage
import com.arish.admin.core.Product
import com.arish.admin.core.ProductFilter
import com.arish.admin.core.ProductForm
import com.arish.admin.core.ProductsPage
import com.arish.admin.core.UploadFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data class OrderDetail(val order: Order) : Screen
    data class BookForm(val id: Int) : Screen
    data class Web(val path: String, val title: String) : Screen
}

/** A list that is loading, loaded, or failed — independently of every other part of the app. */
class Loadable<T> {
    var data by mutableStateOf<T?>(null)
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    internal var job: Job? = null
}

class AdminVm(app: Application) : AndroidViewModel(app) {
    private val ctx = app as ArishApp
    val api get() = ctx.api
    val store get() = ctx.store

    var signedIn by mutableStateOf(ctx.store.credentials != null)
        private set
    /** Non-null while a change is being sent; the UI blocks further taps meanwhile. */
    var working by mutableStateOf<String?>(null)
        private set
    val stack = mutableStateListOf<Screen>()
    private val inbox = Channel<String>(Channel.BUFFERED)
    val messages = inbox.receiveAsFlow()

    val orders = Loadable<OrdersPage>()
    var orderFilter by mutableStateOf(OrderFilter())
        private set
    val books = Loadable<ProductsPage>()
    var bookFilter by mutableStateOf(ProductFilter())
        private set
    var tabs by mutableStateOf<List<NavTab>>(emptyList())
        private set

    val form = Loadable<ProductForm>()
    val edits = mutableStateMapOf<Int, FormField>()
    val picked = mutableStateMapOf<String, List<Uri>>()

    fun say(s: String) { inbox.trySend(s) }
    fun open(s: Screen) { stack.add(s) }
    fun back() { stack.removeLastOrNull() }

    private fun describe(e: Exception): String {
        if (e is AdminException.BadCredentials || e is AdminException.NotLoggedIn) {
            store.credentials = null
            signedIn = false
        }
        return e.message ?: "Something went wrong."
    }

    private fun <T> load(into: Loadable<T>, debounce: Long = 0, done: (T) -> Unit = {}, block: () -> T) {
        into.job?.cancel()
        into.loading = true
        into.job = viewModelScope.launch {
            try {
                if (debounce > 0) delay(debounce)
                val r = withContext(Dispatchers.IO) { block() }
                into.data = r; into.error = null
                done(r)
                into.loading = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                into.error = describe(e); into.loading = false
            }
        }
    }

    private fun change(label: String, done: () -> Unit = {}, block: () -> ActionResult) {
        if (working != null) return
        working = label
        viewModelScope.launch {
            try {
                val r = withContext(Dispatchers.IO) { block() }
                say(r.message)
                if (r.ok) done()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(describe(e))
            } finally {
                working = null
            }
        }
    }

    // ── session ──

    fun signIn(user: String, pass: String, failed: (String) -> Unit) {
        if (working != null) return
        working = "Signing in…"
        viewModelScope.launch {
            try {
                val c = Credentials(user.trim(), pass)
                withContext(Dispatchers.IO) { api.login(c); store.credentials = c }
                signedIn = true
                refreshAll()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(e.message ?: "Could not sign in.")
            } finally {
                working = null
            }
        }
    }

    fun signOut() {
        if (working != null) return
        working = "Signing out…"
        viewModelScope.launch {
            withContext(Dispatchers.IO) { api.logout() }
            WebViewCookies.clear()
            store.credentials = null
            store.lastSeenOrder = 0
            stack.clear(); orders.data = null; books.data = null; tabs = emptyList()
            signedIn = false; working = null
        }
    }

    fun refreshAll() { loadOrders(); loadBooks() }

    // ── orders ──

    fun loadOrders(f: OrderFilter = orderFilter, debounce: Long = 0) {
        orderFilter = f
        load(orders, debounce, done = { p ->
            tabs = p.tabs
            p.orders.maxOfOrNull { it.id }?.let { if (it > store.lastSeenOrder) store.lastSeenOrder = it }
        }) { api.orders(f) }
    }

    fun orderChange(label: String, block: () -> Pair<ActionResult, Order?>) {
        if (working != null) return
        var fresh: Order? = null
        change(label, done = {
            fresh?.let { o ->
                val i = stack.indexOfLast { it is Screen.OrderDetail && it.order.id == o.id }
                if (i >= 0) stack[i] = Screen.OrderDetail(o)
            }
            loadOrders()
        }) { block().also { fresh = it.second }.first }
    }

    fun refreshOrder(o: Order) {
        viewModelScope.launch {
            try {
                val n = withContext(Dispatchers.IO) { api.orders(OrderFilter(query = o.code)).orders.firstOrNull { it.id == o.id } }
                val i = stack.indexOfLast { it is Screen.OrderDetail && it.order.id == o.id }
                if (n != null && i >= 0) stack[i] = Screen.OrderDetail(n)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(describe(e))
            }
        }
    }

    // ── books ──

    fun loadBooks(f: ProductFilter = bookFilter, debounce: Long = 0) {
        bookFilter = f
        load(books, debounce) { api.products(f) }
    }

    fun toggleVisible(p: Product) = change("Updating…", ::loadBooks0) { api.toggleVisible(p.id) }
    fun toggleFeatured(p: Product) = change("Updating…", ::loadBooks0) { api.toggleFeatured(p.id) }
    fun deleteBook(p: Product) = change("Deleting…", ::loadBooks0) { api.deleteProduct(p.id) }
    fun adjustStock(p: Product, delta: Int, reason: String) =
        change("Updating stock…", ::loadBooks0) { api.adjustStock(p.id, delta, reason) }
    private fun loadBooks0() = loadBooks()

    fun openBook(id: Int) {
        edits.clear(); picked.clear(); form.data = null; form.error = null
        open(Screen.BookForm(id))
        loadForm(id)
    }

    fun loadForm(id: Int) = load(form) { api.productForm(id) }

    val formDirty get() = edits.isNotEmpty() || picked.values.any { it.isNotEmpty() }

    fun saveBook() {
        val original = form.data ?: return
        var i = -1
        val merged = original.copy(sections = original.sections.map { s -> s.copy(fields = s.fields.map { f -> i++; edits[i] ?: f }) })
        fun v(n: String) = merged.fields.first { it.name == n }.value
        if (v("title_bn").isBlank()) return say("Enter the book title.")
        if ((v("price").toDoubleOrNull() ?: 0.0) <= 0.0) return say("Enter the sale price.")
        val files = picked.toMap()
        change("Saving book…", done = { back(); loadBooks() }) {
            val uploads = mutableListOf<UploadFile>()
            files.forEach { (name, uris) ->
                uris.forEachIndexed { n, u ->
                    uploads += if (name == "pdf_sample") Images.pdf(ctx, u, name) else Images.photo(ctx, u, name, n + 1)
                }
            }
            api.saveProduct(merged, uploads).first
        }
    }
}
