package com.liliumapps.tesselpass.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

/**
 * Turns a picked picture into an item icon: the centre square, scaled to [SIZE]×[SIZE] and saved
 * as PNG, the format KeePassXC keeps custom icons in. Small enough to sit in the vault file.
 */
object IconImages {

    const val SIZE = 64
    private const val MAX_DECODE_DIM = 1024

    /** The icon PNG for the image at [uri], or null when it can't be read as an image. */
    fun fromUri(context: Context, uri: Uri): ByteArray? = runCatching {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        var decoded: Bitmap? = null
        var square: Bitmap? = null
        var scaled: Bitmap? = null
        try {
            decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                // Decode near the final size while capping the longer axis so extreme aspect-ratio
                // images (e.g. 1x100000) cannot trigger an OOM allocation.
                val w = info.size.width
                val h = info.size.height
                val shorter = min(w, h)
                val longer = max(w, h)
                val byShort = max(1, shorter / (SIZE * 2))
                val byLong = ((longer.toLong() + MAX_DECODE_DIM - 1L) / MAX_DECODE_DIM).coerceAtLeast(1L).toInt()
                val scale = max(byShort, byLong)
                decoder.setTargetSize(max(1, w / scale), max(1, h / scale))
            }
            val side = min(decoded.width, decoded.height)
            square = Bitmap.createBitmap(decoded, (decoded.width - side) / 2, (decoded.height - side) / 2, side, side)
            scaled = square.scale(SIZE, SIZE)
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        } finally {
            listOfNotNull(decoded, square, scaled).distinct().forEach {
                if (!it.isRecycled) it.recycle()
            }
        }
    }.getOrNull()
}
