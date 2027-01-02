package com.arish.admin

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect

val Navy = Color(0xFF0C1C54)
val Gold = Color(0xFF8A6A2C)
val Good = Color(0xFF146C43)
val Warn = Color(0xFF8A5A00)
val Bad = Color(0xFFB42318)

private val Colors = lightColorScheme(
    primary = Navy, onPrimary = Color.White,
    primaryContainer = Color(0xFFE3E7F5), onPrimaryContainer = Navy,
    secondaryContainer = Color(0xFFE3E7F5), onSecondaryContainer = Navy,
    background = Color(0xFFF6F7F9), surface = Color.White, onSurface = Color(0xFF1A1D21),
    surfaceContainer = Color.White, surfaceContainerLow = Color.White, surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFEEF0F4), surfaceVariant = Color(0xFFEEF0F4), onSurfaceVariant = Color(0xFF4B5058),
    outline = Color(0xFF8A919C), outlineVariant = Color(0xFFE0E3E9), error = Bad,
)

class MainActivity : ComponentActivity() {
    private val vm: AdminVm by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { MaterialTheme(colorScheme = Colors) { App(vm) } }
    }
}

@Composable
private fun App(vm: AdminVm) {
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snack.currentSnackbarData?.dismiss(); snack.showSnackbar(it, duration = SnackbarDuration.Long) } }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (!vm.signedIn) SignIn(vm) else {
            Home(vm)
            val top = vm.stack.lastOrNull()
            if (top != null) {
                BackHandler(enabled = vm.working == null) { vm.back() }
                // Opaque and touch-proof, so nothing underneath can be tapped by accident.
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    when (top) {
                        is Screen.OrderDetail -> OrderScreen(vm, top.order)
                        is Screen.BookForm -> BookFormScreen(vm, top.id)
                        is Screen.Web -> WebScreen(vm, top)
                    }
                }
            }
        }
        vm.working?.let { Working(it) }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(bottom = 72.dp))
    }
}

@Composable
private fun Working(text: String) {
    BackHandler { }
    Box(
        Modifier.fillMaxSize().background(Color(0x66000000)).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { },
        contentAlignment = Alignment.Center,
    ) {
        Surface(shape = RoundedCornerShape(12.dp)) {
            Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                Spacer(Modifier.width(16.dp)); Text(text)
            }
        }
    }
}

@Composable
private fun SignIn(vm: AdminVm) {
    var user by rememberSaveable { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val ready = user.isNotBlank() && pass.isNotEmpty()
    fun go() { if (ready) { error = null; vm.signIn(user, pass) { error = it } } }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Arish Admin", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Navy)
        Text("Use the same username and password as the website admin panel.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("Username") }, singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next))
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), label = { Text("Password") }, singleLine = true,
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { go() }),
            trailingIcon = {
                IconButton({ show = !show }) {
                    Icon(if (show) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (show) "Hide password" else "Show password")
                }
            })
        error?.let { Text(it, Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(20.dp))
        Button({ go() }, Modifier.fillMaxWidth().height(52.dp), enabled = ready) { Text("Sign in") }
    }
}

@Composable
private fun Home(vm: AdminVm) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) {
        OrderWatcher.schedule(context)
        if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        if (vm.books.data == null) vm.loadBooks()
    }
    LifecycleResumeEffect(Unit) { if (!vm.orders.loading) vm.loadOrders(); onPauseOrDispose { } }
    BackHandler(enabled = tab != 0 && vm.stack.isEmpty()) { tab = 0 }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                val pending = vm.tabs.firstOrNull { it.path == "admin.php" }?.badge ?: 0
                @Composable
                fun item(i: Int, label: String, icon: ImageVector, badge: Int = 0, onClick: () -> Unit = { tab = i }) =
                    NavigationBarItem(tab == i, onClick, label = { Text(label) }, icon = {
                        BadgedBox({ if (badge > 0) Badge { Text("$badge") } }) { Icon(icon, null) }
                    })
                item(0, "Orders", Icons.AutoMirrored.Outlined.ReceiptLong, pending)
                item(1, "Books", Icons.AutoMirrored.Outlined.MenuBook)
                item(9, "Add book", Icons.Outlined.AddCircleOutline) { vm.openBook(0) }
                item(2, "More", Icons.Outlined.Apps)
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad)) {
            when (tab) {
                0 -> OrdersTab(vm)
                1 -> BooksTab(vm)
                else -> MoreTab(vm)
            }
        }
    }
}

/** Every other section of the admin panel. The list follows the website's own menu. */
@Composable
private fun MoreTab(vm: AdminVm) {
    var notify by remember { mutableStateOf(vm.store.notify) }
    var confirmOut by remember { mutableStateOf(false) }
    val fallback = listOf(
        "admin.php" to "Order Manager", "admin_panel_transfers.php" to "Panel Transfers", "admin_products.php" to "Books",
        "admin_stock.php" to "Stock", "admin_coupons.php" to "Coupons", "admin_banners.php" to "Banners",
        "admin_authors.php" to "Authors", "admin_testimonials.php" to "Testimonials", "admin_customers.php" to "Customers",
        "admin_reports.php" to "Reports", "admin_accounts.php" to "Accounts", "admin_settings.php" to "Settings",
    ).map { com.arish.admin.core.NavTab(it.first, it.second, 0) }
    val native = setOf("admin.php", "admin_products.php", "admin_product_edit.php")
    val (web, main) = vm.tabs.ifEmpty { fallback }.partition { it.path in native }
    val icons = mapOf(
        "admin_panel_transfers.php" to Icons.Outlined.SyncAlt, "admin_stock.php" to Icons.Outlined.Inventory2,
        "admin_coupons.php" to Icons.Outlined.LocalOffer, "admin_banners.php" to Icons.Outlined.Image,
        "admin_authors.php" to Icons.Outlined.Person, "admin_testimonials.php" to Icons.Outlined.FormatQuote,
        "admin_customers.php" to Icons.Outlined.People, "admin_reports.php" to Icons.Outlined.BarChart,
        "admin_accounts.php" to Icons.Outlined.AccountBalanceWallet, "admin_settings.php" to Icons.Outlined.Settings,
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text("More", Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        main.forEach { t -> MoreRow(icons[t.path] ?: Icons.Outlined.Web, t.label, t.badge) { vm.open(Screen.Web(t.path, t.label)) } }
        Text("Web versions", Modifier.padding(16.dp, 20.dp, 16.dp, 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        web.forEach { t -> MoreRow(Icons.Outlined.Language, "${t.label} (web)", 0) { vm.open(Screen.Web(t.path, t.label)) } }
        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        Row(Modifier.fillMaxWidth().padding(16.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("New order notifications")
                Text("Checks about every 15 minutes", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(notify, { notify = it; vm.store.notify = it })
        }
        MoreRow(Icons.AutoMirrored.Outlined.Logout, "Sign out", 0) { confirmOut = true }
        Text("Version ${BuildConfig.VERSION_NAME}", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (confirmOut) Confirm("Sign out?", "You will need the username and password to sign in again.", "Sign out", { confirmOut = false }) { vm.signOut() }
}

@Composable
private fun MoreRow(icon: ImageVector, label: String, badge: Int, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Navy); Spacer(Modifier.width(16.dp))
        Text(label, Modifier.weight(1f))
        if (badge > 0) Badge { Text("$badge") }
    }
}

@Composable
fun Confirm(title: String, text: String, yes: String, onClose: () -> Unit, danger: Boolean = false, onYes: () -> Unit) = AlertDialog(
    onDismissRequest = onClose, title = { Text(title) }, text = { Text(text) },
    confirmButton = {
        TextButton({ onClose(); onYes() }) { Text(yes, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
    },
    dismissButton = { TextButton(onClose) { Text("Back") } },
)

@Composable
fun SearchBox(value: String, hint: String, onChange: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(value) }
    OutlinedTextField(
        text, { text = it; onChange(it.trim()) }, Modifier.fillMaxWidth().padding(horizontal = 12.dp), placeholder = { Text(hint) }, singleLine = true,
        shape = RoundedCornerShape(10.dp), leadingIcon = { Icon(Icons.Outlined.Search, null) },
        trailingIcon = { if (text.isNotEmpty()) IconButton({ text = ""; onChange("") }) { Icon(Icons.Outlined.Close, "Clear search") } },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Color.White, focusedContainerColor = Color.White, unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant),
    )
}

@Composable
fun Problem(text: String, onRetry: () -> Unit, onWeb: () -> Unit) = Column(Modifier.fillMaxWidth().padding(24.dp)) {
    Text(text, color = MaterialTheme.colorScheme.onSurface)
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onRetry) { Text("Try again") }
        OutlinedButton(onWeb) { Text("Open web version") }
    }
}

@Composable
fun Pager(page: Int, pages: Int, go: (Int) -> Unit) {
    if (pages <= 1) return
    Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        OutlinedButton({ go(page - 1) }, enabled = page > 1) { Text("Previous") }
        Text("Page $page of $pages", style = MaterialTheme.typography.bodyMedium)
        OutlinedButton({ go(page + 1) }, enabled = page < pages) { Text("Next") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Bar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) = TopAppBar(
    title = { Text(title, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) },
    navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
    actions = actions, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.White),
)
