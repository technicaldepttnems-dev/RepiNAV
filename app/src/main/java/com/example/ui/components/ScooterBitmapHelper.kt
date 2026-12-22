package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.example.R
import java.util.ArrayDeque
import kotlin.math.abs

/**
 * Decodes the rear-view Honda Air Blade (AB) scooter illustration and removes
 * its opaque outer white square background (plus wide outer ground shadow)
 * via edge flood-fill so both sky-blue perspective lane lines remain 100%
 * visible and uninterrupted while the scooter's pearl-white body stays solid.
 */
object ScooterBitmapHelper {

    @Volatile
    private var cachedPhoneBitmap: Bitmap? = null

    @Volatile
    private var cachedEsp32Bitmap: Bitmap? = null

    fun loadTransparentScooter(context: Context, maxSampleSize: Int = 2): Bitmap? {
        val useCache = maxSampleSize <= 2
        if (useCache) {
            cachedPhoneBitmap?.takeIf { !it.isRecycled }?.let { return it }
        } else {
            cachedEsp32Bitmap?.takeIf { !it.isRecycled }?.let { return it }
        }

        val decoded = runCatching {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = maxSampleSize.coerceAtLeast(1)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeResource(
                context.resources,
                R.drawable.img_honda_ab_rear_1797945323350,
                opts
            )
        }.getOrNull() ?: return null

        val mutable = if (decoded.isMutable && decoded.config == Bitmap.Config.ARGB_8888) {
            decoded
        } else {
            decoded.copy(Bitmap.Config.ARGB_8888, true).also {
                if (it !== decoded) decoded.recycle()
            }
        }

        val cleaned = makeOuterWhiteAndShadowTransparent(mutable)
        if (useCache) {
            cachedPhoneBitmap = cleaned
        } else {
            cachedEsp32Bitmap = cleaned
        }
        return cleaned
    }

    internal fun makeOuterWhiteAndShadowTransparent(bitmap: Bitmap): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 2 || h <= 2) return bitmap

        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val visited = BooleanArray(w * h)
        val queue = ArrayDeque<Int>(w * 4)

        fun isOuterWhite(argb: Int): Boolean {
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            val maxC = maxOf(r, maxOf(g, b))
            val minC = minOf(r, minOf(g, b))
            return r >= 224 && g >= 224 && b >= 224 && (maxC - minC) <= 22
        }

        fun enqueue(x: Int, y: Int) {
            if (x < 0 || x >= w || y < 0 || y >= h) return
            val idx = y * w + x
            if (!visited[idx] && isOuterWhite(pixels[idx])) {
                visited[idx] = true
                queue.addLast(idx)
            }
        }

        // Seed flood-fill from all 4 outer borders
        for (x in 0 until w) {
            enqueue(x, 0)
            enqueue(x, h - 1)
        }
        for (y in 0 until h) {
            enqueue(0, y)
            enqueue(w - 1, y)
        }

        while (queue.isNotEmpty()) {
            val idx = queue.removeFirst()
            pixels[idx] = Color.TRANSPARENT
            val x = idx % w
            val y = idx / w
            enqueue(x - 1, y)
            enqueue(x + 1, y)
            enqueue(x, y - 1)
            enqueue(x, y + 1)
        }

        // Remove the wide flat grey ground-spotlight oval outside the rear tire at the very bottom
        val shadowMinY = (h * 0.835f).toInt()
        val tireHalfW = (w * 0.085f).toInt()
        val centerX = w / 2
        for (y in shadowMinY until h) {
            for (x in 0 until w) {
                if (abs(x - centerX) <= tireHalfW) continue
                val idx = y * w + x
                val p = pixels[idx]
                if (p == Color.TRANSPARENT) continue
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                val maxC = maxOf(r, maxOf(g, b))
                val minC = minOf(r, minOf(g, b))
                // Uniform mid-light neutral grey flat oval shadow outside the tire
                if ((maxC - minC) <= 16 && r in 85..215) {
                    pixels[idx] = Color.TRANSPARENT
                }
            }
        }

        // Softly feather 1-pixel white fringe adjacent to transparent background for crisp edges
        val copy = pixels.copyOf()
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val idx = y * w + x
                val p = copy[idx]
                if (p == Color.TRANSPARENT) continue
                val nearTrans = copy[idx - 1] == Color.TRANSPARENT ||
                    copy[idx + 1] == Color.TRANSPARENT ||
                    copy[idx - w] == Color.TRANSPARENT ||
                    copy[idx + w] == Color.TRANSPARENT
                if (nearTrans && isOuterWhite(p)) {
                    pixels[idx] = Color.TRANSPARENT
                }
            }
        }

        // Also clear transparent inner mirror holes? Keep mirrors crisp; only edges matter.
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
        return bitmap
    }
}
