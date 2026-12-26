package io.github.a13e300.myinjector.bili

import org.junit.Assert.*
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext

class BiliPlayRestrictionsTest {
    private val allowed = BiliPlayRestrictions(BiliPlayAbility.entries.associateWith { BiliPlayRestriction(true, false) })

    @Test
    fun distinguishesUnavailableMissingAndUnrestricted() {
        val store = BiliPlayRestrictionStore()
        val target = BiliPlayTarget(1, 10)
        assertEquals("尚未获取当前视频的播放限制信息", store.text(target))
        store.record(target, allowed)
        assertEquals("投屏：无限制\n\n后台播放：无限制\n\n小窗播放：无限制\n\n听视频：无限制", store.text(target))
        store.record(target, BiliPlayRestrictions(allowed.values - BiliPlayAbility.LISTEN))
        assertTrue(store.text(target).endsWith("听视频：接口未返回"))
        store.record(target, BiliPlayRestrictions(emptyMap()))
        assertTrue(store.text(target).endsWith("听视频：接口未返回"))
    }

    @Test
    fun listsSceneNamesAndPreservesUnknownIdsAndReasons() {
        val value = BiliPlayRestrictions(mapOf(
            BiliPlayAbility.CAST to BiliPlayRestriction(true, false, scenes = listOf("1", "1", "87")),
            BiliPlayAbility.BACKGROUND to BiliPlayRestriction(false, true, "版权方要求"),
        ))
        assertEquals("投屏：部分场景受限\n受限场景：首映（PREMIERE，1）、未知场景（87）" +
            "\n\n后台播放：不支持，已禁用\n原因：版权方要求\n\n小窗播放：接口未返回\n\n听视频：接口未返回", value.text())
        assertEquals(biliPlaySceneName("1"), biliPlaySceneName("PREMIERE"))
        assertEquals("未知场景（0）", biliPlaySceneName("0"))
    }

    @Test
    fun isolatesPartsAndEpisodesAndMatchesCidWithoutAid() {
        val store = BiliPlayRestrictionStore()
        val blocked = BiliPlayRestrictions(mapOf(BiliPlayAbility.CAST to BiliPlayRestriction(false, true)))
        store.record(BiliPlayTarget(1, 10), allowed)
        store.record(BiliPlayTarget(1, 20), blocked)
        assertEquals(allowed.text(), store.text(BiliPlayTarget(0, 10)))
        assertEquals(blocked.text(), store.text(BiliPlayTarget(1, 20)))
        assertEquals("尚未获取当前视频的播放限制信息", store.text(BiliPlayTarget(1, 30)))
        store.record(BiliPlayTarget(0, 40), allowed)
        assertEquals(allowed.text(), store.text(BiliPlayTarget(2, 40)))
        store.record(BiliPlayTarget(1, 0), blocked)
        assertEquals(allowed.text(), store.text(BiliPlayTarget(1, 10)))
        assertEquals(blocked.text(), store.text(BiliPlayTarget(1, 0)))
    }

    @Test
    fun observersSeeChangesAfterPublishingAndCanUnsubscribe() {
        val store = BiliPlayRestrictionStore()
        val events = mutableListOf<String>()
        val stop = store.observe { target -> events += store.text(target) }
        store.record(BiliPlayTarget(0, 0), allowed)
        store.record(BiliPlayTarget(1, 10), allowed)
        store.record(BiliPlayTarget(1, 10), allowed)
        assertEquals(listOf(allowed.text()), events)
        stop()
        store.record(BiliPlayTarget(1, 20), allowed)
        assertEquals(1, events.size)
    }

    @Test
    fun continuationPreservesContextFailuresAndReplacesSuccess() {
        val values = mutableListOf<Result<Any?>>()
        val delegate = object : Continuation<Any?> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<Any?>) { values += result }
        }
        @Suppress("UNCHECKED_CAST")
        val wrapped = biliPlayLimitContinuation(javaClass.classLoader!!, delegate) {
            if (it == "original") "changed" else it
        } as Continuation<Any?>
        assertSame(delegate.context, wrapped.context)
        wrapped.resumeWith(Result.success("original"))
        wrapped.resumeWith(Result.success(null))
        val error = IllegalStateException("failure")
        wrapped.resumeWith(Result.failure(error))
        assertEquals("changed", values[0].getOrThrow())
        assertNull(values[1].getOrThrow())
        assertSame(error, values[2].exceptionOrNull())
    }
}
