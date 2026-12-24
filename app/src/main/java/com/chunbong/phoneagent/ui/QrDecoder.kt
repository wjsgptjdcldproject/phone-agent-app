package com.chunbong.phoneagent.ui

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer

/**
 * QR 디코더(ZXing core) — CameraX `ImageAnalysis` 의 Y 평면(luminance)을 받아 QR 내용을 돌려준다.
 * 회전은 [rotationDegrees](시계 방향, 카메라 센서 → 화면)에 맞춰 Y 평면을 돌린 뒤 디코딩한다.
 * 순수 Kotlin — 단위 테스트(`QrDecoderTest`)로 0/90/180/270 회전 왕복을 검증한다.
 */
object QrDecoder {

    private val hints: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
    )

    /**
     * @param yPlane Y 채널만 담긴 촘촘한(rowStride == width) 바이트 배열
     * @param rotationDegrees 화면 기준으로 바로 서게 하려면 시계 방향으로 돌릴 각도(0/90/180/270)
     */
    fun decodeLuminance(yPlane: ByteArray, width: Int, height: Int, rotationDegrees: Int = 0): String? {
        if (width <= 0 || height <= 0 || yPlane.size < width * height) return null
        val deg = ((rotationDegrees % 360) + 360) % 360
        val (w, h) = dimsAfterRotation(width, height, deg)
        val luma = if (deg == 0) yPlane else rotateClockwise(yPlane, width, height, deg)
        val source = PlanarYUVLuminanceSource(luma, w, h, 0, 0, w, h, false)
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        val reader = MultiFormatReader()
        return try {
            reader.setHints(hints)
            reader.decodeWithState(bitmap).text
        } catch (_: Throwable) {
            null
        } finally {
            reader.reset()
        }
    }

    /** 시계 방향으로 [degrees](90/180/270) 회전한 새 luminance 배열. */
    fun rotateClockwise(src: ByteArray, w: Int, h: Int, degrees: Int): ByteArray {
        return when (((degrees % 360) + 360) % 360) {
            90 -> ByteArray(w * h).also { dst ->
                // dst(x'=h-1-y, y'=x) = src(x, y), newW = h, newH = w
                for (y in 0 until h) for (x in 0 until w) dst[x * h + (h - 1 - y)] = src[y * w + x]
            }

            180 -> ByteArray(w * h).also { dst ->
                for (y in 0 until h) for (x in 0 until w) dst[(h - 1 - y) * w + (w - 1 - x)] = src[y * w + x]
            }

            270 -> ByteArray(w * h).also { dst ->
                // 90도 반시계: dst(x'=y, y'=w-1-x) = src(x, y), newW = h, newH = w
                for (y in 0 until h) for (x in 0 until w) dst[(w - 1 - x) * h + y] = src[y * w + x]
            }

            else -> src.copyOf()
        }
    }

    fun dimsAfterRotation(w: Int, h: Int, degrees: Int): Pair<Int, Int> =
        if (((degrees % 360) + 360) % 180 == 90) h to w else w to h

    /**
     * YUV_420_888 `ImageProxy` 에서 촘촘한 Y 평면을 복사한다(rowStride 패딩 제거).
     * 픽셀 값만 쓰고 저장·전송하지 않는다(QR 문자열 외 화면 내용 미보존).
     */
    fun copyYPacked(
        planeBuffer: java.nio.ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int = 1,
    ): ByteArray {
        val out = ByteArray(width * height)
        val buf = planeBuffer.duplicate()
        val base = buf.position()
        if (pixelStride == 1 && rowStride == width) {
            buf.get(out, 0, minOf(out.size, buf.remaining()))
            return out
        }
        for (row in 0 until height) {
            val rowStart = base + row * rowStride
            for (col in 0 until width) {
                val idx = rowStart + col * pixelStride
                if (idx < buf.limit()) out[row * width + col] = buf.get(idx) else out[row * width + col] = 0
            }
        }
        return out
    }
}
