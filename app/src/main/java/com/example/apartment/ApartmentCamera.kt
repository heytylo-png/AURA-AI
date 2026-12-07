package com.example.apartment

/**
 * Where the camera looks: [zoom] (1 = whole room) and the centre of the view, as fractions of the room.
 * The viewport has the same 2:1 shape as the room, so at zoom 1 the room exactly fills it.
 */
data class CameraFrame(val zoom: Float, val centerX: Float, val centerY: Float) {
    /** Width (and height) of the part of the room in view, as a fraction of the room. */
    val span: Float get() = 1f / zoom
    val left: Float get() = centerX - span / 2f
    val top: Float get() = centerY - span / 2f
}

/** A rectangle on screen, in the viewport's own units (dp or px, whatever the caller uses). */
data class ScreenRect(val left: Float, val top: Float, val width: Float, val height: Float) {
    val right get() = left + width
    val bottom get() = top + height
    val centerX get() = left + width / 2f
    val centerY get() = top + height / 2f
    fun contains(x: Float, y: Float) = x >= left && x <= right && y >= top && y <= bottom
}

/** Camera maths for the apartment. Pure functions, unit-tested directly. */
object ApartmentCamera {
    const val MIN_ZOOM = 1f
    /** The blueprint's focus rects need 1.32x to 2.0x; a little headroom for later stations. */
    const val MAX_ZOOM = 2.5f
    /** Camera move time when motion is on (from the blueprint's camera.move_ms). */
    const val MOVE_MS = 450

    val OVERVIEW = CameraFrame(1f, 0.5f, 0.5f)

    /**
     * Adaptive framing: the largest zoom that still fits all of [focus] (no fixed multiplier), kept between
     * [MIN_ZOOM] and [MAX_ZOOM], with the view kept inside the room's edges.
     */
    fun frameFor(focus: RoomRect): CameraFrame {
        val fit = minOf(1f / focus.w, 1f / focus.h)
        val zoom = fit.coerceIn(MIN_ZOOM, MAX_ZOOM)
        return clamp(CameraFrame(zoom, focus.centerX, focus.centerY))
    }

    /** The frame for [station], or the overview. */
    fun frameFor(blueprint: Blueprint, station: Station?): CameraFrame =
        station?.let { blueprint.zone(it).focusRect }?.let(::frameFor) ?: OVERVIEW

    /** Moves the centre so the view never shows anything outside the room. */
    fun clamp(frame: CameraFrame): CameraFrame {
        val zoom = frame.zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val half = 0.5f / zoom
        return CameraFrame(zoom, frame.centerX.coerceIn(half, 1f - half), frame.centerY.coerceIn(half, 1f - half))
    }

    /** Where room point ([x], [y]) lands in a viewport of [viewW] x [viewH]. */
    fun toScreenX(x: Float, frame: CameraFrame, viewW: Float) = (x - frame.left) * frame.zoom * viewW
    fun toScreenY(y: Float, frame: CameraFrame, viewH: Float) = (y - frame.top) * frame.zoom * viewH

    /** [rect] as it appears on screen for [frame]. */
    fun toScreen(rect: RoomRect, frame: CameraFrame, viewW: Float, viewH: Float): ScreenRect = ScreenRect(
        toScreenX(rect.x, frame, viewW), toScreenY(rect.y, frame, viewH),
        rect.w * frame.zoom * viewW, rect.h * frame.zoom * viewH
    )

    /**
     * A station's touch area on screen: its hit rect under the camera, grown around its centre to at least
     * [minSize] each way, then nudged back inside the viewport when it fits, so edge stations stay tappable.
     */
    fun hotspot(hit: RoomRect, frame: CameraFrame, viewW: Float, viewH: Float, minSize: Float): ScreenRect {
        val r = toScreen(hit, frame, viewW, viewH)
        val w = maxOf(r.width, minSize)
        val h = maxOf(r.height, minSize)
        var left = r.centerX - w / 2f
        var top = r.centerY - h / 2f
        // Only nudge areas that are at least partly in view; stations off screen stay off screen.
        if (r.right > 0f && r.left < viewW && w <= viewW) left = left.coerceIn(0f, viewW - w)
        if (r.bottom > 0f && r.top < viewH && h <= viewH) top = top.coerceIn(0f, viewH - h)
        return ScreenRect(left, top, w, h)
    }

    /** All stations' touch areas for [frame]. */
    fun hotspots(blueprint: Blueprint, frame: CameraFrame, viewW: Float, viewH: Float, minSize: Float): Map<Station, ScreenRect> =
        Station.entries.mapNotNull { s ->
            blueprint.zone(s.id)?.hitRect?.let { s to hotspot(it, frame, viewW, viewH, minSize) }
        }.toMap()

    /** The station a tap at ([x], [y]) hits. When touch areas overlap, the one whose centre is nearest wins. */
    fun hitTest(x: Float, y: Float, hotspots: Map<Station, ScreenRect>): Station? =
        hotspots.filter { it.value.contains(x, y) }
            .minByOrNull { (_, r) -> (r.centerX - x) * (r.centerX - x) + (r.centerY - y) * (r.centerY - y) }
            ?.key
}
