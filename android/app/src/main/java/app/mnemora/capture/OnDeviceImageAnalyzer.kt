package app.mnemora.capture

import android.graphics.Bitmap
import android.graphics.Color
import app.mnemora.domain.ImageAnalysisResult
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

/**
 * On-device image analyzer combining:
 * 1. Real dominant colour, brightness, and orientation measurement from pixels.
 * 2. Bundled ML Kit Text Recognition (Latin OCR) — model weights bundled in the APK.
 * 3. Bundled ML Kit Image Labeling (confidence >= 0.65) — model weights bundled in the APK.
 *
 * Privacy disclosure: Google ML Kit's bundled libraries may send non-content diagnostic
 * telemetry (device model, OS version, inference latency, error codes) to Google.
 * Image pixels and recognized text are processed on-device and never uploaded.
 */
object OnDeviceImageAnalyzer {

    fun analyze(
        uniqueImageId: String,
        bitmap: Bitmap,
        appLabel: String,
        contentType: String,
        nowMs: Long = System.currentTimeMillis(),
    ): ImageAnalysisResult {
        val sample = runCatching { Bitmap.createScaledBitmap(bitmap, 24, 24, true) }.getOrNull()
        val buckets = mutableMapOf<String, Int>()
        var luminanceSum = 0.0
        var totalPixels = 0

        if (sample != null) {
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
        }

        val dominant = buckets.entries
            .sortedByDescending { it.value }
            .take(3)
            .map { it.key }
            .ifEmpty { listOf("neutral") }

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

        val ocrText = runBundledOcr(bitmap)
        val labels = runBundledLabels(bitmap)
        val uncertain = ocrText.isBlank() && labels.isEmpty()

        val description = buildString {
            append("$orientation $brightness image, mostly ${dominant.joinToString(", ")}")
            if (labels.isNotEmpty()) {
                append(" · labels: ${labels.joinToString(", ")}")
            }
            if (ocrText.isNotBlank()) {
                append(" · text: \"${ocrText.take(120)}\"")
            }
            append(" ($appLabel · $contentType")
            if (uncertain) append("; colour/layout only")
            append(')')
        }

        return ImageAnalysisResult(
            uniqueImageId = uniqueImageId,
            dominantColours = dominant,
            description = description,
            uncertain = uncertain,
            analyzedAtMs = nowMs,
            ocrText = ocrText,
            labels = labels,
        )
    }

    private fun runBundledOcr(bitmap: Bitmap): String {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val result = Tasks.await(recognizer.process(image), 8, TimeUnit.SECONDS)
            result.text
                .replace(Regex("""\s+"""), " ")
                .trim()
                .take(600)
        } catch (_: Throwable) {
            ""
        } finally {
            runCatching { recognizer.close() }
        }
    }

    private fun runBundledLabels(bitmap: Bitmap): List<String> {
        val options = ImageLabelerOptions.Builder()
            .setConfidenceThreshold(0.65f)
            .build()
        val labeler = ImageLabeling.getClient(options)
        return try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val results = Tasks.await(labeler.process(image), 8, TimeUnit.SECONDS)
            results
                .sortedByDescending { it.confidence }
                .mapNotNull { it.text.trim().lowercase().takeIf { t -> t.isNotBlank() } }
                .distinct()
                .take(6)
        } catch (_: Throwable) {
            emptyList()
        } finally {
            runCatching { labeler.close() }
        }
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
