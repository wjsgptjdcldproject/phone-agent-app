// 폰-에이전트-앱 (com.chunbong.phoneagent) — 루트 빌드 스크립트
// 별도 저장소 wjsgptjdcldproject/phone-agent-app · 「피클과 아이들」과 서명 키·저장소·패키지 완전 분리
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
