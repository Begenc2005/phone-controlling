package com.begenc.phonecontrol.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import com.begenc.phonecontrol.core.FaceObs
import com.begenc.phonecontrol.core.l2normalize
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.atan2
import kotlin.math.max

/**
 * MobileFaceNet ile yüz gömmesi (kimlik vektörü). Yüz, landmark'lardan bulunup
 * gözler yatay olacak şekilde döndürülerek kırpılır.
 */
class FaceEmbedder(ctx: Context) : Closeable {
    private val interpreter: Interpreter
    private val inW: Int
    private val inH: Int
    private val outDim: Int
    private val input: ByteBuffer
    private val crop: Bitmap
    private val canvas: Canvas
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val pixels: IntArray

    init {
        val fd = ctx.assets.openFd(MODEL)
        val buf = FileInputStream(fd.fileDescriptor).channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        interpreter = Interpreter(buf, Interpreter.Options().setNumThreads(2))
        val shape = interpreter.getInputTensor(0).shape() // [1, H, W, 3]
        inH = shape[1]; inW = shape[2]
        outDim = interpreter.getOutputTensor(0).shape().last()
        input = ByteBuffer.allocateDirect(4 * inW * inH * 3).order(ByteOrder.nativeOrder())
        crop = Bitmap.createBitmap(inW, inH, Bitmap.Config.ARGB_8888)
        canvas = Canvas(crop)
        pixels = IntArray(inW * inH)
    }

    fun embed(src: Bitmap, face: FaceObs): FloatArray {
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in face.px.indices) {
            minX = minOf(minX, face.px[i]); maxX = maxOf(maxX, face.px[i])
            minY = minOf(minY, face.py[i]); maxY = maxOf(maxY, face.py[i])
        }
        val cx = (minX + maxX) / 2f; val cy = (minY + maxY) / 2f
        val size = max(maxX - minX, maxY - minY) * 1.05f
        val a = face.eyeCenter(true); val b = face.eyeCenter(false)
        val angle = Math.toDegrees(atan2((b[1] - a[1]).toDouble(), (b[0] - a[0]).toDouble())).toFloat()

        val m = Matrix().apply {
            postTranslate(-cx, -cy)
            postRotate(-angle)
            postScale(inW / size, inH / size)
            postTranslate(inW / 2f, inH / 2f)
        }
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(src, m, paint)
        crop.getPixels(pixels, 0, inW, 0, 0, inW, inH)

        input.rewind()
        for (p in pixels) {
            input.putFloat(((p shr 16 and 0xFF) - 127.5f) / 128f)
            input.putFloat(((p shr 8 and 0xFF) - 127.5f) / 128f)
            input.putFloat(((p and 0xFF) - 127.5f) / 128f)
        }
        input.rewind()
        val out = arrayOf(FloatArray(outDim))
        interpreter.run(input, out)
        return l2normalize(out[0])
    }

    override fun close() { interpreter.close() }

    companion object { const val MODEL = "mobile_face_net.tflite" }
}
