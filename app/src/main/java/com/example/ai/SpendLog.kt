package com.example.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

internal object SpendLog {
    private val writer by lazy { Executors.newSingleThreadExecutor() }
    @Volatile private var file: File? = null

    fun initialize(context: Context) {
        runCatching { file = File(context.noBackupFilesDir, "spend-usage.jsonl") }
    }

    fun chat(timestamp: Long, usage: SpendUsage) {
        runCatching {
            val rows = JSONArray()
            usage.snapshot().forEach { (model, tokens) ->
                rows.put(JSONObject().put("model", model)
                    .put("input_tokens", tokens.input).put("output_tokens", tokens.output))
            }
            append(JSONObject().put("timestamp", timestamp).put("type", "chat")
                .put("models", rows).put("unknown", usage.isUnknown()))
        }
    }

    fun media(timestamp: Long, type: String, model: String?, quantity: Int) {
        runCatching {
            append(JSONObject().put("timestamp", timestamp).put("type", type)
                .put("model", model ?: JSONObject.NULL).put("quantity", quantity)
                .put("unknown", model == null))
        }
    }

    private fun append(record: JSONObject) {
        runCatching {
            val destination = file ?: return
            val line = record.toString() + "\n"
            writer.execute { runCatching { destination.appendText(line) } }
        }
    }

    /** Called on an IO dispatcher; malformed or interrupted records are ignored. */
    fun read(): List<JSONObject> = runCatching {
        file?.takeIf { it.exists() }?.useLines { lines ->
            lines.mapNotNull { runCatching { JSONObject(it) }.getOrNull() }.toList()
        } ?: emptyList()
    }.getOrDefault(emptyList())
}
