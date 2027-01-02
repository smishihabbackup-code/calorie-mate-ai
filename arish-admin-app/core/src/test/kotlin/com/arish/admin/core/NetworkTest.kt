package com.arish.admin.core

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import kotlin.test.*

class NetworkTest {
    private val admin = "<aside class='adm-side'></aside><input type=hidden name=csrf value=tok>"
    private fun run(block: (MockWebServer, AdminApi) -> Unit) = MockWebServer().use { s ->
        s.start(); block(s, AdminApi(s.url("/").toString(), MemoryCookies()) { Credentials("a", "b") })
    }

    @Test fun `a change with a lost reply is sent only once`() = run { s, api ->
        s.enqueue(MockResponse().setBody(admin))
        s.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        s.enqueue(MockResponse().setBody(admin))
        assertFailsWith<AdminException.Unconfirmed> { api.adjustStock(1, 5, "x") }
        assertEquals(2, s.requestCount)
    }

    @Test fun `server errors and unknown pages are reported not guessed`() = run { s, api ->
        s.enqueue(MockResponse().setResponseCode(503))
        assertEquals(503, assertFailsWith<AdminException.Server> { api.orders() }.code)
        s.enqueue(MockResponse().setBody("<h1>Maintenance</h1>"))
        assertFailsWith<AdminException.Unreadable> { api.orders() }
        s.enqueue(MockResponse().setBody("$admin<form id=bookForm><input name=title_bn value=x></form>"))
        assertFailsWith<AdminException.Unreadable> { api.productForm(1) }
    }

    @Test fun `offline is reported`() {
        val s = MockWebServer().apply { start() }; val u = s.url("/").toString(); s.shutdown()
        assertFailsWith<AdminException.Offline> { AdminApi(u, MemoryCookies()) { null }.orders() }
    }
}
