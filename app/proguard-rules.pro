# 폰-에이전트-앱 릴리스 규칙 (R8 · resource shrinking)
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions

# OkHttp — 선택적 플랫폼 클래스 경고 무시
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# kotlinx.serialization — @Serializable 모델 + 생성된 serializer 유지
-keepclassmembers class com.chunbong.phoneagent.** {
    *** Companion;
}
-keepclasseswithmembers class com.chunbong.phoneagent.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.chunbong.phoneagent.**$$serializer { *; }
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}

# 접근성·전경·타일 서비스는 매니페스트에서 참조되므로 이름 유지
-keep class com.chunbong.phoneagent.service.AgentAccessibilityService { *; }
-keep class com.chunbong.phoneagent.service.AgentForegroundService { *; }
-keep class com.chunbong.phoneagent.service.AgentTileService { *; }

# 공식 AI 아바타 7종은 R.drawable 직접 참조(AgentMember.avatarResId)라 리소스 축소에서도 유지된다.
# CameraX / ZXing core — 리플렉션 사용 없음(추가 keep 불필요).
