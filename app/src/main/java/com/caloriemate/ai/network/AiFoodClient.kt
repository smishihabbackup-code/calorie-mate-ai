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
    private val client = OkHttpClient.Builder().connectTimeout(25, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS).build()

    fun estimate(userText: String): NutritionResult {
        require(settings.apiKey.isNotBlank()) { "আগে Settings থেকে API Key দিন" }
        require(settings.baseUrl.startsWith("https://")) { "নিরাপত্তার জন্য HTTPS API URL ব্যবহার করুন" }
        val system = "You are a careful nutrition estimation assistant for Bangladesh. Estimate typical cooked-food portions. Never claim exactness. Return ONLY valid JSON with keys food_name, quantity, calories, protein_g, carbs_g, fat_g, advice. Numeric nutrition values only. Respond to advice in Bangla. If quantity is unclear, state your assumption in quantity."
        val body = JSONObject().put("model", settings.model).put("temperature", 0.2)
            .put("messages", org.json.JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", userText)))
        val request = Request.Builder().url(settings.baseUrl)
            .addHeader("Authorization", "Bearer ${settings.apiKey}")
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException("API error ${response.code}: ${raw.take(500)}")
            val content = JSONObject(raw).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
            val clean = content.substringAfter("{").let { "{" + it.substringBeforeLast("}") + "}" }
            val json = JSONObject(clean)
            return NutritionResult(
                json.optString("food_name", userText), json.optString("quantity", "পরিমাণ উল্লেখ নেই"),
                json.optDouble("calories", 0.0).toInt(), json.optDouble("protein_g", 0.0),
                json.optDouble("carbs_g", 0.0), json.optDouble("fat_g", 0.0), json.optString("advice", "")
            )
        }
    }
}
