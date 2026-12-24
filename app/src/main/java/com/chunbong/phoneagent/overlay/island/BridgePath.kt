package com.chunbong.phoneagent.overlay.island

/**
 * 액체 다리·메타볼 경로를 그리는 최소 추상화.
 * Android `Path` 대신 순수 인터페이스로 두어 단위 테스트(JVM)에서 가짜 구현으로 정점·이벤트를 검증한다.
 * 실제 그리기 구현은 `AndroidBridgePath`(`IslandPillPainter.kt`).
 */
interface BridgePath {
    fun rewind()
    fun moveTo(x: Float, y: Float)
    fun lineTo(x: Float, y: Float)
    fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float)
    fun close()
}
