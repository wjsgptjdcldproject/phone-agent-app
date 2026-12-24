package com.chunbong.phoneagent.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.chunbong.phoneagent.PhoneAgentApp

/**
 * 빠른 설정 타일 — STOP 단일 경로. (ON 스위치는 폰 앱 홈에만 둔다: 원격·타일로 재무장할 수 없다.)
 */
class AgentTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "폰-에이전트 STOP"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        PhoneAgentApp.from(this).controller.stopFromTile()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }
}
