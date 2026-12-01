package com.caloriemate.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.caloriemate.ai.data.*
import com.caloriemate.ai.network.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

private val Green = Color(0xFF176B4D)
private val Pale = Color(0xFFF3F7F4)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dao = AppDatabase.get(this).foodDao()
        val settings = ApiSettings(this)
        setContent { MaterialTheme(colorScheme = lightColorScheme(primary = Green, background = Pale)) { CalorieMateApp(dao, settings) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalorieMateApp(dao: FoodDao, settings: ApiSettings) {
    val scope = rememberCoroutineScope()
    val todayStart = remember { LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }
    val tomorrow = remember { LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }
    val entries by dao.entriesBetween(todayStart, tomorrow).collectAsState(initial = emptyList())
    var tab by remember { mutableStateOf(0) }
    var foodText by remember { mutableStateOf("") }
    var meal by remember { mutableStateOf("Breakfast") }
    var target by remember { mutableIntStateOf(2000) }
    var proteinTarget by remember { mutableIntStateOf(100) }
    var result by remember { mutableStateOf<NutritionResult?>(null) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var apiUrl by remember { mutableStateOf(settings.baseUrl) }
    var apiKey by remember { mutableStateOf(settings.apiKey) }
    var model by remember { mutableStateOf(settings.model) }
    val calories = entries.sumOf { it.calories }
    val protein = entries.sumOf { it.protein }
    val carbs = entries.sumOf { it.carbs }
    val fat = entries.sumOf { it.fat }

    Scaffold(topBar = {
        TopAppBar(title = { Column { Text("CalorieMate AI", fontWeight = FontWeight.Bold); Text("আপনার প্রতিদিনের পুষ্টি সঙ্গী", fontSize = 11.sp, color = Color.Gray) } }, actions = { TextButton(onClick = { showSettings = true }) { Text("API Settings") } })
    }, bottomBar = {
        NavigationBar { NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Text("⌂") }, label = { Text("আজকের হিসাব") }); NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Text("＋") }, label = { Text("খাবার যোগ") }) }
    }) { padding ->
        if (showSettings) AlertDialog(onDismissRequest = { showSettings = false }, title = { Text("Custom AI API Settings") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(apiUrl, { apiUrl = it }, label = { Text("API URL") }, singleLine = true)
                OutlinedTextField(apiKey, { apiKey = it }, label = { Text("API Key") }, singleLine = true)
                OutlinedTextField(model, { model = it }, label = { Text("Model") }, singleLine = true)
                Text("OpenAI-compatible Chat Completions endpoint ব্যবহার করুন। API Key ডিভাইসে encrypted storage-এ রাখা হয়।", fontSize = 12.sp, color = Color.Gray)
            }
        }, confirmButton = { TextButton(onClick = { settings.baseUrl = apiUrl; settings.apiKey = apiKey; settings.model = model; showSettings = false; message = "API settings সংরক্ষিত হয়েছে" }) { Text("Save") } }, dismissButton = { TextButton(onClick = { showSettings = false }) { Text("Cancel") } })

        if (tab == 0) LazyColumn(Modifier.padding(padding).fillMaxSize().background(Pale).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Green), shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp)) {
                        Text("আজকের ক্যালরি গ্রহণ", color = Color.White.copy(alpha = .8f))
                        Text("$calories kcal", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                        LinearProgressIndicator(progress = { (calories.toFloat() / target).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), color = Color(0xFFB9E7CB), trackColor = Color.White.copy(alpha = .25f))
                        Text("লক্ষ্য: $target kcal  •  বাকি: ${(target - calories).coerceAtLeast(0)} kcal", color = Color.White)
                    }
                }
            }
            item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { MacroCard("Protein", "${"%.1f".format(protein)}g", Modifier.weight(1f)); MacroCard("Carbs", "${"%.1f".format(carbs)}g", Modifier.weight(1f)); MacroCard("Fat", "${"%.1f".format(fat)}g", Modifier.weight(1f)) } }
            item { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) { Text("আজকের খাবার", fontSize = 18.sp, fontWeight = FontWeight.Bold); TextButton(onClick = { tab = 1 }) { Icon(Icons.Default.Add, null); Text("যোগ করুন") } } }
            if (entries.isEmpty()) item { Text("আজ এখনো কোনো খাবার যোগ করেননি। ‘খাবার যোগ’ থেকে শুরু করুন।", color = Color.Gray) }
            items(entries, key = { it.id }) { entry ->
                Card(shape = RoundedCornerShape(14.dp)) { Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(entry.foodName, fontWeight = FontWeight.SemiBold); Text("${entry.mealType} • ${entry.quantity}", fontSize = 12.sp, color = Color.Gray); Text("P ${entry.protein}g  C ${entry.carbs}g  F ${entry.fat}g", fontSize = 11.sp, color = Color.Gray) }
                    Text("${entry.calories} kcal", color = Green, fontWeight = FontWeight.Bold)
                    IconButton(onClick = { scope.launch { dao.delete(entry.id) } }) { Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color.Gray) }
                } }
            }
            item { OutlinedButton(onClick = { showSettings = true }, modifier = Modifier.fillMaxWidth()) { Text("লক্ষ্য ও API Settings") } }
        } else Column(Modifier.padding(padding).fillMaxSize().background(Pale).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("খাবার যোগ করুন", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("খাবারের নাম ও পরিমাণ লিখুন। উদাহরণ: ২ কাপ ভাত, ১ পিস পাঙাশ মাছ, ১০০ গ্রাম ছোলা ভুনা।", color = Color.Gray)
            OutlinedTextField(foodText, { foodText = it }, modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("আজ কী খেয়েছেন?") }, placeholder = { Text("বাংলা বা English-এ লিখুন...") })
            var expanded by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
                OutlinedTextField(meal, {}, readOnly = true, modifier = Modifier.menuAnchor().fillMaxWidth(), label = { Text("Meal") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) })
                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) { listOf("Breakfast", "Lunch", "Dinner", "Snacks").forEach { DropdownMenuItem(text = { Text(it) }, onClick = { meal = it; expanded = false }) } }
            }
            Button(onClick = {
                if (foodText.isBlank()) { message = "খাবারের নাম লিখুন"; return@Button }
                loading = true; message = "AI হিসাব করছে..."; result = null
                scope.launch {
                    try { result = withContext(Dispatchers.IO) { AiFoodClient(settings).estimate(foodText) }; message = "হিসাব তৈরি হয়েছে—যাচাই করে Save করুন" }
                    catch (e: Exception) { message = e.message ?: "AI request ব্যর্থ হয়েছে" }
                    finally { loading = false }
                }
            }, enabled = !loading, modifier = Modifier.fillMaxWidth()) { if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White) else Text("AI দিয়ে ক্যালরি হিসাব করুন") }
            if (message.isNotBlank()) Text(message, color = if (result != null) Green else Color.Gray, fontSize = 13.sp)
            result?.let { r ->
                Card(shape = RoundedCornerShape(18.dp)) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(r.foodName, fontWeight = FontWeight.Bold, fontSize = 18.sp); Text(r.quantity, color = Color.Gray, fontSize = 12.sp)
                    Text("${r.calories} kcal", color = Green, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                    Text("Protein ${r.protein}g  •  Carbs ${r.carbs}g  •  Fat ${r.fat}g")
                    if (r.advice.isNotBlank()) Text("AI পরামর্শ: ${r.advice}", fontSize = 13.sp)
                    Button(onClick = { scope.launch { dao.insert(FoodEntry(foodName = r.foodName, mealType = meal, quantity = r.quantity, calories = r.calories, protein = r.protein, carbs = r.carbs, fat = r.fat)); foodText = ""; result = null; message = "খাবার সংরক্ষণ করা হয়েছে"; tab = 0 } }, modifier = Modifier.fillMaxWidth()) { Text("রেকর্ড Save করুন") }
                } }
            }
        }
    }
}

@Composable
private fun MacroCard(title: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier, shape = RoundedCornerShape(14.dp)) { Column(Modifier.padding(12.dp)) { Text(title, color = Color.Gray, fontSize = 11.sp); Text(value, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Green) } }
}
