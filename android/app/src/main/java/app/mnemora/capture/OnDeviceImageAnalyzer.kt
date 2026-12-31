package app.mnemora.capture

import android.graphics.Bitmap
import android.graphics.Color
import app.mnemora.domain.ImageAnalysisResult

/**
 * Lightweight on-device pixel analyzer (zero network calls, zero bundled ML weights yet).
 * Measures real dominant colours, aspect orientation, and brightness directly from the Bitmap.
 * Always marks object/scene interpretation as uncertain = true until neural models (e.g. SigLIP 2 /
 * MobileCLIP / ML Kit OCR) are bundled and evaluated on-device.
 */
object OnDeviceImageAnalyzer {

    fun analyze(
        uniqueImageId: String,
        bitmap: Bitmap,
        appLabel: String,
        contentType: String,
        nowMs: Long = System.currentTimeMillis(),
    ): ImageAnalysisResult {
        val sample = Bitmap.createScaledBitmap(bitmap, 24, 24, true)
        val buckets = mutableMapOf<String, Int>()
        var luminanceSum = 0.0
        var totalPixels = 0

        for (y in 0 until sample.height) {
            for (x in 0 until sample.width) {
                val pixel = sample.getPixel(x, y)
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                val lum = 0.299 * r + 0.587 * g + 0.114 * b
                luminanceSum += lum
                totalPixels++
                val colourName = classifyColourName(r, g, b)
                buckets[colourName] = (buckets[colourName] ?: 0) + 1
            }
        }
        if (sample !== bitmap && !sample.isRecycled) sample.recycle()

        val dominant = buckets.entries
            .sortedByDescending { it.value }
            .take(3)
            .map { it.key }

        val avgLum = if (totalPixels > 0) luminanceSum / totalPixels else 128.0
        val brightness = when {
            avgLum < 70.0 -> "dark"
            avgLum > 190.0 -> "bright"
            else -> "mid-tone"
        }
        val orientation = when {
            bitmap.height > bitmap.width * 1.25f -> "vertical"
            bitmap.width > bitmap.height * 1.25f -> "horizontal"
            else -> "square"
        }

        val description = "$orientation $brightness image, mostly ${dominant.joinToString(", ")} " +
            "($appLabel · $contentType; uncertain — pixel colour analysis only, no ML object model bundled yet)"

        return ImageAnalysisResult(
            uniqueImageId = uniqueImageId,
            dominantColours = dominant,
            description = description,
            uncertain = true,
            analyzedAtMs = nowMs,
        )
    }

    private fun classifyColourName(r: Int, g: Int, b: Int): String {
        val hsv = FloatArray(3)
        Color.RGBToHSV(r, g, b, hsv)
        val hue = hsv[0]
        val sat = hsv[1]
        val value = hsv[2]
        return when {
            value < 0.20f -> "black"
            sat < 0.14f && value > 0.85f -> "white"
            sat < 0.16f -> "gray"
            hue < 18f || hue >= 340f -> "red"
            hue < 42f -> if (value < 0.55f) "brown" else "orange"
            hue < 68f -> "yellow"
            hue < 165f -> "green"
            hue < 255f -> "blue"
            hue < 295f -> "purple"
            else -> "pink"
        }
    }
}
