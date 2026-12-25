package com.chunbong.phoneagent.core

/**
 * v0.1.8 A09 — 연결 세대(epoch) 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.7 까지의 결함: 폰이 받은 요청이 실행을 마친 뒤 응답을 보낼 때 **지금 열려 있는 소켓**으로 보냈다.
 *  요청을 받은 연결(A)이 끊기고 새 연결(B)이 인증된 뒤 A 의 늦은 결과가 B 로 나가면,
 *  PC 는 B 세션의 응답으로 오인한다. 또 옛 연결의 실패·상태 콜백이 새 연결 상태를 덮을 수 있었다.
 *
 * v0.1.8 해석: 소켓을 열 때마다 단조 증가하는 **연결 세대**를 발급하고,
 *  · 수신 프레임에는 그 프레임이 온 세대를 붙여 Main 으로 넘긴다.
 *  · 응답은 **요청이 온 세대의 소켓**으로만 보낸다(세대가 바뀌었으면 보내지 않고 결과 불명으로 끝낸다).
 *  · 상태 콜백은 이미 적용한 세대보다 오래된 것이면 무시한다.
 */
object ConnectionEpochPolicy {
    const val NO_EPOCH = -1L

    /** 수신 프레임을 처리·응답해도 되는가 — 그 세대가 아직 현재 연결 세대인가. */
    fun isCurrent(frameEpoch: Long, currentEpoch: Long?): Boolean = currentEpoch != null && frameEpoch == currentEpoch

    /** 상태 이벤트를 적용해도 되는가 — 이미 적용한 세대보다 오래된 이벤트는 버린다. */
    fun shouldApplyState(eventEpoch: Long, lastAppliedEpoch: Long): Boolean = eventEpoch >= lastAppliedEpoch

    /** 응답을 보내도 되는가 — 요청 세대 == 인증된 세대 == 현재 세대. */
    fun maySend(requestEpoch: Long, authedEpoch: Long, currentEpoch: Long): Boolean =
        requestEpoch >= 0L && requestEpoch == authedEpoch && requestEpoch == currentEpoch
}

/**
 * 소켓 세대 추적기 — [ReverseWssClient] 의 단일 진실 원천.
 * 모든 변경은 @Synchronized, 조회는 @Volatile 스냅샷이라 다른 스레드에서도 안전하다.
 */
class LinkEpochTracker {
    private var next: Long = 0L

    @Volatile
    var current: Long = 0L
        private set

    @Volatile
    var authed: Long = ConnectionEpochPolicy.NO_EPOCH
        private set

    /** 새 소켓을 열 때 새 세대를 발급한다. 이전 세대의 인증은 즉시 무효가 된다. */
    @Synchronized
    fun openNew(): Long {
        next += 1L
        current = next
        authed = ConnectionEpochPolicy.NO_EPOCH
        return current
    }

    /** hello 인증 성공 — 지금 현재 세대일 때만 인증 세대로 기록한다. */
    @Synchronized
    fun markAuthed(epoch: Long): Boolean {
        if (epoch != current) return false
        authed = epoch
        return true
    }

    /** 소켓이 닫혔다 — 현재 세대면 인증을 지운다. 옛 세대의 종료는 아무것도 바꾸지 않는다. */
    @Synchronized
    fun markClosed(epoch: Long): Boolean {
        if (epoch != current) return false
        if (authed == epoch) authed = ConnectionEpochPolicy.NO_EPOCH
        return true
    }

    @Synchronized
    fun isAuthed(epoch: Long): Boolean = authed == epoch && current == epoch

    @Synchronized
    fun maySend(epoch: Long): Boolean = ConnectionEpochPolicy.maySend(epoch, authed, current)
}
