package com.chunbong.phoneagent.ui

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/**
 * QR 카메라 스캔(CameraX+ZXing) 디코더 — 생성한 QR 을 0/90/180/270 회전으로 왕복 검증.
 * 순수 JVM 테스트(ZXing core 만 사용).
 */
class QrDecoderTest {

    private val uri = "phoneagent://pair?v=1&host=desktop-pn4ejcq.tail829baf.ts.net&port=8443&fp=${"a".repeat(64)}&code=AB12CD&exp=1800000120"

    private fun qrLuma(text: String, size: Int = 165): Triple<ByteArray, Int, Int> {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(com.google.zxing.EncodeHintType.MARGIN to 2))
        val w = matrix.width
        val h = matrix.height
        val luma = ByteArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (matrix[x, y]) 0.toByte() else 255.toByte()
        }
        return Triple(luma, w, h)
    }

    @Test
    fun decodesUprightQr() {
        val (luma, w, h) = qrLuma(uri)
        assertEquals(uri, QrDecoder.decodeLuminance(luma, w, h, 0))
    }

    @Test
    fun decodesAllFourRotations() {
        val (upright, w, h) = qrLuma(uri)
        for (rotatedClockwise in listOf(0, 90, 180, 270)) {
            val rotated = if (rotatedClockwise == 0) upright else QrDecoder.rotateClockwise(upright, w, h, rotatedClockwise)
            val (rw, rh) = QrDecoder.dimsAfterRotation(w, h, rotatedClockwise)
            // 센서가 시계 방향으로 rotatedClockwise 만큼 돌아간 그림 → 바로 세우려면 (360 - rotatedClockwise)
            val fix = (360 - rotatedClockwise) % 360
            assertEquals("rotation=$rotatedClockwise", uri, QrDecoder.decodeLuminance(rotated, rw, rh, fix))
        }
    }

    @Test
    fun rotationHelpersKeepDimensionsAndValues() {
        assertEquals(10 to 20, QrDecoder.dimsAfterRotation(20, 10, 90))
        assertEquals(10 to 20, QrDecoder.dimsAfterRotation(20, 10, 270))
        assertEquals(20 to 10, QrDecoder.dimsAfterRotation(20, 10, 180))
        assertEquals(20 to 10, QrDecoder.dimsAfterRotation(20, 10, 0))
        val src = ByteArray(6) { it.toByte() } // 3x2: 0 1 2 / 3 4 5
        // 90° CW → newW = 2, newH = 3: 3 0 / 4 1 / 5 2
        val r90 = QrDecoder.rotateClockwise(src, 3, 2, 90)
        assertEquals(listOf(3, 0, 4, 1, 5, 2).map { it.toByte() }, r90.toList())
        // 270° CW → 2 5 / 1 4 / 0 3
        val r270 = QrDecoder.rotateClockwise(src, 3, 2, 270)
        assertEquals(listOf(2, 5, 1, 4, 0, 3).map { it.toByte() }, r270.toList())
        // 180°
        val r180 = QrDecoder.rotateClockwise(src, 3, 2, 180)
        assertEquals(listOf(5, 4, 3, 2, 1, 0).map { it.toByte() }, r180.toList())
    }

    @Test
    fun invalidInputReturnsNull() {
        assertNull(QrDecoder.decodeLuminance(ByteArray(4), 0, 0))
        assertNull(QrDecoder.decodeLuminance(ByteArray(4), 10, 10))
        assertNull(QrDecoder.decodeLuminance(ByteArray(100) { 255.toByte() }, 10, 10, 0))
    }

    @Test
    fun copyYPackedRemovesRowStridePadding() {
        // width=3, height=2, rowStride=5, pixelStride=1 — 패딩(99) 제거
        val src = byteArrayOf(1, 2, 3, 99, 99, 4, 5, 6, 99, 99)
        val packed = QrDecoder.copyYPacked(ByteBuffer.wrap(src), 3, 2, rowStride = 5, pixelStride = 1)
        assertEquals(listOf<Byte>(1, 2, 3, 4, 5, 6), packed.toList())
        // pixelStride=2 (Y 평면은 보통 1이지만 방어)
        val src2 = byteArrayOf(7, 0, 8, 0, 9, 0, 10, 0, 11, 0, 12, 0)
        val packed2 = QrDecoder.copyYPacked(ByteBuffer.wrap(src2), 3, 2, rowStride = 6, pixelStride = 2)
        assertEquals(listOf<Byte>(7, 8, 9, 10, 11, 12), packed2.toList())
        // 촘촘한 경우 그대로
        val tight = QrDecoder.copyYPacked(ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4)), 2, 2, rowStride = 2)
        assertTrue(tight.contentEquals(byteArrayOf(1, 2, 3, 4)))
        assertNotNull(QrDecoder.copyYPacked(ByteBuffer.allocate(0), 2, 2, rowStride = 2))
    }
}
