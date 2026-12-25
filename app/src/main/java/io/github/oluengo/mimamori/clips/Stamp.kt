package io.github.oluengo.mimamori.clips

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.opengl.GLES20
import android.opengl.GLUtils
import io.github.oluengo.mimamori.Dates
import org.webrtc.GlRectDrawer
import org.webrtc.GlUtil
import java.util.Date
import kotlin.math.ceil

/** Writes the date and time in a corner of each recorded picture. Only on the thread that has the GL context. */
class Stamp(context: Context) {
    private val format = Dates.stamp(context)
    private val shader = GlRectDrawer()
    private val texture = GlUtil.generateTexture(GLES20.GL_TEXTURE_2D)
    private var second = -1L
    private var width = 0
    private var height = 0

    /** On a picture already drawn, of [frameWidth] x [frameHeight]. */
    fun draw(frameWidth: Int, frameHeight: Int) {
        val now = System.currentTimeMillis()
        if (now / 1000 != second) {
            second = now / 1000
            write(format.format(Date(now)), minOf(frameWidth, frameHeight) / 28f)
        }
        val margin = minOf(frameWidth, frameHeight) / 45
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        shader.drawRgb(texture, UPRIGHT, width, height, margin, margin, width, height)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun write(text: String, size: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            typeface = Typeface.DEFAULT_BOLD
            // All the digits as wide, so that it does not dance.
            fontFeatureSettings = "tnum"
        }
        width = ceil(paint.measureText(text) + size).toInt()
        height = ceil(size * 1.6f).toInt()
        val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        paint.color = Color.argb(140, 0, 0, 0)
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), size / 4, size / 4, paint)
        paint.color = Color.WHITE
        canvas.drawText(text, size / 2, height / 2f - (paint.ascent() + paint.descent()) / 2, paint)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, picture, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        picture.recycle()
    }

    fun release() {
        shader.release()
        GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
    }

    private companion object {
        /** Pictures begin at the top, and GL at the bottom. */
        val UPRIGHT = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f)
    }
}
