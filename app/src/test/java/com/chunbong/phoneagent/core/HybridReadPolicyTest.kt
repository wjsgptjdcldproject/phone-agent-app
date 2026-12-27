package com.chunbong.phoneagent.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.2.0 — 4종 하이브리드 화면 읽기 정책 검증.
 *  · ① app-map 캐시 힌트 ② AccessibilityEvent 스트림 diff ③ 초경량 의미 트리 ④ 예외 시에만 screenshot 1장.
 */
class HybridReadPolicyTest {

    @Test
    fun needsScreenshotOnlyForExceptionalTextlessScreens() {
        // 정상 트리(텍스트 노드 있음) → 스크린샷 불필요
        assertFalse(HybridReadPolicy.needsScreenshot(textNodeCount = 10, meaningfulNodeCount = 40))
        assertFalse(HybridReadPolicy.needsScreenshot(textNodeCount = 1, meaningfulNodeCount = 5))
        // 텍스트가 하나도 없고 의미 노드가 있으면 예외 화면 → 예외 시 1장
        assertTrue(HybridReadPolicy.needsScreenshot(textNodeCount = 0, meaningfulNodeCount = 8))
        assertTrue(HybridReadPolicy.needsScreenshot(textNodeCount = 0, meaningfulNodeCount = 1))
        // 빈 화면은 대상 아님
        assertFalse(HybridReadPolicy.needsScreenshot(0, 0))
        // 아이콘 위주(의미 노드 ≥6 · 텍스트 10% 미만)
        assertTrue(HybridReadPolicy.needsScreenshot(textNodeCount = 5, meaningfulNodeCount = 100))
        assertFalse(HybridReadPolicy.needsScreenshot(textNodeCount = 10, meaningfulNodeCount = 100))
    }

    @Test
    fun chooseModePrefersCheapestReadInOrder() {
        // 예외 화면 → 스크린샷 우선
        assertEquals(ReadMode.SCREENSHOT_FALLBACK, HybridReadPolicy.chooseMode(streamActive = true, appMapMatched = true, screenshotRequired = true))
        // 스트림 구독 중 → 이벤트 diff
        assertEquals(ReadMode.EVENT_DIFF, HybridReadPolicy.chooseMode(streamActive = true, appMapMatched = true, screenshotRequired = false))
        // app-map 힌트 일치 → app-map 트리
        assertEquals(ReadMode.APP_MAP_TREE, HybridReadPolicy.chooseMode(streamActive = false, appMapMatched = true, screenshotRequired = false))
        // 기본 → 초경량 의미 트리
        assertEquals(ReadMode.LIGHT_TREE, HybridReadPolicy.chooseMode(streamActive = false, appMapMatched = false, screenshotRequired = false))
        assertEquals("app_map_tree", ReadMode.APP_MAP_TREE.key)
        assertEquals("event_diff", ReadMode.EVENT_DIFF.key)
        assertEquals("light_tree", ReadMode.LIGHT_TREE.key)
        assertEquals("screenshot_fallback", ReadMode.SCREENSHOT_FALLBACK.key)
    }

    @Test
    fun parseHintAcceptsArraySchemaAndV1AppMapObjectSchema() {
        // ① 힌트 배열 스키마
        val hintJson = Json.parseToJsonElement(
            """{"package":"com.towneers.www","screens":[{"name":"results","anchors":["검색 결과","정렬","노트북"]}]}"""
        ).jsonObject
        val h1 = HybridReadPolicy.parseHint(hintJson)
        assertNotNull(h1)
        assertEquals("com.towneers.www", h1!!.packageName)
        assertEquals("results", h1.screens[0].name)
        assertEquals(listOf("검색 결과", "정렬", "노트북"), h1.screens[0].anchors)

        // ② app-map v1 — screens 객체 · clickables_sample 에서 앵커 추출
        val v1 = Json.parseToJsonElement(
            """{"schema":"phone-agent-app-map/v1","package":"com.towneers.www","screens":{"home":{"title":"홈 (중고거래 피드)","clickables_sample":["검색","알림","동네 선택",{"text":"전체"}]}}}"""
        ).jsonObject
        val h2 = HybridReadPolicy.parseHint(v1)
        assertNotNull(h2)
        assertEquals("홈 (중고거래 피드)", h2!!.screens[0].name)
        assertTrue(h2.screens[0].anchors.containsAll(listOf("검색", "알림", "동네 선택", "전체")))

        // 깨진 형식 → null
        assertNull(HybridReadPolicy.parseHint(null))
        assertNull(HybridReadPolicy.parseHint(buildJsonObject { put("package", JsonPrimitive("x")) }))
        assertNull(HybridReadPolicy.parseHint(Json.parseToJsonElement("""{"screens":[]}""").jsonObject))
    }

    @Test
    fun bestMatchPicksScreenWithMostAnchorsAndFewestMissing() {
        val hint = AppMapHint(
            "com.towneers.www",
            listOf(
                AppMapScreen("home", listOf("검색", "알림", "동네 선택")),
                AppMapScreen("results", listOf("검색 결과", "정렬", "노트북")),
                AppMapScreen("chat", listOf("채팅", "필터")),
            ),
        )
        val match = HybridReadPolicy.bestMatch(hint, listOf("검색 결과", "정렬 옵션", "노트북 판매", "홈"))
        assertNotNull(match)
        assertEquals("results", match!!.screen)
        assertEquals(listOf("검색 결과", "정렬", "노트북"), match.matched)
        assertTrue(match.missing.isEmpty())
        assertTrue(match.complete)
        // 부분 일치 — 매칭 수 우선
        val partial = HybridReadPolicy.bestMatch(hint, listOf("검색", "알림"))
        assertEquals("home", partial!!.screen)
        assertEquals(listOf("검색", "알림"), partial.matched)
        assertEquals(listOf("동네 선택"), partial.missing)
        assertFalse(partial.complete)
        // 맞는 화면 없음 → null
        assertNull(HybridReadPolicy.bestMatch(hint, listOf("완전히 다른 글자")))
        assertNull(HybridReadPolicy.bestMatch(null, listOf("검색")))
        assertNull(HybridReadPolicy.bestMatch(hint, emptyList()))
        // 응답 JSON 필드
        val json = match.toJson()
        assertEquals("results", json["screen"]!!.let { (it as JsonPrimitive).content })
        assertTrue(json.containsKey("matched") && json.containsKey("missing") && json.containsKey("complete"))
    }

    @Test
    fun v021_bestMatchRequiresForegroundPackageMatch() {
        // v0.2.1 (F4) — 다른 앱(픽클 앱 대화) 화면에 당근 힌트가 붙어 '관심목록' 으로 오분류되던 V3 회귀
        val daangn = AppMapHint("com.towneers.www", listOf(AppMapScreen("관심목록 (나의 당근 하위)", listOf("관심목록"))))
        val texts = listOf("관심목록", "대화")
        assertNull(HybridReadPolicy.bestMatch(daangn, texts, foregroundPackage = "com.pickle.client"))
        assertNotNull(HybridReadPolicy.bestMatch(daangn, texts, foregroundPackage = "com.towneers.www"))
        // 전경을 모르면(빈 값) 패키지 한정 힌트는 쓰지 않는다(fail-closed)
        assertNull(HybridReadPolicy.bestMatch(daangn, texts, foregroundPackage = ""))
        assertFalse(HybridReadPolicy.hintMatchesForeground(daangn, null))
        assertFalse(HybridReadPolicy.hintMatchesForeground(daangn, "com.pickle.client"))
        assertTrue(HybridReadPolicy.hintMatchesForeground(daangn, "com.towneers.www"))
        // 범용 힌트(패키지 없음 / "*")는 어느 앱에서나 허용
        val generic = AppMapHint("", listOf(AppMapScreen("어디서나", listOf("관심목록"))))
        assertNotNull(HybridReadPolicy.bestMatch(generic, texts, foregroundPackage = "com.pickle.client"))
        assertTrue(HybridReadPolicy.hintMatchesForeground(generic, "com.pickle.client"))
        assertTrue(HybridReadPolicy.hintMatchesForeground(AppMapHint("*", emptyList()), null))
        // resolveHint — 요청 힌트가 전경과 다르면 전경 패키지 캐시로 폴백, 둘 다 아니면 null
        val pickleHint = AppMapHint("com.pickle.client", listOf(AppMapScreen("대화", listOf("대화"))))
        assertEquals(pickleHint, HybridReadPolicy.resolveHint(daangn, pickleHint, "com.pickle.client"))
        assertEquals(daangn, HybridReadPolicy.resolveHint(daangn, pickleHint, "com.towneers.www"))
        assertEquals(pickleHint, HybridReadPolicy.resolveHint(null, pickleHint, "com.pickle.client"))
        assertNull(HybridReadPolicy.resolveHint(daangn, pickleHint, "com.kakao.talk"))
        assertNull(HybridReadPolicy.resolveHint(daangn, null, "com.pickle.client"))
    }

    @Test
    fun appMapCacheStoresAndEvictsOldest() {
        val cache = AppMapCache(maxApps = 2)
        val h1 = AppMapHint("a.x", listOf(AppMapScreen("s", listOf("앵커1"))))
        val h2 = AppMapHint("b.y", listOf(AppMapScreen("s", listOf("앵커2"))))
        val h3 = AppMapHint("c.z", listOf(AppMapScreen("s", listOf("앵커3"))))
        cache.put(h1); cache.put(h2)
        assertEquals(2, cache.size())
        assertEquals(h1, cache.get("a.x"))
        cache.put(h3) // 가장 오래된 a.x 축출
        assertNull(cache.get("a.x"))
        assertEquals(h3, cache.get("c.z"))
        // 패키지 없는 범용 힌트("*") 는 모든 패키지의 폴백
        val generic = AppMapHint("", listOf(AppMapScreen("any", listOf("검색"))))
        cache.put(generic)
        assertEquals(generic, cache.get("unknown.pkg"))
        cache.put(null) // 무시
        cache.clear()
        assertEquals(0, cache.size())
    }

    // ------------------------------------------------------------ v0.2.2 (N-3)

    @Test
    fun parseHintCatalogFillsCacheByPackageSoFirstTreeAfterAppSwitchMatches() {
        // v0.2.2 (N-3) — 브리지가 tree params 로 보내는 전체 힌트 카탈로그(app_map_hints 배열)
        val arr = Json.parseToJsonElement(
            """[
              {"package":"com.towneers.www","screens":[{"name":"홈 (중고거래 피드)","anchors":["검색","알림","전체"]}]},
              {"package":"com.kakao.talk","screens":[{"name":"채팅 목록","anchors":["채팅","친구","오픈채팅"]}]},
              {"bad":true},
              {"package":"p.empty","screens":[]}
            ]""".trimIndent(),
        ).let { it as kotlinx.serialization.json.JsonArray }
        val hints = HybridReadPolicy.parseHintCatalog(arr)
        assertEquals(2, hints.size)
        assertEquals("com.towneers.www", hints[0].packageName)
        assertEquals("com.kakao.talk", hints[1].packageName)
        assertTrue(HybridReadPolicy.parseHintCatalog(null).isEmpty())

        // 카탈로그를 캐시에 넣으면 전경 패키지가 픽클(스테일 힌트와 다른 앱)이어도 첫 tree 에서 바로 맞는다
        val cache = AppMapCache()
        hints.forEach { cache.put(it) }
        val foreground = "com.kakao.talk"
        val staleHint = hints[0] // 브리지 ui_pkg 가 스테일해 당근 힌트가 parsedHint 로 온 상황
        val resolved = HybridReadPolicy.resolveHint(staleHint, cache.get(foreground), foreground)
        assertEquals("com.kakao.talk", resolved?.packageName)
        val match = HybridReadPolicy.bestMatch(resolved, listOf("채팅", "친구", "오픈채팅", "설정"), foreground)
        assertNotNull(match)
        assertEquals("채팅 목록", match?.screen)
        // 카탈로그에 없는 앱은 종전처럼 null
        assertNull(HybridReadPolicy.resolveHint(staleHint, cache.get("com.other.app"), "com.other.app"))
    }
}
