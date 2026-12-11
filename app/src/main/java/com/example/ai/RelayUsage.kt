package com.example.ai

import com.example.auth.RelayTokenSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Today's estimated spending through the relay, and the daily cap (null when the cap is off or not tracked). */
data class SpendToday(val tracking: Boolean, val spentUsd: Double, val limitUsd: Double?) {
    /** One line for Settings. */
    fun describe(): String = when {
        !tracking -> "Daily spending cap: not on yet. The relay has no usage store, so only the per-minute limits apply."
        limitUsd == null -> "Spent today: ${usd(spentUsd)} (no daily cap set)."
        spentUsd >= limitUsd -> "Spent today: ${usd(spentUsd)} of ${usd(limitUsd)}. The cap is reached; it resets at midnight UTC."
        else -> "Spent today: ${usd(spentUsd)} of ${usd(limitUsd)} (an estimate; resets at midnight UTC)."
    }

    companion object {
        fun usd(v: Double): String = "$" + String.format(java.util.Locale.US, "%.2f", v)

        /** Parses the relay's GET /v1/usage answer. */
        fun parse(json: String): SpendToday {
            val o = JSONObject(json)
            return SpendToday(
                tracking = o.optBoolean("tracking", false),
                spentUsd = o.optDouble("spent_usd", 0.0).takeIf { it.isFinite() } ?: 0.0,
                limitUsd = if (o.isNull("limit_usd")) null else o.optDouble("limit_usd").takeIf { it.isFinite() }
            )
        }
    }
}

/** Asks the relay how much has been spent today. Sends only the sign-in token. */
class RelayUsage(
    private val relayUrl: String,
    private val tokens: RelayTokenSource,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    suspend fun today(): Result<SpendToday> = withContext(Dispatchers.IO) {
        try {
            if (relayUrl.isBlank()) return@withContext Result.failure(Exception("the relay isn't set up in this build"))
            val request = Request.Builder()
                .url(relayUrl.trimEnd('/') + "/v1/usage")
                .header("Authorization", "Bearer ${tokens.idToken()}")
                .get()
                .build()
            client.newCall(request).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val message = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }
                        .getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP ${res.code}"
                    return@withContext Result.failure(Exception(message))
                }
                Result.success(SpendToday.parse(body))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: e.javaClass.simpleName))
        }
    }
}
