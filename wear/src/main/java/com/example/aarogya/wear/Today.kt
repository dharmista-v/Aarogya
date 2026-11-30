package com.example.aarogya.wear

import android.content.Context
import android.net.Uri
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Today's numbers as the phone app sends them (see the phone's `WatchSync`, which uses the same paths
 * and keys). Everything arrives already worded, so the watch only displays it.
 */
data class Today(
    val dayLabel: String,
    val label: String,
    val value: String,
    val detail: String,
    val tone: String,
    val updated: Long,
    val supplements: List<WatchSupplement>,
    val foods: List<WatchFood> = emptyList(),
    val trend: List<TrendDay> = emptyList(),
    val trendSummary: String = "",
    /** "Slept 7h 12m · 91%" from WHOOP, or blank. */
    val sleep: String = "",
) {
    companion object {
        const val PATH = "/aarogya/today"
        const val TAKEN_PATH = "/aarogya/supplement-taken"
        const val LOG_FOOD_PATH = "/aarogya/log-food"

        fun from(map: DataMap): Today {
            val ids = map.getLongArray("supp_ids") ?: LongArray(0)
            val names = map.getStringArrayList("supp_names").orEmpty()
            val doses = map.getStringArrayList("supp_doses").orEmpty()
            val times = map.getStringArrayList("supp_times").orEmpty()
            val taken = map.getLongArray("supp_taken") ?: LongArray(0)
            val foodNames = map.getStringArrayList("food_names").orEmpty()
            val foodMeals = map.getStringArrayList("food_meals").orEmpty()
            val foodStatus = map.getStringArrayList("food_status").orEmpty()
            val foodKcal = map.getLongArray("food_kcal") ?: LongArray(0)
            val trendDays = map.getStringArrayList("trend_days").orEmpty()
            val trendIn = map.getLongArray("trend_in") ?: LongArray(0)
            val trendOut = map.getLongArray("trend_out") ?: LongArray(0)
            return Today(
                dayLabel = map.getString("day_label", ""),
                label = map.getString("label", ""),
                value = map.getString("value", ""),
                detail = map.getString("detail", ""),
                tone = map.getString("tone", "NEUTRAL"),
                updated = map.getLong("updated"),
                supplements = ids.indices.map { i ->
                    WatchSupplement(ids[i], names.getOrElse(i) { "" }, doses.getOrElse(i) { "" }, times.getOrElse(i) { "" }, taken.getOrElse(i) { 0 } > 0)
                },
                foods = foodNames.indices.map { i ->
                    WatchFood(foodNames[i], foodMeals.getOrElse(i) { "" }, foodKcal.getOrElse(i) { 0 }, foodStatus.getOrElse(i) { "DONE" })
                },
                trend = trendDays.indices.map { i -> TrendDay(trendDays[i], trendIn.getOrElse(i) { 0 }, trendOut.getOrElse(i) { 0 }) },
                trendSummary = map.getString("trend_summary", ""),
                sleep = map.getString("sleep", ""),
            )
        }
    }
}

/** A food logged today; PENDING ones are still being analysed on the phone, FAILED ones need a look there. */
data class WatchFood(val name: String, val meal: String, val kcal: Long, val status: String)

/** One day of the last week. [kcalOut] is 0 when the burn isn't known (no WHOOP and no base burn). */
data class TrendDay(val label: String, val kcalIn: Long, val kcalOut: Long) {
    val net: Long? get() = if (kcalIn > 0 && kcalOut > 0) kcalIn - kcalOut else null
}

data class WatchSupplement(val id: Long, val name: String, val dose: String, val time: String, val taken: Boolean)

/** Reads the phone's latest numbers and sends supplement ticks back. */
object PhoneLink {
    suspend fun load(context: Context): Today? = runCatching {
        val items = Wearable.getDataClient(context).getDataItems(Uri.Builder().scheme(PutDataRequest.WEAR_URI_SCHEME).path(Today.PATH).build()).await()
        try {
            items.firstOrNull()?.let { Today.from(DataMapItem.fromDataItem(it).dataMap) }
        } finally {
            items.release()
        }
    }.getOrNull()

    /** Sends a spoken or typed meal to the phone, which logs it and has Gemini work out the calories. */
    suspend fun logFood(context: Context, text: String): Boolean = runCatching {
        val nodes = Wearable.getNodeClient(context).connectedNodes.await()
        if (nodes.isEmpty()) return false
        nodes.forEach { Wearable.getMessageClient(context).sendMessage(it.id, Today.LOG_FOOD_PATH, text.toByteArray()).await() }
        true
    }.getOrDefault(false)

    /** Tells the phone a supplement was taken (or unticked). Returns false when no phone is reachable. */
    suspend fun setTaken(context: Context, id: Long, taken: Boolean): Boolean = runCatching {
        val nodes = Wearable.getNodeClient(context).connectedNodes.await()
        if (nodes.isEmpty()) return false
        val payload = "$id:${if (taken) 1 else 0}".toByteArray()
        nodes.forEach { Wearable.getMessageClient(context).sendMessage(it.id, Today.TAKEN_PATH, payload).await() }
        true
    }.getOrDefault(false)
}

suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
}
