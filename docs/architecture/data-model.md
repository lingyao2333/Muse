# Data Model(数据模型)— 占位

> **状态**:⚠️ 占位文档。M2 启动时填实。
>
> **受众**:Android 工程师(iOS/HarmonyOS 按 protocol 复刻)
> **范围**:Room/SQLCipher schema,Persona/Session/Message/MemoryItem/SyncRecord 数据结构

---

## 待补充内容

详细 Kotlin data class、SQLite DDL、索引、外键、迁移策略、SQLCipher passphrase 派生路径、加密字段边界(哪些字段 AES-GCM,哪些明文)。

### 临时引用

详细草案见:
- [`../../SPEC.md §4`](../../SPEC.md#4-数据模型coreprotocol-权威定义三端同构)
- [`../../.harness/docs/persona-protocol.md`](../../.harness/docs/persona-protocol.md) §2 数据模型(完整草案)

---

## 下一步

M2 Phase B 启动时,基于 `persona-protocol.md §2` 把 data class 落到 `android/core/protocol/`,把 DDL 落到 `android/core/memory/schema.sql`。
