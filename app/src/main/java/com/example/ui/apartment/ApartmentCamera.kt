package com.example.ui.apartment

import kotlin.math.max
import kotlin.math.min

/** Crop in normalized room coordinates, preserving the physical viewport aspect. */
object ApartmentCamera {
    fun frame(room: ApartmentBlueprint, zone: ApartmentZone, viewportAspect: Float): RoomRect {
        require(viewportAspect > 0f && viewportAspect.isFinite())
        val ratio = viewportAspect / room.aspect
        // Include the furniture and the same placeholder sprite used in the overview.
        val halfSpriteW = min(.19f, .48f / room.aspect) / 2f
        val spriteH = halfSpriteW * 2f * room.aspect
        val left = min(zone.rect.x, zone.anchorX - halfSpriteW).coerceAtLeast(0f)
        val right = max(zone.rect.right, zone.anchorX + halfSpriteW).coerceAtMost(1f)
        val top = min(zone.rect.y, zone.anchorY - spriteH).coerceAtLeast(0f)
        val bottom = max(zone.rect.bottom, zone.anchorY).coerceAtMost(1f)
        val neededHeight = max(.56f, max(bottom - top + .10f, (right - left + .06f) / ratio))
        val maxHeight = min(1f, 1f / ratio)
        val h = neededHeight.coerceAtMost(maxHeight)
        val w = h * ratio
        // If the viewport cannot contain the subject, use the whole room (letterboxed).
        if (right - left > w + .0001f || bottom - top > h + .0001f) return RoomRect(0f, 0f, 1f, 1f)
        return RoomRect(((left + right - w) / 2).coerceIn(0f, max(0f, 1f-w)),
            ((top + bottom - h) / 2).coerceIn(0f, max(0f, 1f-h)), w, h)
    }
}
