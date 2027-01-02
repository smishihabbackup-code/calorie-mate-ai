package com.arish.admin.core

import com.arish.admin.core.FormField.Option
import com.arish.admin.core.FormField.Type
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/** Reads the website's admin pages. Pure functions: HTML in, models out. */
internal object Parsers {

    fun isLogin(doc: Document) = doc.selectFirst("form#loginForm, input[name=password][autocomplete=current-password]") != null &&
        doc.selectFirst("aside.adm-side") == null

    fun csrf(doc: Document): String? = doc.selectFirst("input[name=csrf]")?.attr("value")?.takeIf { it.isNotEmpty() }

    /** kind -> message, e.g. "success" -> "Order status updated: Packed". */
    fun notice(doc: Document): Pair<String, String>? {
        val el = doc.select(".notice").firstOrNull { n ->
            listOf("success", "danger", "warn", "warning", "urgent", "info").any(n::hasClass)
        } ?: return null
        val items = el.select("li")
        val text = if (items.isNotEmpty()) items.joinToString("\n") { it.text() } else el.text()
        val kind = el.classNames().first { it != "notice" }
        return kind to text
    }

    fun tabs(doc: Document): List<NavTab> = doc.select(".adm-nav a[data-k]").map {
        NavTab(it.attr("data-k"), it.attr("title").ifEmpty { it.text() }, int(it.selectFirst(".bdg")?.text()))
    }

    fun orders(doc: Document): OrdersPage {
        val statusSelect = doc.selectFirst("form[method=get] select[name=status]")
            ?: throw AdminException.Unreadable("order list")
        val statuses = options(statusSelect).filter { it.value.isNotEmpty() }
        val rows = doc.select("details.orow")
        val head = doc.select(".card-head").firstOrNull { it.text().startsWith("Order list") }?.ownText().orEmpty()
        if (rows.isEmpty() && doc.selectFirst(".empty-state") == null) throw AdminException.Unreadable("order list")
        val (page, pages) = pager(doc)
        return OrdersPage(
            orders = rows.map { order(it, statuses) },
            total = int(Regex("total\\s+([\\d,]+)").find(head)?.groupValues?.get(1)),
            page = page, pages = pages, statuses = statuses, tabs = tabs(doc),
        )
    }

    private fun order(row: Element, statuses: List<Option>): Order {
        val id = row.id().removePrefix("ord").toIntOrNull() ?: throw AdminException.Unreadable("order")
        val sum = row.selectFirst("summary") ?: throw AdminException.Unreadable("order")
        val badge = sum.selectFirst(".badge")?.text().orEmpty()
        val status = statuses.firstOrNull { badge.endsWith(it.label) }
        val nums = sum.select("> .num")
        fun form(act: String) = row.select("form").firstOrNull {
            it.selectFirst("input[type=hidden][name=act]")?.attr("value") == act
        }
        val detail = form("details")
        val details = visible(detail)
        val payBadge = row.select(".od-col-info .badge").map { it.text().trim() }
        val sent = row.selectFirst(".od-panelbox .ok-text")
        val blocked = row.selectFirst(".push-blocked")
        return Order(
            id = id,
            code = sum.selectFirst(".oc-code")?.text().orEmpty(),
            customer = sum.selectFirst(".oc-cust b")?.text().orEmpty(),
            phone = sum.selectFirst(".oc-cust .sub")?.text().orEmpty(),
            total = nums.getOrNull(1)?.text().orEmpty(),
            due = nums.getOrNull(2)?.text().orEmpty(),
            status = status?.value.orEmpty(),
            statusLabel = status?.label ?: badge,
            placed = sum.selectFirst(".oc-date")?.text().orEmpty(),
            booksSummary = sum.selectFirst(".oc-books")?.text().orEmpty(),
            quantity = nums.getOrNull(0)?.text().orEmpty(),
            payment = payBadge.joinToString(" · "),
            payInfo = row.selectFirst(".od-payinfo")?.text().orEmpty(),
            items = row.select(".od-item").map { it.selectFirst("b")?.text().orEmpty() to it.selectFirst(".sub")?.text().orEmpty() },
            sums = row.select(".od-sum > div").map { d -> d.child(0).text() to (d.children().getOrNull(1)?.text().orEmpty()) },
            actions = row.select("form.od-chips button[name=act]").map { OrderAction(it.attr("value"), it.text()) },
            detailFields = details,
            moneyFields = visible(form("money")),
            fulfilFields = visible(form("fulfil")),
            canCancel = row.selectFirst("form.od-cancel") != null,
            panel = when {
                sent != null -> PanelState.SENT
                blocked != null -> PanelState.BLOCKED
                row.selectFirst("[data-push-id]") != null -> PanelState.SENDABLE
                else -> PanelState.UNKNOWN
            },
            panelText = sent?.text() ?: blocked?.attr("title").orEmpty(),
        )
    }

    fun products(doc: Document): ProductsPage {
        val catSelect = doc.selectFirst("form[method=get] select[name=cat]") ?: throw AdminException.Unreadable("book list")
        val rows = doc.select("table.tbl tbody tr").filter { it.selectFirst("button[name=act][value=toggle]") != null }
        if (rows.isEmpty() && doc.selectFirst(".empty-state") == null) throw AdminException.Unreadable("book list")
        val (page, pages) = pager(doc)
        return ProductsPage(
            products = rows.map(::product),
            total = int(doc.selectFirst(".sec-head .count")?.text()),
            page = page, pages = pages, categories = options(catSelect),
        )
    }

    private fun product(tr: Element): Product {
        val td = tr.children()
        if (td.size < 7) throw AdminException.Unreadable("book list")
        val badges = td[6].select(".badge").map { it.text().trim() }
        return Product(
            id = tr.selectFirst("input[name=id]")?.attr("value")?.toIntOrNull() ?: throw AdminException.Unreadable("book"),
            title = td[1].selectFirst("b")?.text().orEmpty(),
            subtitle = td[1].select(".cell-sub").joinToString(" · ") { it.text() },
            category = td[2].ownText(),
            price = td[3].selectFirst("b")?.text().orEmpty(),
            mrp = td[3].selectFirst(".cell-sub")?.text().orEmpty(),
            stock = int(td[4].selectFirst("b")?.text()),
            stockNote = td[4].selectFirst(".cell-sub")?.text().orEmpty(),
            sold = td[5].text(),
            active = "Active" in badges,
            featured = "Featured" in badges,
            imageUrl = td[0].selectFirst("img")?.absUrl("src").orEmpty(),
            viewUrl = tr.selectFirst("a[href*=book.php]")?.absUrl("href").orEmpty(),
        )
    }

    fun productForm(doc: Document, id: Int): ProductForm {
        val form = doc.selectFirst("form#bookForm") ?: throw AdminException.Unreadable("book form")
        val sections = mutableListOf<FormSection>()
        val seen = mutableSetOf<Element>()
        for (card in form.select(".card")) {
            val head = card.selectFirst(".card-head")
            val title = head?.ownText()?.trim().orEmpty()
            val controls = controls(card).filter(seen::add)
            val fields = controls.mapNotNull(::field)
            if (fields.isNotEmpty()) sections += FormSection(title, fields)
        }
        val rest = controls(form).filter(seen::add).mapNotNull(::field)
        val out = ProductForm(id, listOf(FormSection("", rest)) + sections)
        // Saving overwrites every column of the book, so refuse a form that is missing
        // the essentials rather than risk blanking them.
        val names = out.fields.map { it.name }.toSet()
        val essential = setOf("csrf", "title_bn", "price", "stock_qty", "description", "category_id", "is_active",
            "current_cover", "current_gallery", "current_pdf", "slug", "author_id", "publisher_id")
        if (!names.containsAll(essential)) throw AdminException.Unreadable("book form")
        if (id != 0 && out.fields.first { it.name == "title_bn" }.value.isBlank()) throw AdminException.Unreadable("book form")
        return out
    }

    // ── helpers ──────────────────────────────────────────────────────────

    private fun controls(root: Element) = root.select("input[name], select[name], textarea[name]")
        .filter { it.attr("type") !in setOf("submit", "button", "image", "reset") && !it.hasAttr("disabled") }

    private fun visible(form: Element?): List<FormField> =
        form?.let { controls(it).mapNotNull(::field).filter { f -> f.type != Type.HIDDEN } }.orEmpty()

    private fun field(el: Element): FormField? {
        val name = el.attr("name")
        val tag = el.normalName()
        val type = when {
            tag == "textarea" -> Type.MULTILINE
            tag == "select" -> Type.SELECT
            else -> when (el.attr("type").lowercase()) {
                "hidden" -> Type.HIDDEN
                "checkbox" -> Type.CHECKBOX
                "file" -> Type.FILE
                "number" -> Type.NUMBER
                "radio" -> return null
                else -> Type.TEXT
            }
        }
        val opts = if (tag == "select") options(el) else emptyList()
        val value = when (tag) {
            "textarea" -> wholeText(el).replace("\r\n", "\n")
            // Same rule a browser follows: nothing selected means the first option.
            "select" -> (el.selectFirst("option[selected]") ?: el.selectFirst("option"))?.let(::optionValue).orEmpty()
            else -> el.attr("value").ifEmpty { if (type == Type.CHECKBOX) "on" else "" }
        }
        return FormField(
            name = name, label = label(el), type = type, value = value, checked = el.hasAttr("checked"),
            options = opts, placeholder = el.attr("placeholder"),
            help = el.parent()?.takeIf { it.hasClass("f-group") }?.selectFirst(".f-help")?.text().orEmpty(),
            required = el.hasAttr("required"), multiple = el.hasAttr("multiple"),
            imageUrl = if (type == Type.CHECKBOX) removalImage(el) else "",
        )
    }

    private fun removalImage(el: Element): String {
        if (!el.attr("name").startsWith("remove_")) return ""
        val label = el.closest("label") ?: return ""
        return (label.selectFirst("img") ?: label.parent()?.selectFirst("> img"))?.absUrl("src").orEmpty()
    }

    private fun label(el: Element): String {
        val wrap = el.closest("label")
        if (wrap != null) return wrap.ownText().trim()
        val group = el.parent() ?: return el.attr("name")
        return group.selectFirst("> label.f-label")?.ownText()?.trim()?.ifEmpty { null } ?: el.attr("name")
    }

    private fun wholeText(el: Element) = el.textNodes().joinToString("") { n: TextNode -> n.wholeText }

    private fun optionValue(o: Element) = if (o.hasAttr("value")) o.attr("value") else o.text()
    private fun options(sel: Element) = sel.select("option").map { Option(optionValue(it), it.text()) }

    private fun pager(doc: Document): Pair<Int, Int> {
        val btns = doc.select(".opager .pgbtn")
        return if (btns.isEmpty()) 1 to 1 else int(btns.firstOrNull { it.hasClass("on") }?.text()).coerceAtLeast(1) to int(btns.last()?.text()).coerceAtLeast(1)
    }

    private fun int(s: String?) = s?.filter { it.isDigit() && it < '\u0080' || it == '-' }?.toIntOrNull() ?: 0
}
