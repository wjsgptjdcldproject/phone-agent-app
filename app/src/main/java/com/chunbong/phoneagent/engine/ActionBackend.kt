package com.chunbong.phoneagent.engine

import android.graphics.Bitmap

/** 모든 액션의 공통 응답 규격 — `{ok, verified, evidence, error}`. */
data class ActionResult(
    val ok: Boolean,
    val verified: Boolean = false,
    val evidence: String = "",
    val error: String = "",
)

enum class Key { BACK, HOME, RECENTS }

/**
 * 액션 백엔드 인터페이스(v1.1-final P1-4 확장 훅).
 * **v1 구현체는 [AccessibilityBackend] 단독** — Shizuku·셸(`Runtime.exec`)·`su` 호출은 v1 소스·매니페스트에 0건.
 * v1.5 확장은 「화면 UI 제어 백엔드 교체」까지만이며, 그때도 동일한 Safety(허용/차단·STOP·승인) 게이트와
 * 화면 꺼짐 실행 금지 같은 상태기계 규칙을 그대로 거친다.
 */
interface ActionBackend {
    suspend fun tap(x: Int, y: Int): ActionResult
    suspend fun longPress(x: Int, y: Int, ms: Long): ActionResult
    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long): ActionResult

    /** 민감 입력은 ApprovalGate 통과 뒤에만 호출된다. */
    suspend fun typeText(text: String): ActionResult
    suspend fun pressKey(key: Key): ActionResult

    /**
     * v0.2.4 PR-3 — 검색 전용 IME 제출(`key enter` · ACTION_IME_ENTER).
     * 기본 구현은 미지원 — [AccessibilityBackend] 만 실제 노드 액션으로 수행한다.
     */
    suspend fun performImeEnter(): ActionResult = ActionResult(false, evidence = "ime_action_unsupported", error = "ime_action_unsupported")

    suspend fun openApp(packageName: String): ActionResult

    /** 요청 시 1회성 · 즉시 폐기(호출자가 사용 후 recycle). */
    suspend fun screenshot(): Result<Bitmap>
}
