package com.example.ui.apartment

import android.content.Context
import org.json.JSONObject

data class RoomRect(val x: Float, val y: Float, val w: Float, val h: Float) {
    val right get() = x + w
    val bottom get() = y + h
    fun overlaps(other: RoomRect) =
        x < other.right - .001f && right > other.x + .001f &&
            y < other.bottom - .001f && bottom > other.y + .001f
}

data class ApartmentZone(
    val id: String, val label: String, val feature: String, val rect: RoomRect,
    val anchorX: Float, val anchorY: Float, val seated: Boolean, val interactive: Boolean
)

data class ApartmentBlueprint(val aspect: Float, val floorY: Float, val zones: List<ApartmentZone>) {
    val stations get() = zones.filter { it.interactive }

    // Coordinates here are screen dp, not artwork pixels. Return no map targets if the
    // available space is insufficient; the labelled 48 dp controls remain available.
    fun touchTargets(width: Float, height: Float): Map<String, RoomRect> {
        if (width < 320f || height < 160f) return emptyMap()
        fun visual(z: ApartmentZone) = RoomRect(z.rect.x * width, z.rect.y * height, z.rect.w * width, z.rect.h * height)
        val result = linkedMapOf<String, RoomRect>()
        var rightLimit = width
        // Pack the four floor stations from right to left so enlarged hit areas never overlap.
        for (id in listOf("easel", "workstation", "turntable", "couch")) {
            val v = visual(stations.first { it.id == id })
            val right = minOf(rightLimit, maxOf(v.right, v.x + 48f))
            val left = minOf(v.x, right - 48f).coerceAtLeast(0f)
            val h = maxOf(48f, v.h).coerceAtMost(height)
            val y = (v.y + (v.h - h) / 2f).coerceIn(0f, height - h)
            result[id] = RoomRect(left, y, right - left, h)
            rightLimit = left
        }
        for (id in listOf("bookshelf", "corkboard")) {
            val v = visual(stations.first { it.id == id })
            val w = maxOf(48f, v.w)
            val h = maxOf(48f, v.h)
            result[id] = RoomRect((v.x + (v.w - w)/2).coerceIn(0f, width-w),
                (v.y + (v.h-h)/2).coerceIn(0f, height-h), w, h)
        }
        val targets = result.values.toList()
        if (targets.any { it.w < 47.999f || it.h < 47.999f } ||
            targets.indices.any { i -> (i+1 until targets.size).any { j -> targets[i].overlaps(targets[j]) } }) return emptyMap()
        return result
    }

    companion object {
        fun parse(text: String): ApartmentBlueprint {
            val json = JSONObject(text)
            val room = json.getJSONObject("room")
            val list = json.getJSONArray("zones")
            val zones = (0 until list.length()).map { i ->
                val z = list.getJSONObject(i)
                val r = z.getJSONArray("rect")
                val a = z.optJSONArray("starai_spot")
                ApartmentZone(z.getString("id"), z.getString("label"), z.optString("feature"),
                    RoomRect(r.getDouble(0).toFloat(), r.getDouble(1).toFloat(), r.getDouble(2).toFloat(), r.getDouble(3).toFloat()),
                    a?.getDouble(0)?.toFloat() ?: 0f, a?.getDouble(1)?.toFloat() ?: 0f,
                    z.optString("anchor") == "seat", z.optBoolean("interactive", true))
            }
            return ApartmentBlueprint(room.getDouble("aspect_ratio").toFloat(), room.getDouble("floor_line_y").toFloat(), zones)
        }

        fun load(context: Context) = context.assets.open("apartment/blueprint.json")
            .bufferedReader().use { parse(it.readText()) }
    }
}
