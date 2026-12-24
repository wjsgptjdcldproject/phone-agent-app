package com.chunbong.phoneagent.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 감사 로그 한 줄. **명령 ID·시각·액션·대상 패키지/라벨·결과·소요만** 기록한다.
 * 화면·트리·입력값·노드 요약은 저장하지 않는다(v1.2 §6).
 */
data class AuditEntry(
    val ts: Long,
    val commandId: String,
    val action: String,
    val targetPackage: String,
    val targetLabel: String,
    val result: String,
    val elapsedMs: Long,
    val reason: String? = null,
)

/**
 * 로컬 JSONL 감사 로그(7일 로테이션). Android 의존 0 → 단위 테스트 가능.
 * 파일명: `audit-YYYY-MM-DD.jsonl` (기본 타임존).
 */
class AuditLog(
    private val dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val retentionDays: Int = Guardrails.AUDIT_RETENTION_DAYS,
) {
    private val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun fileFor(ts: Long): File {
        val day = synchronized(dayFormat) { dayFormat.format(Date(ts)) }
        return File(dir, "audit-$day.jsonl")
    }

    @Synchronized
    fun append(entry: AuditEntry): File {
        if (!dir.exists()) dir.mkdirs()
        val file = fileFor(entry.ts)
        file.appendText(encodeLine(entry) + "\n")
        return file
    }

    /** 7일이 지난 감사 파일을 지운다. */
    @Synchronized
    fun prune(now: Long = clock()): Int {
        val cutoff = now - retentionDays * 24L * 60L * 60L * 1000L
        var deleted = 0
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith("audit-") && f.name.endsWith(".jsonl") }
            ?: return 0
        for (f in files) {
            val day = f.name.removePrefix("audit-").removeSuffix(".jsonl")
            val ts = synchronized(dayFormat) {
                runCatching { dayFormat.parse(day)?.time }.getOrNull()
            } ?: continue
            if (ts < cutoff) {
                if (f.delete()) deleted++
            }
        }
        return deleted
    }

    @Synchronized
    fun exportAll(): String {
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith("audit-") && f.name.endsWith(".jsonl") }
            ?.sortedBy { it.name } ?: return ""
        return files.joinToString("") { it.readText() }
    }

    @Synchronized
    fun files(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.startsWith("audit-") && f.name.endsWith(".jsonl") }
            ?.sortedBy { it.name } ?: emptyList()

    companion object {
        /** 필드 화이트리스트 — 이 밖의 값(화면 내용 등)은 직렬화 자체가 불가능하다. */
        fun encodeLine(e: AuditEntry): String {
            val obj: JsonObject = buildJsonObject {
                put("ts", JsonPrimitive(e.ts))
                put("command_id", JsonPrimitive(e.commandId))
                put("action", JsonPrimitive(e.action))
                put("target_package", JsonPrimitive(e.targetPackage))
                put("target_label", JsonPrimitive(e.targetLabel))
                put("result", JsonPrimitive(e.result))
                put("elapsed_ms", JsonPrimitive(e.elapsedMs))
                if (e.reason != null) put("reason", JsonPrimitive(e.reason))
            }
            return Protocol.encodeJsonObject(obj)
        }
    }
}
