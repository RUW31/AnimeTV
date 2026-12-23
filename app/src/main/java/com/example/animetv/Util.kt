package com.example.animetv

import android.graphics.Bitmap
import androidx.leanback.widget.DiffCallback
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.LazyHeaders
import com.bumptech.glide.load.resource.bitmap.BitmapTransformation
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

// ---------------------------------------------------------------- JSON

internal fun JSONArray.objects(): List<JSONObject> =
    (0 until length()).mapNotNull { optJSONObject(it) }

internal fun JSONArray.strings(): List<String> =
    (0 until length()).mapNotNull { i -> if (isNull(i)) null else optString(i).takeIf { it.isNotBlank() } }

/** optString devuelve "null" para valores JSON null; esto devuelve "". */
internal fun JSONObject.str(name: String): String = if (isNull(name)) "" else optString(name)

// ---------------------------------------------------------------- Filas

/** Para actualizar filas sin que se pierda el foco: la misma tarjeta es la que lleva a la misma página. */
object CardDiff : DiffCallback<Any>() {
    override fun areItemsTheSame(oldItem: Any, newItem: Any): Boolean = when {
        oldItem is Anime && newItem is Anime -> oldItem.url == newItem.url
        oldItem is ContinueItem && newItem is ContinueItem -> oldItem.progress.groupKey == newItem.progress.groupKey
        else -> oldItem == newItem
    }

    override fun areContentsTheSame(oldItem: Any, newItem: Any): Boolean = oldItem == newItem
}

// ---------------------------------------------------------------- Formato

fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

// ---------------------------------------------------------------- Imágenes

/** Muchos sitios bloquean imágenes sin Referer (anti-hotlinking). */
fun imageModel(url: String): GlideUrl =
    GlideUrl(url, LazyHeaders.Builder().addHeader("Referer", SiteConfig.BASE_URL).build())

/** Desenfoque barato: reduce la imagen y deja que la vista la amplíe con filtrado. */
class SoftBlur(private val factor: Int = 10) : BitmapTransformation() {

    override fun transform(pool: BitmapPool, toTransform: Bitmap, outWidth: Int, outHeight: Int): Bitmap {
        val w = (toTransform.width / factor).coerceAtLeast(1)
        val h = (toTransform.height / factor).coerceAtLeast(1)
        return Bitmap.createScaledBitmap(toTransform, w, h, true)
    }

    override fun updateDiskCacheKey(messageDigest: MessageDigest) {
        messageDigest.update("com.example.animetv.SoftBlur.$factor".toByteArray())
    }

    override fun equals(other: Any?): Boolean = other is SoftBlur && other.factor == factor

    override fun hashCode(): Int = "com.example.animetv.SoftBlur".hashCode() * 31 + factor
}

/** Desenfoque intenso y uniforme, para usar una portada pequeña como fondo de toda la pantalla. */
class DeepBlur : BitmapTransformation() {

    override fun transform(pool: BitmapPool, toTransform: Bitmap, outWidth: Int, outHeight: Int): Bitmap {
        val w = 64
        val h = (toTransform.height * w / toTransform.width).coerceAtLeast(8)
        val small = Bitmap.createScaledBitmap(toTransform, w, h, true)
        var pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        repeat(3) {
            pixels = boxBlur(pixels, w, h, horizontal = true)
            pixels = boxBlur(pixels, w, h, horizontal = false)
        }
        val blurred = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        return Bitmap.createScaledBitmap(blurred, w * 6, h * 6, true)
    }

    private fun boxBlur(src: IntArray, w: Int, h: Int, horizontal: Boolean): IntArray {
        val out = IntArray(src.size)
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0
            var g = 0
            var b = 0
            for (d in -RADIUS..RADIUS) {
                val p = if (horizontal) src[y * w + (x + d).coerceIn(0, w - 1)] else src[(y + d).coerceIn(0, h - 1) * w + x]
                r += p shr 16 and 0xFF
                g += p shr 8 and 0xFF
                b += p and 0xFF
            }
            val n = RADIUS * 2 + 1
            out[y * w + x] = (0xFF shl 24) or (r / n shl 16) or (g / n shl 8) or (b / n)
        }
        return out
    }

    override fun updateDiskCacheKey(messageDigest: MessageDigest) {
        messageDigest.update("com.example.animetv.DeepBlur.1".toByteArray())
    }

    override fun equals(other: Any?): Boolean = other is DeepBlur

    override fun hashCode(): Int = "com.example.animetv.DeepBlur".hashCode()

    private companion object {
        const val RADIUS = 4
    }
}
