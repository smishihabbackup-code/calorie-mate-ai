package com.arish.admin

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.arish.admin.core.FormField
import com.arish.admin.core.Product
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BooksTab(vm: AdminVm) {
    val s = vm.books; val f = vm.bookFilter
    var stockFor by remember { mutableStateOf<Product?>(null) }
    var deleting by remember { mutableStateOf<Product?>(null) }
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(8.dp))
        SearchBox(f.query, "Name, author, ISBN, code") { vm.loadBooks(vm.bookFilter.copy(query = it, page = 1), 450) }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("new" to "Newest", "stock_asc" to "Lowest stock", "sold" to "Best selling", "title" to "Name A–Z").forEach { (k, l) ->
                FilterChip(f.sort == k, { vm.loadBooks(f.copy(sort = k, page = 1)) }, { Text(l) })
            }
        }
        val cats = s.data?.categories.orEmpty()
        if (cats.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            cats.forEach { c ->
                val v = if (c.value == "0") "" else c.value
                FilterChip(f.category == v, { vm.loadBooks(f.copy(category = v, page = 1)) }, { Text(c.label) })
            }
        }
        PullToRefreshBox(s.loading, { vm.loadBooks() }, Modifier.fillMaxSize()) {
            val page = s.data
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                s.error?.let { e -> item { Problem(e, { vm.loadBooks() }) { vm.open(Screen.Web("admin_products.php", "Books")) } } }
                if (page != null && s.error == null) {
                    item { Text("${page.total} books", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (page.products.isEmpty()) item { Text("No books found.", Modifier.padding(vertical = 24.dp)) }
                    items(page.products, key = { it.id }) { p -> BookRow(vm, p, { stockFor = p }, { deleting = p }) }
                    item { Pager(page.page, page.pages) { vm.loadBooks(f.copy(page = it)) } }
                }
            }
        }
    }
    stockFor?.let { StockDialog(it, { stockFor = null }) { d, r -> vm.adjustStock(it, d, r) } }
    deleting?.let { p ->
        Confirm("Delete this book?", "“${p.title}” is removed from the website permanently. To take it off the shop but keep it, choose Hide from shop instead.", "Delete", { deleting = null }, danger = true) { vm.deleteBook(p) }
    }
}

@Composable
private fun BookRow(vm: AdminVm, p: Product, onStock: () -> Unit, onDelete: () -> Unit) = Panel(Modifier.clickable { vm.openBook(p.id) }) {
    var menu by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(p.imageUrl.ifEmpty { null }, null, Modifier.size(48.dp, 64.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentScale = ContentScale.Crop)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, color = if (p.active) Color.Unspecified else MaterialTheme.colorScheme.outline)
            if (p.subtitle.isNotEmpty()) Text(p.subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(p.price, fontWeight = FontWeight.Bold)
                Text("Stock ${p.stock}", Modifier.clickable(onClick = onStock).padding(vertical = 6.dp), fontWeight = FontWeight.SemiBold,
                    color = if (p.stock <= 0) Bad else if (p.stockNote.isNotEmpty()) Warn else Good)
                if (!p.active) Text("Hidden", style = MaterialTheme.typography.labelMedium, color = Bad)
                if (p.featured) Icon(Icons.Outlined.Star, "Featured", Modifier.size(16.dp), tint = Gold)
            }
        }
        Box {
            IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "Actions for ${p.title}") }
            DropdownMenu(menu, { menu = false }) {
                @Composable
                fun item(t: String, c: Color = Color.Unspecified, go: () -> Unit) = DropdownMenuItem({ Text(t, color = c) }, { menu = false; go() })
                item("Change stock", go = onStock)
                item(if (p.active) "Hide from shop" else "Show on shop") { vm.toggleVisible(p) }
                item(if (p.featured) "Remove from featured" else "Mark as featured") { vm.toggleFeatured(p) }
                if (p.viewUrl.isNotEmpty()) item("View on website") { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(p.viewUrl))) } }
                item("Delete", Bad, onDelete)
            }
        }
    }
}

@Composable
internal fun StockDialog(p: Product, onClose: () -> Unit, onSave: (Int, String) -> Unit) {
    var qty by remember { mutableStateOf("") }
    var add by remember { mutableStateOf(true) }
    var reason by remember { mutableStateOf("") }
    val n = qty.toIntOrNull() ?: 0
    val after = (p.stock + if (add) n else -n)
    AlertDialog(onClose, title = { Text("Change stock") }, text = {
        Column {
            Text(p.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(add, { add = true }, { Text("Add") }); FilterChip(!add, { add = false }, { Text("Reduce") })
            }
            FieldEditor(FormField("q", "Copies", FormField.Type.NUMBER, qty)) { qty = it.value.substringBefore('.').take(6) }
            FieldEditor(FormField("r", "Reason", FormField.Type.TEXT, reason)) { reason = it.value }
            Text("In stock now: ${p.stock}" + if (n > 0) " → ${maxOf(0, after)}" else "", Modifier.padding(top = 10.dp),
                color = if (after < 0) Bad else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }, confirmButton = {
        TextButton({ onClose(); onSave(if (add) n else -n, reason.ifBlank { if (add) "New stock" else "Reduced from app" }) }, enabled = n > 0 && after >= 0) { Text(if (add) "Add stock" else "Reduce stock") }
    }, dismissButton = { TextButton(onClose) { Text("Back") } })
}

/** What is needed to put a book on sale; everything else sits in the sections below. */
private val QUICK = listOf("title_bn", "cover", "price", "discount_type", "discount_value", "stock_qty", "category_id", "author_name", "short_desc", "is_active")

@Composable
fun BookFormScreen(vm: AdminVm, id: Int) {
    val s = vm.form
    var leaving by remember { mutableStateOf(false) }
    val leave = { if (vm.formDirty) leaving = true else vm.back() }
    BackHandler(enabled = vm.working == null) { leave() }
    val web = { vm.back(); vm.open(Screen.Web("admin_product_edit.php" + if (id == 0) "" else "?id=$id", "Book")) }
    Column(Modifier.fillMaxSize()) {
        Bar(if (id == 0) "Add book" else "Edit book", leave) {
            if (id != 0) TextButton({ if (vm.formDirty) vm.say("Save your changes first.") else web() }) { Text("Reviews") }
        }
        val form = s.data
        when {
            form == null && s.error != null -> Problem(s.error!!, { vm.loadForm(id) }, web)
            form == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            else -> {
                var n = 0
                val sections = remember(form) { form.sections.map { sec -> sec.title to sec.fields.map { n++ to it } } }
                val all = sections.flatMap { it.second }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Panel {
                        Text("Essentials", fontWeight = FontWeight.SemiBold)
                        QUICK.forEach { q -> all.firstOrNull { it.second.name == q }?.let { (i, f) -> FormControl(vm, i, f, all) } }
                    }
                    sections.forEach { (title, fields) ->
                        val rest = fields.filter { (_, f) -> f.type != FormField.Type.HIDDEN && f.name !in QUICK && !f.name.startsWith("remove_") }
                        if (rest.isNotEmpty()) Section(title) { rest.forEach { (i, f) -> FormControl(vm, i, f, all) } }
                    }
                }
                Surface(color = Color.White, shadowElevation = 2.dp) {
                    Button(vm::saveBook, Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(12.dp).height(50.dp), enabled = vm.formDirty) {
                        Text(if (id == 0) "Publish book" else "Save changes")
                    }
                }
            }
        }
    }
    if (leaving) Confirm("Discard changes?", "What you entered for this book has not been saved.", "Discard", { leaving = false }, danger = true) { vm.back() }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(false) }
    Panel {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title.ifEmpty { "Other" }, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (open) "Close" else "Open")
        }
        if (open) content()
    }
}

@Composable
private fun FormControl(vm: AdminVm, index: Int, original: FormField, all: List<Pair<Int, FormField>>) {
    fun put(i: Int, was: FormField, now: FormField) { if (now == was) vm.edits.remove(i) else vm.edits[i] = now }
    if (original.type == FormField.Type.FILE) {
        FilePicker(vm, original)
        // "Remove this image / PDF" boxes sit with the file they belong to.
        val removes = all.filter { (_, f) ->
            f.name.startsWith("remove_") && original.name.startsWith(f.name.removePrefix("remove_").removeSuffix("[]"))
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            removes.forEach { (i, f) ->
                val now = vm.edits[i] ?: f
                Column(Modifier.padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (f.imageUrl.isNotEmpty()) AsyncImage(f.imageUrl, "Current image", Modifier.size(72.dp, 96.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop, alpha = if (now.checked) .3f else 1f)
                    else Text("Current file")
                    TextButton({ put(i, f, f.copy(checked = !now.checked)) }) { Text(if (now.checked) "Keep" else "Remove", color = if (now.checked) Navy else Bad) }
                }
            }
        }
    } else FieldEditor(vm.edits[index] ?: original) { put(index, original, it) }
}

@Composable
private fun FilePicker(vm: AdminVm, f: FormField) {
    val ctx = LocalContext.current
    val chosen = vm.picked[f.name].orEmpty()
    fun set(u: List<Uri>) { if (u.isNotEmpty()) vm.picked[f.name] = if (f.multiple) (chosen + u).distinct().take(6) else u.take(1) }
    val one = rememberLauncherForActivityResult(PickVisualMedia()) { set(listOfNotNull(it)) }
    val many = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { set(it) }
    val doc = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { set(listOfNotNull(it)) }
    var shot by rememberSaveable { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) set(listOfNotNull(shot)) }
    val pdf = f.name == "pdf_sample"
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Text(f.label, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({
                val req = PickVisualMediaRequest(PickVisualMedia.ImageOnly)
                if (pdf) doc.launch("application/pdf") else if (f.multiple) many.launch(req) else one.launch(req)
            }) { Icon(if (pdf) Icons.Outlined.PictureAsPdf else Icons.Outlined.PhotoLibrary, null, Modifier.size(18.dp)); Text(if (pdf) " Choose PDF" else " Gallery") }
            if (!pdf) OutlinedButton({
                try {
                    val file = File(ctx.cacheDir, "camera").apply { mkdirs() }.resolve("shot-${System.currentTimeMillis()}.jpg")
                    FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file).let { shot = it; camera.launch(it) }
                } catch (_: android.content.ActivityNotFoundException) { vm.say("No camera app found.") }
            }) { Icon(Icons.Outlined.PhotoCamera, null, Modifier.size(18.dp)); Text(" Camera") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            chosen.forEach { u ->
                Column(Modifier.padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (pdf) Text(remember(u) { Images.name(ctx, u) })
                    else AsyncImage(u, "Chosen photo", Modifier.size(84.dp, 112.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentScale = ContentScale.Crop)
                    TextButton({ vm.picked[f.name] = chosen - u }) { Text("Undo") }
                }
            }
        }
    }
}
