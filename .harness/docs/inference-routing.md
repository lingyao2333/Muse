# Inference Routing(推理路由)— 领域知识

> **受众**:`inference-expert` rein + 涉及 fast/orchestration 路由的开发者
> **范围**:灵犀推理路由决策矩阵、运行时选型、性能基线

> ⚠️ **2026-09-29 全天变更记录(按时间序)**
> ① 上半日:云端路径(cloud_path)退役——owner 决策"MuseCloud 不绑定不转发",
> `:core:remote` / MuseRemoteProvider / CloudPathBackend / 设置页云端开关删除。
> ② 下半日:云端档以**基座直连 BYO** 语义回归(Sprint 57)——owner 澄清三模型
> 架构叙事(基座 v40 设计中 online LLM 是 **primary 主力**,"cache → 端侧 → 云端"
> 是降级链顺序而非重要性排序),且鸿元基座 `adapters/llm` 可设备直连厂商,
> 无需任何中间转发方。GAP-1.5:`RegisterHybridDispatcher` remote 槽接真 provider
> (用户 BYO api_key + 确认模型名);Muse 端 `HongyuanRemoteProvider` 经
> `HybridComplete` C-ABI 消费。**云端档默认关闭 opt-in,PRIVATE 永远 OFFLINE**;
> OFFLINE_FIRST = cache → local → remote(端侧先行,本地 miss/error 落云端主力)。
> 下文 §1/§2 中 cloud_path 相关行保留为历史决策记录,当前实现以 GAP-1.5 直连为准。

---

## 1. 三路路由(SPEC §10)

```
输入 → 意图/复杂度粗判
 ├─ 快速路径(fast_path): 本地 llama.cpp(Qwen2.5-1.5B-Instruct 起步)
 ├─ 编排路径(orchestration_path): 鸿元 AgentRun(工具调用/多步规划/记忆读写)
 └─ 云端路径(cloud_path): 【Sprint 57 回归·基座直连】用户 BYO key + 确认模型名,
    设备直连厂商(不经 MuseCloud);默认关,PRIVATE 禁用
规则: 断网全本地可用;PRIVATE 人格只走端侧(双层防御:OFFLINE 槽位序 + provider 首行检查)
```

---

## 2. 路由决策矩阵

### 2.1 决策输入

| 信号 | 来源 | 取值范围 |
|---|---|---|
| `isOffline` | 网络状态 | true / false |
| `personaType` | PersonaEngine | MASTER / WORK / LIFE / PRIVATE |
| `inputComplexity` | 复杂度粗判 | SIMPLE / MEDIUM / COMPLEX |
| `requiresTools` | 工具调用检测 | true / false |
| `requiresMemory` | 上下文长度 | true / false |
| `userCloudEnabled` | muse.yaml | true / false |
| `deviceRam` | 系统信息 | GB |

### 2.2 决策表

| isOffline | persona | complexity | tools | memory | cloud | **decision** |
|---|---|---|---|---|---|---|
| ✅ | 任意 | SIMPLE | ❌ | ❌ | * | **fast_path** |
| ✅ | 任意 | 任意 | 任意 | 任意 | * | **fast_path**(断网强制) |
| ❌ | MASTER/WORK/LIFE | SIMPLE | ❌ | ❌ | * | **fast_path** |
| ❌ | MASTER/WORK/LIFE | MEDIUM | ❌ | ✅ | * | **orchestration_path** |
| ❌ | MASTER/WORK/LIFE | COMPLEX | ✅ | * | * | **orchestration_path** |
| ❌ | MASTER/WORK/LIFE | 任意 | 任意 | 任意 | ✅ enabled | **cloud_path**(可选) |
| ❌ | **PRIVATE** | 任意 | 任意 | 任意 | * | **fast_path**(强制禁云) |
| * | * | * | * | * | ❌ disabled | **不选 cloud_path** |

> **规则**:`fast_path` 不可用(模型未下载/OOM)时降级到 `orchestration_path`;`orchestration_path` 不可用时降级到 `cloud_path`(若 PRIVATE 强制不走 cloud);全部失败则本地兜底错误响应。

### 2.3 复杂度粗判算法(M2 占位)

```kotlin
enum class Complexity { SIMPLE, MEDIUM, COMPLEX }

fun estimateComplexity(input: String): Complexity {
    val tokens = tokenize(input)
    return when {
        tokens.size < 20 && !input.contains("?") -> Complexity.SIMPLE
        tokens.size < 100 -> Complexity.MEDIUM
        else -> Complexity.COMPLEX
    }
}
```

> **未来改进**:接入 LLM-based 复杂度分类器(基座可提供 `HongyuanSDK_ClassifyComplexity`);当前 MVP 用启发式。

---

## 3. 运行时选型(SPEC §10 + MVP_PATH §Phase E)

### 3.1 Android

| 优先级 | 运行时 | 模型 | 大小 | 备注 |
|---|---|---|---|---|
| **首选** | llama.cpp Android | Qwen3-1.7B-Instruct (Q4) | ~1.2 GB | 中文友好,Apache-2.0 |
| 备选 | llama.cpp Android | Phi-3-mini-4k (Q4) | ~2.3 GB | 英文更好,需更多内存 |
| 备选 | llama.cpp Android | Gemma-2-2B-IT (Q4) | ~1.6 GB | Google 出品,Apache-2.0 |
| 兜底 | LiteRT | Phi-3-mini (TFLite) | ~2.5 GB | 兼容性最好但性能一般 |

### 3.2 iOS(M5 待定)

| 优先级 | 运行时 | 模型 | 备注 |
|---|---|---|---|
| 候选 | llama.cpp iOS fork | Qwen3-1.7B-Instruct | 与 Android 同模型 |
| 候选 | Core ML | Phi-3-mini (Core ML 转换) | 苹果生态优化 |
| 候选 | MediaPipe LLM | Gemma-2-2B-IT | Google 跨平台 |

### 3.3 HarmonyOS(M5 待定)

| 优先级 | 运行时 | 模型 | 备注 |
|---|---|---|---|
| 候选 | MindSpore Lite | 待定 | 华为生态 |
| 候选 | llama.cpp HarmonyOS fork | Qwen3-1.7B-Instruct | 跨平台复用 |

---

## 4. 性能基线(M2 验收目标)

| 指标 | 目标 | 实测(TBD) |
|---|---|---|
| 首 token 延迟 (fast_path, 简单输入) | < 1s | TBD |
| 完整响应延迟 (fast_path, 100 tokens 输出) | < 5s | TBD |
| 内存峰值 (Qwen3-1.7B Q4) | < 3 GB | TBD |
| 模型加载时间 (冷启动) | < 10s | TBD |
| 推理路由切换延迟 | < 100ms | TBD |
| cloud_path 调用延迟(网络) | < 3s | TBD |

> 性能基线由 tester rein 在 M2 完成后实测填入。

---

## 5. Token 预算管理

```kotlin
data class TokenBudget(
    val maxInputTokens: Int = 4096,
    val maxOutputTokens: Int = 1024,
    val maxContextTokens: Int = 8192,    // 含记忆上下文
    val reservedForMemory: Int = 1024
)

fun allocateTokens(input: String, memory: List<MemoryItem>): TokenAllocation {
    val inputTokens = tokenize(input).size
    val memoryTokens = memory.sumOf { tokenize(it.value).size }
    require(memoryTokens <= budget.reservedForMemory) { "Memory overflow" }
    val available = budget.maxContextTokens - inputTokens - memoryTokens
    return TokenAllocation(
        inputTokens = inputTokens,
        memoryTokens = memoryTokens,
        availableOutputTokens = minOf(available, budget.maxOutputTokens)
    )
}
```

---

## 6. 模型权重管理

### 6.1 下载流程

- 检测权重不存在 → 弹窗提示 → 用户确认 → 从官方源下载
- 官方源:HuggingFace / Ollama / llama.cpp 官方仓库(AGENTS §Security 禁止社区镜像)
- SHA256 校验
- 失败重试(指数退避,最多 3 次)

### 6.2 存储位置

- `~/.muse/models/`(用户目录,不入 git,受 `.gitignore` 保护)
- 多模型并存,按需加载

### 6.3 更新策略

- 手动触发(用户主动检查更新)
- 不自动更新(隐私优先原则)

---

## 7. 已知缺口 / 待 PR

| ID | 描述 | 影响 | 优先级 |
|---|---|---|---|
| IR-G1 | 复杂度粗判算法简单(启发式) | 路由决策可能不准 | P2(基座可提供 LLM-based 分类器) |
| IR-G2 | 无运行时健康监控(模型加载失败 / OOM) | 降级路径不可靠 | P1(M2 必补) |
| IR-G3 | 无 token 预算超额保护 | 可能因超长记忆导致输入截断 | P1(M2 必补) |
| IR-G4 | cloud_path 默认禁用但 UI 未明示 | 用户可能困惑 | P2(M2 之后 UX 改进) |

---

## 8. 反向需求(给基座)

如果 Muse 需要基座扩展以下能力,提需求到 GrandSource:

| 需求 | 用途 | 当前状态 |
|---|---|---|
| `HongyuanSDK_ClassifyComplexity(input)` | LLM-based 复杂度分类 | ❌ 未实现,基座可扩展 |
| `HongyuanSDK_GetModelHealth(model_id)` | 模型运行时健康监控 | ❌ 未实现 |
| `HongyuanSDK_TokenCount(text, model)` | 精确 token 计数 | ⚠️ 部分实现,需对齐模型 |
| `HongyuanSDK_StreamingTokenBudget` | 流式输出时的 token 预算管理 | ❌ 未实现 |

> **原则**:这些能力如果 Muse 专用,自己实现;如果多产品通用(复杂度分类、token 计数),提给基座扩展。

---

## 9. 参考

- [SPEC.md §10](../../SPEC.md#10-推理路由inference-router) - 推理路由规范
- [SPEC.md §3](../../SPEC.md#3-安卓端技术栈d3--androidreadme-固化) - 安卓端技术栈
- [docs/MVP_PATH.md §Phase E](../../docs/MVP_PATH.md) - 本地 llama.cpp 集成路径
- [docs/ARCHITECTURE_BOUNDARIES.md](../../docs/ARCHITECTURE_BOUNDARIES.md) - 基座/灵犀/SaaS 边界
- [flash/2026-09-04-personal-model-architecture.md](../../../../flash/2026-09-04-personal-model-architecture.md) - 模型架构决策
