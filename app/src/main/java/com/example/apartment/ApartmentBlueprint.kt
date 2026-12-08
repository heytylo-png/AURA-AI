package com.example.apartment

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * A rectangle in the room, as fractions of the room (0 to 1, origin top-left): [x, y, w, h].
 * The blueprint uses three per station: the art bounds, the touch area and the camera frame.
 */
data class RoomRect(val x: Float, val y: Float, val w: Float, val h: Float) {
    val right get() = x + w
    val bottom get() = y + h
    val centerX get() = x + w / 2f
    val centerY get() = y + h / 2f

    /** Whether the two rectangles share some area (touching edges don't count). */
    fun overlaps(other: RoomRect, slack: Float = 0.0005f): Boolean =
        x < other.right - slack && other.x < right - slack && y < other.bottom - slack && other.y < bottom - slack

    fun insideRoom(slack: Float = 0.0005f): Boolean =
        w > 0f && h > 0f && x >= -slack && y >= -slack && right <= 1f + slack && bottom <= 1f + slack
}

/** A point in the room, as fractions of the room. */
data class RoomPoint(val x: Float, val y: Float) {
    fun insideRoom(): Boolean = x in 0f..1f && y in 0f..1f
}

/** One zone of the room. Only the six stations are [interactive]; the window is decoration. */
data class Zone(
    val id: String,
    val mapsTo: String,
    /** Where the art is drawn. */
    val rect: RoomRect,
    /** The touch area: larger than the art for small things like the easel. */
    val hitRect: RoomRect?,
    /** What the camera shows when it looks at this station. */
    val focusRect: RoomRect?,
    /** Where Starai stands (bottom-centre of a standing pose). */
    val footAnchor: RoomPoint?,
    /** Where Starai sits (bottom-centre of a seated pose), e.g. the couch. */
    val seatAnchor: RoomPoint?,
    val interactive: Boolean,
    val opens: String?,
    /** How Starai is drawn at this station (size, facing, layer); null for the window. */
    val placement: StationPlacement? = null
) {
    /** Where Starai is placed at this station: seated if it has a seat, else standing. */
    val staraiAnchor: RoomPoint? get() = seatAnchor ?: footAnchor
}

/** The room's layout, read from the bundled blueprint JSON. */
data class Blueprint(
    val name: String,
    val aspectRatio: Float,
    val floorLineY: Float,
    val tapTargetMinDp: Float,
    /** Starai's placeholder size, as fractions of the room. */
    val staraiHeightFrac: Float,
    val staraiWidthFrac: Float,
    val zones: List<Zone>,
    /** Layer ids, back to front. */
    val layers: List<String>,
    /** Per-pose frame table, by art id ("idle", "thinking", ...). */
    val poses: Map<String, PoseFrame> = emptyMap()
) {
    fun zone(id: String): Zone? = zones.firstOrNull { it.id == id }
    fun zone(station: Station): Zone = zone(station.id) ?: error("The blueprint has no ${station.id}")
    val window: Zone? get() = zone("window")
}

/** Loads and checks the blueprint. Kept free of the screen, so it's unit-tested directly. */
object ApartmentBlueprint {
    const val ASSET = "apartment/blueprint_v0_1.json"

    /** The bundled blueprint. Throws [IllegalArgumentException] with a readable reason if it's broken. */
    fun load(context: Context): Blueprint =
        parse(context.assets.open(ASSET).bufferedReader().use { it.readText() })

    fun parse(json: String): Blueprint {
        val root = runCatching { JSONObject(json) }.getOrElse { throw IllegalArgumentException("The blueprint isn't valid JSON: ${it.message}") }
        val room = root.optJSONObject("room") ?: throw IllegalArgumentException("The blueprint has no \"room\"")
        val placement = root.optJSONObject("placement")
        val zonesJson = root.optJSONArray("zones") ?: throw IllegalArgumentException("The blueprint has no \"zones\"")
        val zones = (0 until zonesJson.length()).map { i ->
            val z = zonesJson.getJSONObject(i)
            val id = z.optString("id").ifBlank { throw IllegalArgumentException("Zone ${i + 1} has no id") }
            Zone(
                id = id,
                mapsTo = z.optString("maps_to"),
                rect = rect(z.optJSONArray("rect")) ?: throw IllegalArgumentException("Zone $id has no rect"),
                hitRect = rect(z.optJSONArray("hit_rect")),
                focusRect = rect(z.optJSONArray("focus_rect")),
                footAnchor = point(z.optJSONArray("foot_anchor")),
                seatAnchor = point(z.optJSONArray("seat_anchor")),
                interactive = z.optBoolean("interactive", true),
                opens = z.optString("opens").takeIf { it.isNotBlank() },
                placement = z.optJSONObject("starai")?.let { p ->
                    StationPlacement(
                        scale = p.optDouble("scale", Double.NaN).toFloat(),
                        facing = Facing.of(p.optString("facing")),
                        drawAfterLayer = p.optString("draw_after_layer")
                    )
                }
            )
        }
        val layers = root.optJSONArray("layers_back_to_front")?.let { arr ->
            (0 until arr.length()).map { i -> arr.optJSONObject(i)?.optString("id") ?: arr.optString(i) }
        }.orEmpty()
        val blueprint = Blueprint(
            name = root.optString("name"),
            aspectRatio = room.optDouble("aspect_ratio", Double.NaN).toFloat(),
            floorLineY = room.optDouble("floor_line_y", Double.NaN).toFloat(),
            tapTargetMinDp = root.optDouble("tap_target_min_dp", 48.0).toFloat(),
            staraiHeightFrac = placement?.optDouble("height_frac_of_room", 0.3)?.toFloat() ?: 0.3f,
            staraiWidthFrac = placement?.optDouble("est_width_frac_of_room", 0.1)?.toFloat() ?: 0.1f,
            zones = zones,
            layers = layers,
            poses = poses(root.optJSONObject("starai_poses"))
        )
        val problems = problems(blueprint)
        require(problems.isEmpty()) { "The blueprint has problems: " + problems.joinToString("; ") }
        return blueprint
    }

    /** Everything wrong with [b]; empty when it's usable. */
    fun problems(b: Blueprint): List<String> {
        val out = mutableListOf<String>()
        if (!(b.aspectRatio > 0f)) out += "aspect_ratio must be above 0"
        if (b.floorLineY !in 0f..1f) out += "floor_line_y must be between 0 and 1"
        if (b.tapTargetMinDp < 48f) out += "tap_target_min_dp must be at least 48"
        val ids = b.zones.map { it.id }
        ids.groupBy { it }.filter { it.value.size > 1 }.keys.forEach { out += "zone $it appears twice" }
        val interactive = b.zones.filter { it.interactive }.map { it.id }.toSet()
        val wanted = Station.entries.map { it.id }.toSet()
        if (interactive != wanted) out += "the interactive zones must be exactly ${wanted.sorted()}, found ${interactive.sorted()}"
        for (z in b.zones) {
            if (!z.rect.insideRoom()) out += "${z.id}: rect is outside the room"
            if (!z.interactive) continue
            val hit = z.hitRect
            val focus = z.focusRect
            if (hit == null) out += "${z.id}: no hit_rect" else if (!hit.insideRoom()) out += "${z.id}: hit_rect is outside the room"
            if (focus == null) out += "${z.id}: no focus_rect" else if (!focus.insideRoom()) out += "${z.id}: focus_rect is outside the room"
            val anchor = z.staraiAnchor
            if (anchor == null) out += "${z.id}: no foot_anchor or seat_anchor" else if (!anchor.insideRoom()) out += "${z.id}: anchor is outside the room"
        }
        val stations = b.zones.filter { it.interactive && it.hitRect != null }
        for (i in stations.indices) for (j in i + 1 until stations.size) {
            if (stations[i].hitRect!!.overlaps(stations[j].hitRect!!)) out += "hit_rects of ${stations[i].id} and ${stations[j].id} overlap"
        }
        out += ApartmentRules.placementProblems(b)
        return out
    }

    private fun poses(o: JSONObject?): Map<String, PoseFrame> {
        if (o == null) return emptyMap()
        return o.keys().asSequence().associateWith { id ->
            val p = o.getJSONObject(id)
            val size = p.optJSONArray("size_px")
            PoseFrame(
                id = id,
                image = p.optString("image"),
                widthPx = size?.optInt(0) ?: 0,
                heightPx = size?.optInt(1) ?: 0,
                anchor = point(p.optJSONArray("anchor")) ?: RoomPoint(Float.NaN, Float.NaN),
                offset = point(p.optJSONArray("offset")) ?: RoomPoint(0f, 0f),
                scale = p.optDouble("scale", Double.NaN).toFloat(),
                faces = Facing.of(p.optString("faces"))
            )
        }
    }

    private fun rect(a: JSONArray?): RoomRect? {
        if (a == null || a.length() != 4) return null
        return RoomRect(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat(), a.getDouble(3).toFloat())
    }

    private fun point(a: JSONArray?): RoomPoint? {
        if (a == null || a.length() != 2) return null
        return RoomPoint(a.getDouble(0).toFloat(), a.getDouble(1).toFloat())
    }
}
