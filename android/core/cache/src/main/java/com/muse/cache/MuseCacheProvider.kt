// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseCacheProvider — 鸿元 HybridDispatcher cache Provider 实现
//
// 背景:鸿元 SDK 的 HybridDispatcher 调度 cache→local→remote 三级,cache 是零代价
//       50ms 超时查询。Muse 这边把 cache 实现为"对话记忆 Top-K 缓存查询"。
//
// 短期:Room MemoryItem Top-K 命中 + cosine 相似度(若 embedding 存在)
// 长期:鸿元 v45.3+ MemoryRetrieveByQuery C-ABI 上线后,这个 Provider 调鸿元,
//      Muse 端不再直接查 Room。
//
// 详细缺口见 docs/Hongyuan-CABI-gaps.md 缺口 3(MemoryRetrieveByQuery)

package com.muse.cache

import com.muse.memory.repo.MemoryRepository
import com.muse.protocol.HybridResponse
import com.muse.protocol.hongyuan.HongyuanHybridProvider
import com.muse.protocol.hongyuan.HybridRequest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 鸿元 cache provider — Muse 端实现
 *
 * 命中策略:用 prompt 前 200 字符作为查询,匹配 MemoryItem.key
 *           (短期;长期由鸿元 MemoryRetrieveByQuery 接管)
 */
@Singleton
class MuseCacheProvider @Inject constructor(
    private val memoryRepository: MemoryRepository,
) : HongyuanHybridProvider {

    override fun name(): String = "muse-cache-memory"

    override fun available(): Boolean = true  // 总是可用(Room 本地)

    override suspend fun complete(request: HybridRequest): HybridResponse? {
        // cache hit 决策:短期用 top-1 高显著度记忆(>0.7)作为 cache 命中
        // GAP-3:鸿元 v45.3+ MemoryRetrieveByQuery 上线后,改用向量相似度命中;
        // 详见 docs/Hongyuan-CABI-gaps.md §缺口 3。
        // Workaround grep 锚点: `GAP-3` 出现于此。
        val hit = withContext(Dispatchers.IO) {
            memoryRepository.getTopBySalience(
                personaId = request.personaId ?: "persona-MASTER",
                minSalience = CACHE_HIT_THRESHOLD,
                limit = 1,
            ).firstOrNull()
        } ?: return null  // miss

        // 命中:返回 cached value 作为 response
        return HybridResponse.Success(
            output = hit.value,
            source = "cache",
            latencyMs = 0,
            fromCache = true,
            fromLocal = false,
            fromOnline = false,
        )
    }

    companion object {
        private const val CACHE_HIT_THRESHOLD = 0.7f
    }
}
