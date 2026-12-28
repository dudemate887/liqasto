package com.liqasto.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/** Compass dial with a bottle as the needle. The bottle's neck points at the store. */
class CompassView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    /** Direction the user faces, degrees from true north. Null hides the dial's letters. */
    var heading: Float? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Direction to the store, degrees from true north. Null hides the bottle. */
    var bearing: Float? = null
        set(value) {
            field = value
            invalidate()
        }

    private val accent = context.getColor(R.color.accent)
    private val text = context.getColor(R.color.text)
    private val muted = context.getColor(R.color.text_muted)
    private val dark = context.getColor(R.color.background)

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    // Drawn in a coordinate system where the dial's radius is 100 and the center is 0,0.
    private val bottle = Path().apply {
        moveTo(-6f, -56f)
        lineTo(6f, -56f)
        lineTo(6f, -26f)
        cubicTo(6f, -14f, 17f, -14f, 17f, 2f)
        lineTo(17f, 48f)
        quadTo(17f, 54f, 11f, 54f)
        lineTo(-11f, 54f)
        quadTo(-17f, 54f, -17f, 48f)
        lineTo(-17f, 2f)
        cubicTo(-17f, -14f, -6f, -14f, -6f, -26f)
        close()
    }
    private val cap = RectF(-8f, -63f, 8f, -54f)
    private val label = RectF(-11f, 10f, 11f, 36f)
    private val marker = Path().apply {
        moveTo(0f, -99f)
        lineTo(8f, -84f)
        lineTo(-8f, -84f)
        close()
    }

    override fun onDraw(canvas: Canvas) {
        val scale = min(width, height) / 2f / 102f
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(scale, scale)

        line.color = muted
        line.strokeWidth = 1f
        canvas.drawCircle(0f, 0f, 100f, line)

        val heading = heading ?: return
        drawDial(canvas, heading)
        bearing?.let { drawBottle(canvas, it - heading) }
    }

    private fun drawDial(canvas: Canvas, heading: Float) {
        for (degrees in 0 until 360 step 15) {
            canvas.save()
            canvas.rotate(degrees - heading)
            if (degrees % 90 == 0) {
                letters.color = if (degrees == 0) text else muted
                letters.textSize = 13f
                canvas.drawText("NESW"[degrees / 90].toString(), 0f, -72f, letters)
            }
            line.color = if (degrees == 0) text else muted
            canvas.drawLine(0f, -100f, 0f, if (degrees % 45 == 0) -90f else -95f, line)
            canvas.restore()
        }
    }

    private fun drawBottle(canvas: Canvas, degrees: Float) {
        canvas.save()
        canvas.rotate(degrees)
        fill.color = accent
        canvas.drawPath(marker, fill)
        canvas.drawPath(bottle, fill)
        fill.color = text
        canvas.drawRoundRect(cap, 2f, 2f, fill)
        fill.color = dark
        canvas.drawRoundRect(label, 2f, 2f, fill)
        canvas.restore()
    }
}
