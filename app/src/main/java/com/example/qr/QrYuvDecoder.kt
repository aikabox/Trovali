package com.example.qr

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.nio.ByteBuffer
import kotlin.math.min

/**
 * Decoder QR basato esclusivamente su ZXing a partire dal piano Y (luminanza)
 * di `ImageProxy` (CameraX `YUV_420_888`), eliminando le librerie native ML Kit.
 */
class QrYuvDecoder {

    private val reader = QRCodeReader()
    private val hints: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.ALSO_INVERTED to true,
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.CHARACTER_SET to "UTF-8"
    )
    private var reusableBuffer = ByteArray(0)

    fun decodeYuvPlane(
        yBuffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int
    ): String? {
        if (width <= 0 || height <= 0) return null
        val requiredSize = width * height
        if (reusableBuffer.size != requiredSize) {
            reusableBuffer = ByteArray(requiredSize)
        }
        val dup = yBuffer.duplicate()
        dup.rewind()

        if (pixelStride == 1 && rowStride == width && dup.remaining() >= requiredSize) {
            dup.get(reusableBuffer, 0, requiredSize)
        } else {
            val rowBytes = ByteArray(min(rowStride, dup.remaining()))
            for (row in 0 until height) {
                val rowStart = row * rowStride
                if (rowStart >= dup.limit()) break
                dup.position(rowStart)
                val toRead = min(rowStride, dup.remaining())
                dup.get(rowBytes, 0, toRead)
                val outOffset = row * width
                if (pixelStride == 1) {
                    val copyLen = min(width, toRead)
                    System.arraycopy(rowBytes, 0, reusableBuffer, outOffset, copyLen)
                } else {
                    for (col in 0 until width) {
                        val srcIdx = col * pixelStride
                        if (srcIdx >= toRead) break
                        reusableBuffer[outOffset + col] = rowBytes[srcIdx]
                    }
                }
            }
        }

        return decodeLuminance(reusableBuffer, width, height)
    }

    fun decodeLuminance(
        luminance: ByteArray,
        width: Int,
        height: Int
    ): String? {
        if (width <= 0 || height <= 0 || luminance.size < width * height) return null

        // Prima prova sull'area centrale (mirino), poi sull'intero fotogramma se necessario.
        val minDim = min(width, height)
        val cropSize = (minDim * 0.85f).toInt().coerceAtLeast(min(128, minDim))
        if (cropSize < width || cropSize < height) {
            val left = (width - cropSize) / 2
            val top = (height - cropSize) / 2
            decodeRegion(luminance, width, height, left, top, cropSize, cropSize)?.let { return it }
        }

        return decodeRegion(luminance, width, height, 0, 0, width, height)
    }

    private fun decodeRegion(
        luminance: ByteArray,
        dataWidth: Int,
        dataHeight: Int,
        left: Int,
        top: Int,
        cropWidth: Int,
        cropHeight: Int
    ): String? {
        val source = PlanarYUVLuminanceSource(
            luminance,
            dataWidth,
            dataHeight,
            left,
            top,
            cropWidth,
            cropHeight,
            false
        )

        return tryDecode(BinaryBitmap(HybridBinarizer(source)))
            ?: tryDecode(BinaryBitmap(GlobalHistogramBinarizer(source)))
    }

    private fun tryDecode(bitmap: BinaryBitmap): String? {
        return try {
            reader.decode(bitmap, hints).text?.takeIf { it.isNotEmpty() }
        } catch (_: ReaderException) {
            null
        } finally {
            reader.reset()
        }
    }
}
