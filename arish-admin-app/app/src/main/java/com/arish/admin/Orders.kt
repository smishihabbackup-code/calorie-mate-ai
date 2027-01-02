package com.arish.admin

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.arish.admin.core.FormField
import com.arish.admin.core.Order
import com.arish.admin.core.OrderAction
import com.arish.admin.core.PanelState

private fun tone(status: String) = when (status) {
    "delivered" -> Good
    "cancelled", "returned" -> Bad
    "pending", "packed" -> Warn
    else -> Navy
}

@Composable
private fun StatusTag(o: Order) = Surface(color = tone(o.status).copy(alpha = .1f), shape = RoundedCornerShape(6.dp)) {
    Text(o.statusLabel, Modifier.padding(8.dp, 3.dp), color = tone(o.status), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrdersTab(vm: AdminVm) {
    val s = vm.orders; val f = vm.orderFilter
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(8.dp))
        SearchBox(f.query, "Order no., name, mobile, tracking") { vm.loadOrders(vm.orderFilter.copy(query = it, page = 1), 450) }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(f.status.isEmpty(), { vm.loadOrders(f.copy(status = "", page = 1)) }, { Text("All") })
            s.data?.statuses.orEmpty().forEach { st ->
                FilterChip(f.status == st.value, { vm.loadOrders(f.copy(status = st.value, page = 1)) }, { Text(st.label) })
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("" to "Any time", "today" to "Today", "7d" to "7 days", "30d" to "30 days").forEach { (k, l) ->
                FilterChip(f.day == k, { vm.loadOrders(f.copy(day = k, page = 1)) }, { Text(l) })
            }
        }
        PullToRefreshBox(s.loading, { vm.loadOrders() }, Modifier.fillMaxSize()) {
            val page = s.data
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                s.error?.let { e -> item { Problem(e, { vm.loadOrders() }) { vm.open(Screen.Web("admin.php", "Order Manager")) } } }
                if (page != null && s.error == null) {
                    item { Text("${page.total} orders", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (page.orders.isEmpty()) item { Text("No orders match this filter.", Modifier.padding(vertical = 24.dp)) }
                    items(page.orders, key = { it.id }) { o -> OrderRow(o) { vm.open(Screen.OrderDetail(o)) } }
                    item { Pager(page.page, page.pages) { vm.loadOrders(f.copy(page = it)) } }
                }
            }
        }
    }
}

@Composable
private fun OrderRow(o: Order, onClick: () -> Unit) = Panel(Modifier.clickable(onClick = onClick)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(o.customer, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(o.total, fontWeight = FontWeight.Bold)
    }
    Text(o.booksSummary + "  ×" + o.quantity, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        StatusTag(o); Spacer(Modifier.width(8.dp))
        Text("${o.code} · ${o.placed}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (o.panel == PanelState.SENT) Icon(Icons.Outlined.CloudDone, "Sent to Panel", Modifier.size(18.dp), tint = Good)
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Surface(
    shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), color = Color.White,
) { Column(modifier.fillMaxWidth().padding(14.dp), content = content) }

private fun Context.launch(i: Intent, vm: AdminVm) =
    try { startActivity(i) } catch (_: android.content.ActivityNotFoundException) { vm.say("No app on this phone can open that.") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OrderScreen(vm: AdminVm, o: Order) {
    val ctx = LocalContext.current
    var ask by remember { mutableStateOf<OrderAction?>(null) }
    var askPanel by remember { mutableStateOf(false) }
    var askCancel by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Bar(o.code, vm::back) { IconButton({ vm.refreshOrder(o) }) { Icon(Icons.Outlined.Refresh, "Refresh order") } }
        Column(Modifier.weight(1f).imePadding().verticalScroll(rememberScrollState()).padding(12.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(o.customer, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); StatusTag(o)
                }
                Text(o.addressBlock.substringAfter("\n", ""), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ ctx.launch(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(o.phone))), vm) }) { Icon(Icons.Outlined.Call, null, Modifier.size(18.dp)); Text(" Call") }
                    OutlinedButton({
                        val d = o.phone.filter { it in '0'..'9' }.trimStart('0').let { if (it.length == 10) "91$it" else it }
                        ctx.launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$d")), vm)
                    }) { Icon(Icons.AutoMirrored.Outlined.Chat, null, Modifier.size(18.dp)); Text(" WhatsApp") }
                    OutlinedButton({
                        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Address", o.addressBlock)); vm.say("Address copied.")
                    }) { Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)); Text(" Copy address") }
                }
            }
            if (o.actions.isNotEmpty() || o.canCancel) Panel {
                Text("Change status", fontWeight = FontWeight.SemiBold)
                // The step that normally comes next gets the filled button.
                val next = mapOf("pending" to "confirm", "confirmed" to "pack", "packed" to "ship", "shipped" to "deliver")[o.status]
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    o.actions.sortedByDescending { it.act == next }.forEach { a ->
                        val label = mapOf("pending" to "Pending", "confirm" to "Confirm", "pack" to "Packed", "ship" to "Shipped", "deliver" to "Delivered")[a.act] ?: a.label
                        if (a.act == next) Button({ vm.orderChange("Updating…") { vm.api.setStatus(o, a.act) } }) { Text(label) }
                        else OutlinedButton({ ask = OrderAction(a.act, label) }) { Text(label) }
                    }
                    if (o.canCancel) TextButton({ askCancel = true }) { Text("Cancel order", color = Bad) }
                }
            }
            Panel {
                Text("Books", fontWeight = FontWeight.SemiBold)
                o.items.forEach { (t, d) -> Text(t, Modifier.padding(top = 8.dp)); Text(d, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                o.sums.forEach { (k, v) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        val w = if (k == "Total" || k == "Due") FontWeight.Bold else FontWeight.Normal
                        Text(k, Modifier.weight(1f), fontWeight = w); Text(v, fontWeight = w)
                    }
                }
                Text(listOf(o.payment, o.payInfo).filter { it.isNotBlank() }.joinToString("\n"), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (o.panel != PanelState.UNKNOWN) Panel {
                Text("Al Amin Panel", fontWeight = FontWeight.SemiBold)
                if (o.panelText.isNotBlank()) Text(o.panelText, Modifier.padding(top = 4.dp), color = if (o.panel == PanelState.SENT) Good else Warn)
                if (o.panel == PanelState.SENDABLE) Button({ askPanel = true }, Modifier.padding(top = 8.dp)) { Text("Send to Panel") }
            }
            EditCard("Courier and note", o.fulfilFields) { v -> vm.orderChange("Saving…") { vm.api.saveFulfilment(o, v) } }
            EditCard("Discount, delivery and advance", o.moneyFields) { v -> vm.orderChange("Saving…") { vm.api.saveMoney(o, v) } }
            EditCard("Customer and address", o.detailFields) { v -> vm.orderChange("Saving…") { vm.api.saveDetails(o, v) } }
        }
    }
    ask?.let { a ->
        val note = if (o.status == "cancelled") "\n\nThis order was cancelled and its books went back into stock. Reopening it does not take them out again, so adjust the stock yourself." else ""
        Confirm("Mark as ${a.label}?", "${o.code} is now ${o.statusLabel}.$note", a.label, { ask = null }) { vm.orderChange("Updating…") { vm.api.setStatus(o, a.act) } }
    }
    if (askPanel) Confirm("Send to Panel?", "Creates a new Pending order on the Al Amin Panel. This cannot be undone.", "Send", { askPanel = false }) {
        vm.orderChange("Sending…") { vm.api.sendToPanel(o) }
    }
    if (askCancel) {
        var reason by remember { mutableStateOf("") }
        AlertDialog({ askCancel = false }, title = { Text("Cancel ${o.code}?") },
            text = { Column { Text("The books go back into stock."); OutlinedTextField(reason, { reason = it }, Modifier.padding(top = 12.dp), label = { Text("Reason") }) } },
            confirmButton = { TextButton({ askCancel = false; vm.orderChange("Cancelling…") { vm.api.cancelOrder(o, reason) } }) { Text("Cancel order", color = Bad) } },
            dismissButton = { TextButton({ askCancel = false }) { Text("Back") } })
    }
}

@Composable
private fun EditCard(title: String, fields: List<FormField>, onSave: (Map<String, String>) -> Unit) {
    if (fields.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    // Keyed on the saved values, so a successful save resets the form to what the site stored.
    val values = remember(fields) { mutableStateMapOf<String, String>() }
    Panel {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (open) "Close" else "Open")
        }
        if (!open) {
            val s = fields.filter { it.value.isNotBlank() && it.value != "0" }.joinToString(" · ") { it.value.replace('\n', ' ') }
            if (s.isNotEmpty()) Text(s, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            fields.forEach { f -> FieldEditor(f.copy(value = values[f.name] ?: f.value)) { values[f.name] = it.value } }
            Button({ onSave(values.toMap()) }, Modifier.padding(top = 10.dp), enabled = fields.any { values[it.name] != null && values[it.name] != it.value }) { Text("Save") }
        }
    }
}

/** Bengali digits typed on a Bengali keyboard become the plain digits the site expects. */
private fun number(s: String) = s.map { if (it in '০'..'৯') '0' + (it - '০') else it }.filter { it in '0'..'9' || it == '.' }.joinToString("")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FieldEditor(f: FormField, onChange: (FormField) -> Unit) {
    val label = f.label + if (f.required) " *" else ""
    val mod = Modifier.fillMaxWidth().padding(top = 10.dp)
    when (f.type) {
        FormField.Type.CHECKBOX -> Row(mod.clickable { onChange(f.copy(checked = !f.checked)) }, verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f)); Switch(f.checked, { onChange(f.copy(checked = it)) })
        }
        FormField.Type.SELECT -> {
            var open by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(open, { open = it }, mod) {
                OutlinedTextField(f.options.firstOrNull { it.value == f.value }?.label.orEmpty(), {}, Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
                    readOnly = true, label = { Text(label) }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) })
                ExposedDropdownMenu(open, { open = false }) {
                    f.options.forEach { o -> DropdownMenuItem({ Text(o.label) }, { onChange(f.copy(value = o.value)); open = false }) }
                }
            }
        }
        FormField.Type.NUMBER -> OutlinedTextField(if (f.value == "0") "" else f.value, { onChange(f.copy(value = number(it).ifEmpty { "0" })) }, mod,
            label = { Text(label) }, placeholder = { Text("0") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        FormField.Type.TEXT, FormField.Type.MULTILINE -> OutlinedTextField(f.value, { onChange(f.copy(value = it)) }, mod, label = { Text(label) },
            placeholder = { if (f.placeholder.isNotEmpty()) Text(f.placeholder) },
            singleLine = f.type == FormField.Type.TEXT, minLines = if (f.type == FormField.Type.MULTILINE) 3 else 1, maxLines = if (f.type == FormField.Type.MULTILINE) 10 else 1)
        else -> {}
    }
}
