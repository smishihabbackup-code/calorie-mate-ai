package com.caloriemate.ai.network

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

 data class NutritionResult(
    val foodName: String, val quantity: String, val calories: Int,
    val protein: Double, val carbs: Double, val fat: Double, val advice: String
)

class AiFoodClient(private val settings: ApiSettings) {
    private val client = OkHttpClient.Builder().connectTimeout(25, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).build()

    fun estimate(userText: String): NutritionResult {
        require(settings.apiKey.isNotBlank()) { "আগে Settings থেকে API Key দিন" }
        val url = normalizeEndpoint(settings.baseUrl)
        require(url.startsWith("https://")) { "নিরাপত্তার জন্য HTTPS API URL ব্যবহার করুন" }
        val key = settings.apiKey.removePrefix("Bearer ").trim()
        val system = "You are a careful nutrition estimation assistant for Bangladesh. Estimate typical cooked-food portions. Never claim exactness. Return ONLY valid JSON with keys food_name, quantity, calories, protein_g, carbs_g, fat_g, advice. Numeric nutrition values only. Respond to advice in Bangla. If quantity is unclear, state your assumption in quantity."
        val body = JSONObject().put("model", settings.model).put("temperature", 0.2)
            .put("messages", org.json.JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", userText)))
        val request = Request.Builder().url(url)
            .addHeader("Authorization", "Bearer $key")
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException("API error ${response.code}: ${raw.take(500)}")
            val content = try {
                JSONObject(raw).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "")
            } catch (e: Exception) {
                throw IllegalStateException("API response বোঝা যায়নি: ${raw.take(300)}")
            }
            val start = content.indexOf('{')
            val end = content.lastIndexOf('}')
            if (start < 0 || end <= start) throw IllegalStateException("AI JSON ফেরত দেয়নি: ${content.take(300)}")
            val json = JSONObject(content.substring(start, end + 1))
            return NutritionResult(
                json.optString("food_name", userText), json.optString("quantity", "পরিমাণ উল্লেখ নেই"),
                num(json, "calories").toInt(), num(json, "protein_g"),
                num(json, "carbs_g"), num(json, "fat_g"), json.optString("advice", "")
            )
        }
    }

    // DeepSeek-এর মতো provider-এ base URL দিলেও যেন কাজ করে: /chat/completions না থাকলে যোগ করা হয়
    private fun normalizeEndpoint(raw: String): String {
        val u = raw.trim().trimEnd('/')
        return if (u.endsWith("/chat/completions")) u else "$u/chat/completions"
    }

    // সংখ্যা যদি "250 kcal" বা "12g"-এর মতো string আসে, তখনও পড়তে পারবে
    private fun num(json: JSONObject, key: String): Double {
        val v = json.opt(key) ?: return 0.0
        if (v is Number) return v.toDouble()
        return Regex("-?\\d+(\\.\\d+)?").find(v.toString())?.value?.toDoubleOrNull() ?: 0.0
    }
}
