package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Atlas columns use the stable member IDs, not the room's current order. */
internal class StickerCanvas(private val atlas: Bitmap) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val hat = Path().apply {
        moveTo(104f,136f); lineTo(104f,0f); lineTo(339f,0f); lineTo(339f,131f)
        lineTo(321f,123f); quadTo(292f,79f,224f,70f); quadTo(158f,65f,126f,126f); close()
    }
    private val heart = Path().apply {
        moveTo(0f,10f); cubicTo(-25f,-5f,-6f,-17f,0f,-6f)
        cubicTo(6f,-17f,25f,-5f,0f,10f); close()
    }
    private val star = Path().apply {
        moveTo(0f,-11f); lineTo(3f,-4f); lineTo(11f,-3f); lineTo(5f,2f); lineTo(7f,10f)
        lineTo(0f,6f); lineTo(-7f,10f); lineTo(-5f,2f); lineTo(-11f,-3f); lineTo(-3f,-4f); close()
    }
    private val src = Rect()
    private val dst = RectF()
    private val feet = intArrayOf(410,408,409)

    fun draw(canvas: Canvas, beat: StickerBeat, fraction: Float) {
        StickerMotion.frame(beat, fraction, { layer ->
            val (col, pivot) = when (layer.actor) {
                "Nova" -> 0 to 229
                "Star" -> 1 to 208
                else -> 2 to 201
            }
            val bottom = feet[layer.row].toFloat()
            src.set(418*col,418*layer.row,418*(col+1),418*(layer.row+1))
            dst.set(-pivot.toFloat(),-bottom,418f-pivot,418f-bottom)
            canvas.save()
            paint.color = 0x26452353
            canvas.drawOval(layer.x-95*layer.scale,326f,layer.x+95*layer.scale,339f,paint)
            canvas.translate(layer.x,layer.feet)
            canvas.rotate(layer.tilt)
            canvas.scale(if (layer.mirror) -layer.scale else layer.scale,layer.scale*layer.squash)
            paint.color = android.graphics.Color.WHITE
            canvas.drawBitmap(atlas,src,dst,paint)
            canvas.restore()
        }, { prop ->
            canvas.save()
            canvas.translate(prop.x,prop.y)
            canvas.rotate(prop.tilt)
            when (prop.shape) {
                "hat" -> {
                    canvas.scale(prop.size,prop.size)
                    canvas.translate(-224f,-119f)
                    canvas.clipPath(hat)
                    src.set(0,0,418,418)
                    dst.set(0f,0f,418f,418f)
                    paint.color = android.graphics.Color.WHITE
                    canvas.drawBitmap(atlas,src,dst,paint)
                }
                "photo" -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 8f
                    paint.color = 0xFFAC83C6.toInt()
                    canvas.drawRoundRect(-285f,-164f,285f,164f,22f,22f,paint)
                    paint.style = Paint.Style.FILL
                }
                else -> {
                    canvas.scale(prop.size/10f,prop.size/10f)
                    val isHeart = prop.shape == "heart"
                    val shape = if (isHeart) heart else star
                    paint.color = if (isHeart) 0xFFFF81A6.toInt() else 0xFFFFD680.toInt()
                    canvas.drawPath(shape,paint)
                    paint.color = 0xFF281930.toInt()
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 1.6f
                    canvas.drawPath(shape,paint)
                    paint.style = Paint.Style.FILL
                }
            }
            canvas.restore()
        })
    }
}

@Composable
internal fun StickerTile(atlas: Bitmap, beat: StickerBeat, tag: String, playOnEntry: Boolean = true) {
    val art = remember(atlas) { StickerCanvas(atlas) }
    val progress = remember(beat,tag) { Animatable(if (playOnEntry) 0f else 1f) }
    var replays by remember(beat,tag) { mutableIntStateOf(0) }
    LaunchedEffect(progress,replays) {
        if (playOnEntry || replays > 0) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(StickerMotion.duration, easing = LinearEasing))
        }
    }
    Canvas(Modifier.widthIn(max = 260.dp).fillMaxWidth().aspectRatio(640f / 366f)
        .clip(RoundedCornerShape(16.dp)).background(Color(0xFFF5EFFF))
        .testTag(tag).semantics { contentDescription = beat.description }
        .clickable(onClickLabel = "Replay sticker") { replays++ }) {
        drawIntoCanvas {
            val native = it.nativeCanvas
            native.save()
            native.scale(size.width / 640f, size.height / 366f)
            art.draw(native,beat,progress.value)
            native.restore()
        }
    }
}
