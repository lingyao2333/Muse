# core/protocol

灵犀数据模型(三端同构)。

**权威规范**:[`.harness/docs/persona-protocol.md`](../../../.harness/docs/persona-protocol.md) + [`SPEC.md §4`](../../../SPEC.md)

**当前包含**:

| 类型 | 文件 | 用途 |
|---|---|---|
| `Persona` / `PersonaType` | `Persona.kt` | 四人格协议(MASTER / WORK / LIFE / PRIVATE) |
| `Session` | `Session.kt` | 对话会话 |
| `Message` / `MessageRole` / `ContentType` | `Message.kt` | 对话消息 |
| `MemoryItem` / `MemoryQuery` | `MemoryItem.kt` | 长期记忆条目 + 查询 |
| `SyncRecord` / `SyncPushRequest` / `SyncPullRequest` 等 | `SyncRecord.kt` | M4 密文同步协议层 |

**三端同构约束**:本包的所有 data class 必须在 iOS(Swift)和 HarmonyOS(ArkTS)各复刻一份。
禁止在 platform 层添加仅 Android 适用的字段或注解。

**Phase B/C/D 演进**:
- Phase B:core/memory 引用本包 + Room schema + SQLCipher 加密
- Phase C:core/persona 引用本包 + PersonaEngine 实现
- Phase C:core/inference 引用本包 + 路由决策
- Phase D:feature/* 引用本包 + Compose UI
