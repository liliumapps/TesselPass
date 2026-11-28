package com.liliumapps.tesselpass

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.scan.ScanParser
import java.util.concurrent.TimeUnit

/** The bundled on-device model reads a specimen card and the parser picks out its fields. */
@RunWith(AndroidJUnit4::class)
class ScanOcrInstrumentedTest {

    @Test
    fun readsASpecimenCard() {
        val bitmap = Bitmap.createBitmap(1712, 1080, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.rgb(20, 40, 90))
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD }
            fun line(text: String, size: Float, x: Float, y: Float) = drawText(text, x, y, paint.apply { textSize = size })
            line("SPECIMEN BANK", 90f, 90f, 170f)
            line("4111 1111 1111 1111", 130f, 90f, 620f)
            line("VALID THRU 09/28", 70f, 90f, 790f)
            line("ALEX M MORGAN", 80f, 90f, 940f)
        }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val text = Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)), 30, TimeUnit.SECONDS).text
        recognizer.close()

        val values = ScanParser.suggest(ItemType.CARD, text).associate { it.key to it.value }
        assertEquals("4111 1111 1111 1111", values["number"])
        assertEquals("Visa", values["brand"])
        assertEquals("09/28", values["expiry"])
        assertEquals("ALEX M MORGAN", values["cardholder"])
    }
}
