package com.chunbong.phoneagent

import android.app.Application
import com.chunbong.phoneagent.core.AppSettings
import com.chunbong.phoneagent.core.SettingsStore
import com.chunbong.phoneagent.security.BlockedConfigFile
import com.chunbong.phoneagent.security.BlockedConfigLoader
import com.chunbong.phoneagent.service.AgentController

/**
 * 폰-에이전트-앱 Application.
 * 시작 시 차단 목록(`assets/config/blocked_packages_kr.json`)을 읽는다. 읽지 못하면 null → 모든 동작 거부(fail-closed).
 */
class PhoneAgentApp : Application() {
    lateinit var settingsStore: SettingsStore
        private set
    lateinit var controller: AgentController
        private set

    @Volatile
    var blockedConfig: BlockedConfigFile? = null
        private set

    override fun onCreate() {
        super.onCreate()
        blockedConfig = runCatching {
            assets.open(BlockedConfigLoader.ASSET_PATH).use { BlockedConfigLoader.load(it).getOrThrow() }
        }.getOrNull()
        settingsStore = SettingsStore(this)
        controller = AgentController(this.applicationContext)
    }

    companion object {
        fun from(context: android.content.Context): PhoneAgentApp =
            context.applicationContext as PhoneAgentApp
    }
}
