package dev.claudedrive

import android.graphics.Bitmap
import android.graphics.Matrix
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer

/** Reads QR codes from pictures, on the device (no Google services needed: the car may not have them). */
object QrDecoder {

    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.CHARACTER_SET to "UTF-8",
    )

    /**
     * The text in the first QR code found, or null. Also tries the picture mirrored, since some car
     * cameras hand over a mirror image, and ZXing doesn't read mirrored codes.
     */
    fun decode(bitmap: Bitmap): String? {
        val small = shrink(bitmap)
        return read(small) ?: read(mirror(small))
    }

    private fun read(bitmap: Bitmap): String? {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val reader = MultiFormatReader().apply { setHints(hints) }
        val source = RGBLuminanceSource(w, h, pixels)
        return try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source)))?.text
        } catch (_: NotFoundException) {
            // Dark screens photographed by a camera can come out inverted.
            try {
                reader.decodeWithState(BinaryBitmap(HybridBinarizer(source.invert())))?.text
            } catch (_: Exception) {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            reader.reset()
        }
    }

    /** Big camera frames and photos are slow to search; a QR code on a phone screen is fine at this size. */
    private fun shrink(bitmap: Bitmap): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= MAX_SIDE) return bitmap
        val scale = MAX_SIDE.toFloat() / longest
        return Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true)
    }

    private fun mirror(bitmap: Bitmap): Bitmap =
        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { preScale(-1f, 1f) }, false)

    private const val MAX_SIDE = 1600
}
