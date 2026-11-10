package com.example.aarogya.gemini

import com.example.aarogya.data.Macros
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/** One food Gemini found in a photo, with its own calorie estimate for the visible portion. */
/** A logged food to get nutrients for. */
data class NutrientQuery(val name: String, val grams: Double?, val kcal: Double)

data class GeminiItem(val name: String, val portion: String, val grams: Double?, val kcal: Double, val macros: Macros? = null)

/** An HTTP failure; [retryable] errors (overload, rate limit, server) may succeed on another model. */
class GeminiException(val code: Int, message: String) : IOException(message) {
    val retryable: Boolean get() = code == 429 || code >= 500
}

/**
 * Sends a meal photo to the Gemini API (REST generateContent, structured JSON output) and returns
 * every food/drink it sees with a per-item calorie estimate. Pure JVM so it can be unit-tested.
 */
class GeminiFood(private val apiKey: String, private val models: List<String>) {

    /**
     * Tries each model in order, moving on only when one is overloaded, rate-limited or erroring.
     * Demand spikes are short, so if every model is busy it waits briefly and goes round once more.
     */
    fun analyze(jpeg: ByteArray): List<GeminiItem> = send(requestBody(jpeg).toString().toByteArray())

    /** Same as [analyze] for a typed description ("veg thali", "a plate of that spicy paneer thing"). */
    fun analyzeText(description: String): List<GeminiItem> = send(textRequestBody(description).toString().toByteArray())

    /** Carbs/protein/fibre for foods already logged, in the same order; null where Gemini gave no answer. */
    fun nutrients(foods: List<NutrientQuery>): List<Macros?> =
        send(nutrientRequestBody(foods).toString().toByteArray()) { parseNutrients(it, foods.size) }

    private fun send(body: ByteArray): List<GeminiItem> = send(body, ::parseResponse)

    private fun <T> send(body: ByteArray, parse: (String) -> T): T {
        var last: GeminiException? = null
        repeat(2) { round ->
            if (round > 0) Thread.sleep(RETRY_DELAY_MS)
            for (model in models.distinct()) {
                try {
                    return parse(call(model, body))
                } catch (e: GeminiException) {
                    if (!e.retryable) throw e
                    last = e
                }
            }
        }
        throw last ?: IOException("No Gemini model configured.")
    }

    private fun call(model: String, body: ByteArray): String {
        val conn = (URL("$BASE/models/$model:generateContent").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-goog-api-key", apiKey) // header, so the key never appears in URLs or logs
            connectTimeout = 15_000
            readTimeout = 60_000
        }
        try {
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) throw GeminiException(code, errorMessage(code, text))
            return text
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val BASE = "https://generativelanguage.googleapis.com/v1beta"
        /** Used when the configured model is overloaded (503s happen during demand spikes). */
        const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
        private const val RETRY_DELAY_MS = 2_000L

        const val PROMPT =
            "Identify every distinct food and drink visible in this meal photo. Use specific dish names, " +
                "including regional names where they apply (for example \"dal tadka\", \"aloo paratha\", \"masala dosa\", " +
                "\"chicken enchiladas\", \"pozole\"). List each item separately (a thali is several items). For each item give " +
                "the visible portion in everyday words (for example \"2 rotis\", \"1 katori\", \"1 cup\"), its estimated weight " +
                "in grams, estimated calories (kcal) for that portion as served, including cooking oil or ghee, and its " +
                "carbohydrates, protein and dietary fibre in grams. " +
                "If the photo contains no food, return an empty list."

        const val TEXT_PROMPT =
            "A person described what they ate. Split it into distinct foods and drinks using specific dish names " +
                "(regional names where they apply). For each give the portion in everyday words, estimated weight in grams " +
                "estimated calories (kcal) for that portion as typically served in a home or restaurant, and its " +
                "carbohydrates, protein and dietary fibre in grams. " +
                "Take every detail into account: size, number of espresso shots, milk type, sweetness level (for example " +
                "\"half sweet\"), ice, syrups, toppings, extra cheese, cooking style and brand or restaurant if named. " +
                "If no portion is given assume one normal serving. If it is not food, return an empty list. Description: "

        const val NUTRIENT_PROMPT =
            "For each numbered food portion below, estimate its carbohydrates, protein and dietary fibre in grams for " +
                "exactly that portion as typically prepared (stay consistent with the calories given). Answer every number. Foods:\n"

        fun nutrientRequestBody(foods: List<NutrientQuery>): JSONObject {
            val list = foods.mapIndexed { i, f ->
                "${i + 1}. ${f.name}" + (f.grams?.let { ", ${it.toInt()} g" } ?: "") + ", ${f.kcal.toInt()} kcal"
            }.joinToString("\n")
            val item = JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put("number", JSONObject().put("type", "INTEGER"))
                        .put("carbs_g", JSONObject().put("type", "NUMBER"))
                        .put("protein_g", JSONObject().put("type", "NUMBER"))
                        .put("fiber_g", JSONObject().put("type", "NUMBER")),
                )
                .put("required", JSONArray(listOf("number", "carbs_g", "protein_g", "fiber_g")))
            return request(JSONArray().put(JSONObject().put("text", NUTRIENT_PROMPT + list)), item)
        }

        /** Matches answers back by their number, so a skipped or reordered item can't shift the rest. */
        fun parseNutrients(body: String, count: Int): List<Macros?> {
            val out = arrayOfNulls<Macros>(count)
            val items = JSONObject(responseText(body).ifEmpty { return out.toList() }).optJSONArray("items") ?: return out.toList()
            for (i in 0 until items.length()) {
                val o = items.getJSONObject(i)
                val n = o.optInt("number", 0) - 1
                if (n in 0 until count) out[n] = macros(o)
            }
            return out.toList()
        }

        fun requestBody(jpeg: ByteArray): JSONObject = body(
            JSONArray()
                .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", Base64.getEncoder().encodeToString(jpeg))))
                .put(JSONObject().put("text", PROMPT)),
        )

        fun textRequestBody(description: String): JSONObject =
            body(JSONArray().put(JSONObject().put("text", TEXT_PROMPT + description.trim())))

        private fun body(parts: JSONArray): JSONObject {
            val item = JSONObject()
                .put("type", "OBJECT")
                .put(
                    "properties", JSONObject()
                        .put("name", JSONObject().put("type", "STRING"))
                        .put("portion", JSONObject().put("type", "STRING"))
                        .put("grams", JSONObject().put("type", "NUMBER"))
                        .put("kcal", JSONObject().put("type", "NUMBER"))
                        .put("carbs_g", JSONObject().put("type", "NUMBER"))
                        .put("protein_g", JSONObject().put("type", "NUMBER"))
                        .put("fiber_g", JSONObject().put("type", "NUMBER")),
                )
                .put("required", JSONArray(listOf("name", "portion", "kcal", "carbs_g", "protein_g", "fiber_g")))
            return request(parts, item)
        }

        private fun request(parts: JSONArray, item: JSONObject): JSONObject {
            val schema = JSONObject()
                .put("type", "OBJECT")
                .put("properties", JSONObject().put("items", JSONObject().put("type", "ARRAY").put("items", item)))
                .put("required", JSONArray(listOf("items")))
            return JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                .put(
                    "generationConfig", JSONObject()
                        .put("response_mime_type", "application/json")
                        .put("response_schema", schema)
                        .put("temperature", 0.2),
                )
        }

        /** Reads candidates[0].content.parts[*].text (skipping "thought" parts), which holds the JSON matching our schema. */
        fun parseResponse(body: String): List<GeminiItem> {
            val text = responseText(body)
            if (text.isEmpty()) return emptyList()
            val items = JSONObject(text).optJSONArray("items") ?: return emptyList()
            return (0 until items.length()).mapNotNull { i ->
                val o = items.getJSONObject(i)
                val name = o.optString("name").trim()
                val kcal = o.optDouble("kcal")
                if (name.isEmpty() || kcal.isNaN() || kcal < 0) return@mapNotNull null
                GeminiItem(
                    name = name.replaceFirstChar { it.uppercase() },
                    portion = o.optString("portion").trim(),
                    grams = o.optDouble("grams").takeIf { !it.isNaN() && it > 0 },
                    kcal = kcal,
                    macros = macros(o),
                )
            }
        }

        private fun responseText(body: String): String {
            val candidate = JSONObject(body).optJSONArray("candidates")?.optJSONObject(0)
                ?: throw IOException("Gemini returned no answer (the photo may have been blocked).")
            val parts = candidate.optJSONObject("content")?.optJSONArray("parts") ?: return ""
            return (0 until parts.length()).map { parts.getJSONObject(it) }
                .filterNot { it.optBoolean("thought") }
                .joinToString("") { it.optString("text") }
                .trim()
        }

        /** All three nutrients, or none: a partial answer would make daily totals misleading. */
        private fun macros(o: JSONObject): Macros? {
            val v = listOf("carbs_g", "protein_g", "fiber_g").map { o.optDouble(it) }
            if (v.any { it.isNaN() || it < 0 }) return null
            return Macros(v[0], v[1], v[2])
        }

        fun errorMessage(code: Int, body: String): String {
            val detail = runCatching { JSONObject(body).getJSONObject("error").optString("message") }.getOrNull().orEmpty()
            return when (code) {
                // Google reports a bad key as 400 INVALID_ARGUMENT, not 401.
                400 if detail.contains("API key", ignoreCase = true) -> "Gemini API key is invalid or not allowed — check GEMINI_API_KEY."
                400 -> "Gemini rejected the request${if (detail.isNotEmpty()) ": $detail" else "."}"
                401, 403 -> "Gemini API key is invalid or not allowed — check GEMINI_API_KEY."
                404 -> "Gemini model not found — check GEMINI_MODEL."
                429 -> "Gemini quota reached — try again shortly."
                503 -> "Gemini is overloaded right now — try again in a minute."
                in 500..599 -> "Gemini is unavailable right now — try again."
                else -> "Gemini error $code"
            }
        }
    }
}
