package com.chunbong.phoneagent.overlay.island

import com.chunbong.phoneagent.core.ActionEvent
import com.chunbong.phoneagent.core.ActionPhase
import com.chunbong.phoneagent.engine.PostVerifyPolicy

/**
 * 자동 카드 펼침 판정(순수) — 마스터 플랜 §13-3(3).
 * ① 액션 경과가 임계(`cardAutoExpandMs`, 기본 1.5초) 초과 ② 다단계 체인 ③ CONFIRM 대기
 * ④ ScreenGuard 차단 ⑤ STOP·실패.
 *
 * v0.1.4: 컨트롤러가 **카드 펼침 직전 STOP 스냅(§13-5 규칙 2)** 을 하려면 펼침 여부를 먼저 알아야 한다.
 * 이전에는 `forceCard`(차단·CONFIRM·실패)만 미리 판단해서, 경과 초과(①)로 펼쳐지는 정상 완료 카드에서는
 * 우상단 STOP 을 옮기지 않고 카드를 펼쳐 STOP 과 겹쳤다. 이 판정을 한곳에 모아 둘 다 같은 값을 쓴다.
 *
 * v0.2.2 (N-4): 사후 검증이 `postverify:no_change`(화면이 그대로 — 이미 선택된 탭 재탭 같은 no-op)인 결과는
 * 실패 경고 카드를 펼치지 않는다 — 아일랜드는 조용한 한 줄(「변화 없음 · 그대로예요」)만 보여 준다.
 */
object IslandAutoExpand {
    /** no-op(변화 없음) 결과인가 — 이 결과는 과한 경고 카드를 띄우지 않는다. */
    fun isQuietNoChange(event: ActionEvent): Boolean =
        event.phase == ActionPhase.FINISHED_UNVERIFIED && PostVerifyPolicy.isNoChange(event.evidence)

    /** 카드 펼침이 강제되는(경과와 무관) 결과 단계. */
    fun isForced(event: ActionEvent): Boolean = when (event.phase) {
        // v0.2.2 (N-4) — no_change 는 실패가 아니라 조용한 확인(강제 펼침 아님).
        ActionPhase.FINISHED_UNVERIFIED -> !PostVerifyPolicy.isNoChange(event.evidence)
        ActionPhase.NOT_ALLOWED,
        ActionPhase.BLOCKED_SECURITY,
        ActionPhase.CONFIRM_REQUIRED,
        -> true

        else -> false
    }

    /**
     * 이 이벤트에서 카드 1장을 자동으로 펌치는가.
     * · 결과 단계(FINISHED_* · NOT_ALLOWED · BLOCKED_SECURITY · CONFIRM_REQUIRED · STOPPED)만 카드가 열린다.
     *   진행 중(STARTED/ACTING/VERIFYING)은 알약 문구만 바뀐다 — 경과가 길어도 카드는 아직 없다.
     * @param allowCard STOP 충돌로 카드만 접기로 했으면 false(알약+버블만)
     */
    fun decide(config: IslandConfig, event: ActionEvent, allowCard: Boolean = true): Boolean {
        if (!allowCard) return false
        // v0.2.2 (N-4) — no-op 탭은 경과와 무관하게 카드를 펼치지 않는다(조용한 한 줄 확인).
        if (isQuietNoChange(event)) return false
        val isResultPhase = when (event.phase) {
            ActionPhase.FINISHED_OK, ActionPhase.FINISHED_UNVERIFIED, ActionPhase.NOT_ALLOWED,
            ActionPhase.BLOCKED_SECURITY, ActionPhase.CONFIRM_REQUIRED, ActionPhase.STOPPED -> true
            else -> false
        }
        if (!isResultPhase) return false
        val forced = isForced(event)
        return forced || IslandDirector.shouldAutoExpandFor(
            config = config.clamped(),
            elapsedMs = event.elapsedMs,
            chainLength = 1,
            isConfirm = event.phase == ActionPhase.CONFIRM_REQUIRED,
            isBlocked = event.phase == ActionPhase.BLOCKED_SECURITY || event.phase == ActionPhase.NOT_ALLOWED,
            isStopOrFail = event.phase == ActionPhase.STOPPED || event.phase == ActionPhase.FINISHED_UNVERIFIED,
        )
    }
}
