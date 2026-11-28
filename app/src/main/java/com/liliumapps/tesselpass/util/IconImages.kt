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

    /** The icon PNG for the image at [uri], or null when it can't be read as an image. */
    fun fromUri(context: Context, uri: Uri): ByteArray? = runCatching {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            // Decode near the final size so a large photo isn't held in memory at full resolution.
            val shorter = min(info.size.width, info.size.height)
            val scale = max(1, shorter / (SIZE * 2))
            decoder.setTargetSize(max(1, info.size.width / scale), max(1, info.size.height / scale))
        }
        val side = min(decoded.width, decoded.height)
        val square = Bitmap.createBitmap(decoded, (decoded.width - side) / 2, (decoded.height - side) / 2, side, side)
        val scaled = square.scale(SIZE, SIZE)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
        listOf(decoded, square, scaled).distinct().forEach(Bitmap::recycle)
        out.toByteArray()
    }.getOrNull()
}
