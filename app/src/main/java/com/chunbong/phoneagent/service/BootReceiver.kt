package com.chunbong.phoneagent.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.chunbong.phoneagent.PhoneAgentApp

/**
 * v0.1.12 — 재부팅 자동 복귀(`BOOT_COMPLETED`).
 *
 * 사용자가 에이전트를 ON 으로 켜 둔 상태였다면(`resumeAfterBoot=true`) 재부팅 뒤 저전력 대기로 돌아온다.
 *  · 사용자가 OFF 로 끄거나 STOP·자동 OFF 로 끝난 세션은 `resumeAfterBoot=false` → 여기서 아무 일도 하지 않는다.
 *  · 접근성 서비스가 아직 안 붙었으면 컨트롤러가 보류해 두고 서비스가 연결될 때 이어서 복귀한다.
 *  · 잠금화면·생체인증은 절대 우회하지 않는다(잠금이면 `PAUSED_LOCKED` 로 두고 사용자가 풀 때까지 세션을 열지 않는다).
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null) return
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        runCatching { PhoneAgentApp.from(context).controller.onBootCompleted() }
            .onFailure { Log.w(TAG, "boot auto-restore failed", it) }
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}
