# 폰-에이전트-앱 릴리스 규칙
-keepattributes *Annotation*, InnerClasses
-dontwarn okhttp3.**
-dontwarn okio.**
# kotlinx.serialization: @Serializable 모델 유지
-keepclassmembers class com.chunbong.phoneagent.** {
    *** Companion;
}
-keepclasseswithmembers class com.chunbong.phoneagent.** {
    kotlinx.serialization.KSerializer serializer(...);
}
# 접근성 서비스는 매니페스트에서 참조되므로 이름 유지
-keep class com.chunbong.phoneagent.service.AgentAccessibilityService { *; }
-keep class com.chunbong.phoneagent.service.AgentForegroundService { *; }
-keep class com.chunbong.phoneagent.service.AgentTileService { *; }
