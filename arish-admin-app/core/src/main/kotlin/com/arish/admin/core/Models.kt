package com.arish.admin.core

/** One control of an admin form, exactly as the website rendered it. */
data class FormField(
    val name: String,
    val label: String,
    val type: Type,
    val value: String = "",
    val checked: Boolean = false,
    val options: List<Option> = emptyList(),
    val placeholder: String = "",
    val help: String = "",
    val required: Boolean = false,
    val multiple: Boolean = false,
    /** For "remove this image" checkboxes: the image in question. */
    val imageUrl: String = "",
) {
    enum class Type { TEXT, NUMBER, MULTILINE, SELECT, CHECKBOX, FILE, HIDDEN }
    data class Option(val value: String, val label: String)
}

data class FormSection(val title: String, val fields: List<FormField>)

data class ProductForm(val id: Int, val sections: List<FormSection>) {
    val isNew get() = id == 0
    val fields get() = sections.flatMap { it.fields }
}

data class OrderAction(val act: String, val label: String)

enum class PanelState { SENDABLE, SENT, BLOCKED, UNKNOWN }

data class Order(
    val id: Int,
    val code: String,
    val customer: String,
    val phone: String,
    val total: String,
    val due: String,
    val status: String,
    val statusLabel: String,
    val placed: String,
    val booksSummary: String,
    val quantity: String,
    val payment: String,
    val payInfo: String,
    val items: List<Pair<String, String>>,
    val sums: List<Pair<String, String>>,
    val actions: List<OrderAction>,
    val detailFields: List<FormField>,
    val moneyFields: List<FormField>,
    val fulfilFields: List<FormField>,
    val canCancel: Boolean,
    val panel: PanelState,
    val panelText: String,
) {
    /** Name, phones and address as one block, ready to paste into a courier form. */
    val addressBlock: String
        get() {
            val v = detailFields.associate { it.name to it.value.trim() }
            val phones = listOf(v["cust_phone"], v["cust_alt_phone"]).filter { !it.isNullOrEmpty() }.joinToString(" / ")
            val parts = detailFields.filter { it.name.startsWith("addr_") || it.name == "ship_address" }
                .filter { it.value.isNotBlank() }
                .map { if (it.name == "ship_address") it.value.trim() else "${it.label}: ${it.value.trim()}" }
            return (listOf(customer, phones) + parts).filter { it.isNotBlank() }.joinToString("\n")
        }
}

data class NavTab(val path: String, val label: String, val badge: Int)

data class OrdersPage(
    val orders: List<Order>,
    val total: Int,
    val page: Int,
    val pages: Int,
    val statuses: List<FormField.Option>,
    val tabs: List<NavTab>,
)

data class Product(
    val id: Int,
    val title: String,
    val subtitle: String,
    val category: String,
    val price: String,
    val mrp: String,
    val stock: Int,
    val stockNote: String,
    val sold: String,
    val active: Boolean,
    val featured: Boolean,
    val imageUrl: String,
    val viewUrl: String,
)

data class ProductsPage(
    val products: List<Product>,
    val total: Int,
    val page: Int,
    val pages: Int,
    val categories: List<FormField.Option>,
)

data class OrderFilter(
    val status: String = "",
    val query: String = "",
    val day: String = "",
    val page: Int = 1,
)

data class ProductFilter(
    val query: String = "",
    val category: String = "",
    val sort: String = "new",
    val page: Int = 1,
)

class UploadFile(val fieldName: String, val fileName: String, val mime: String, val bytes: ByteArray)

/** What the website said after a change. */
data class ActionResult(val ok: Boolean, val message: String)

sealed class AdminException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class BadCredentials(message: String) : AdminException(message)
    class NotLoggedIn : AdminException("Please sign in.")
    class Offline(cause: Throwable) : AdminException("Could not reach the website. Check your internet connection.", cause)

    /** The request left the phone but no answer came back, so it may or may not have been applied. */
    class Unconfirmed(cause: Throwable) :
        AdminException("No reply from the website. The change may already be saved — refresh and check before trying again.", cause)
    class Server(val code: Int) : AdminException("The website returned an error ($code). Try again in a little while.")

    /** The page no longer looks the way the app expects; the web version still works. */
    class Unreadable(what: String) :
        AdminException("The app could not read the $what. The website may have changed — use the web version for now.")
}
