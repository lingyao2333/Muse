# Persona Protocol(人格协议)— 领域知识

> **受众**:`persona-expert` rein + 涉及人格/记忆/隐私的开发者
> **范围**:灵犀 MASTER / WORK / LIFE / PRIVATE 四人格协议的设计与落地规范

---

## 1. 人格模型

### 1.1 四种人格

| 名称 | 身份 | 用途 | 同步策略 |
|---|---|---|---|
| **MASTER** | 主人格(唯一) | 全场景默认,跨投影视图统一身份 | 参与同步 |
| **WORK** | 工作投影视图 | 办公/专业场景 | 参与同步 |
| **LIFE** | 生活投影视图 | 日常/个人场景 | 参与同步 |
| **PRIVATE** | 私密投影视图 | 极端隐私(医疗/财务/情感) | **禁止同步**,数据不出设备 |

**核心规则**:
- 主人格 MASTER **唯一**,不可创建/删除/重命名
- 子人格(WORK/LIFE/PRIVATE)是 MASTER 的"投影视图",共享记忆基础 + 各自独立的偏好/上下文
- 人格切换 = **上下文切换**(不是状态切换),不需要重启应用

### 1.2 数据隔离

- 每个 persona 拥有独立命名空间:`persona:{MASTER,WORK,LIFE,PRIVATE}:collection:key`
- 跨人格读取默认拒绝,需用户显式授权
- PRIVATE 的人格数据加密等级最高,即使设备被 root 也无法导出

---

## 2. 数据模型(SPEC §4 草案)

### 2.1 Persona

```kotlin
data class Persona(
    val id: String,                        // UUID
    val type: PersonaType,                 // MASTER | WORK | LIFE | PRIVATE
    val name: String,                      // 用户可重命名(WORK/LIFE)
    val createdAt: Long,
    val updatedAt: Long,
    val allowSilentDrift: Boolean = false, // SPEC §5:禁止静默漂移
    val publicKeyX25519: ByteArray? = null // 信封加密用
)

enum class PersonaType { MASTER, WORK, LIFE, PRIVATE }
```

### 2.2 Session

```kotlin
data class Session(
    val id: String,
    val personaId: String,                 // 关联 persona
    val title: String,
    val createdAt: Long,
    val lastMessageAt: Long,
    val messageCount: Int
)
```

### 2.3 Message

```kotlin
data class Message(
    val id: String,
    val sessionId: String,
    val role: MessageRole,                 // USER | ASSISTANT | SYSTEM
    val content: String,                   // 明文(本地)/密文(上传时)
    val contentType: ContentType,          // TEXT | IMAGE | VOICE | ...
    val createdAt: Long,
    val tokensUsed: Int? = null
)
```

### 2.4 MemoryItem

```kotlin
data class MemoryItem(
    val key: String,                       // e.g. "user.profile.name"
    val value: String,                     // 明文(本地)
    val personaId: String,                 // 人格作用域
    val salience: Float = 0.5f,            // 显著度 [0, 1]
    val validTime: Long? = null,           // 有效期
    val transactionTime: Long,             // 入库时间(双时态)
    val embedding: ByteArray? = null       // 向量(可选)
)
```

### 2.5 SyncRecord(M4 协议层)

```go
type SyncRecord struct {
    Collection string    `json:"collection"`     // "personas.work.notes"
    Key        string    `json:"key"`
    Payload    []byte    `json:"payload"`        // CIPHERTEXT
    Version    int64     `json:"version"`
    Deleted    bool      `json:"deleted"`
    CreatedAt  time.Time `json:"created_at"`
}
```

---

## 3. 关键协议规则

### 3.1 人格切换(SPEC §5)

```kotlin
class PersonaEngine {
    fun switchTo(target: PersonaType, confirmed: Boolean = false): Persona {
        require(target != PersonaType.PRIVATE || !isCloudPathEnabled()) {
            "PRIVATE persona cannot use cloud path"
        }
        require(confirmed || config.allowSilentDrift) {
            "Persona switch requires user confirmation (no silent drift)"
        }
        // ...切换上下文 + 持久化
    }
}
```

**禁止事项**:
- ❌ 静默切换人格(必须用户确认)
- ❌ PRIVATE 启用 cloud_path(必须本地推理)
- ❌ 删除 MASTER 人格

### 3.2 记忆作用域

- 写入记忆时必须指定 `personaId`
- 默认查询当前 persona 作用域
- 跨人格查询需要显式 `queryAcrossPersonas(allowedPersonas: Set<PersonaType>)`

### 3.3 隐私边界

| 数据类型 | 加密方式 | 同步策略 |
|---|---|---|
| Persona 元数据 | Keystore 加密 | 同步(除 PRIVATE 元数据) |
| Session 列表 | SQLCipher | 同步(除 PRIVATE session) |
| Message 明文 | 仅本地(SQLCipher 整库) | **绝不**明文上传 |
| Message 上传载荷 | 字段级 AES-256-GCM + X25519 envelope | 同步(除 PRIVATE) |
| MemoryItem | SQLCipher | 同步(除 PRIVATE) |

---

## 4. 跨端兼容矩阵

| 项 | Android | iOS | HarmonyOS |
|---|---|---|---|
| Persona 存储 | Room (SQLCipher) | GRDB (SQLCipher) | RelationalStore (加密 RDB) |
| 密钥存储 | Android Keystore | iOS Keychain | HUKS |
| 字段加密 | Tink (AES-256-GCM) | CryptoKit (AES-GCM) | Crypto Architecture Kit |
| 信封加密 | libsodium / Tink | CryptoKit (Curve25519) | Crypto Architecture Kit |
| 助记词 | BIP39 (Java) | BIP39 (Swift) | BIP39 (ArkTS) |

**兼容性测试**:每次协议变更必须同时更新三端的协议测试用例(SPEC §3 测试金字塔)。

---

## 5. 迁移路径 RFC(待定)

- **MASTER → 子人格**:复制基础 + 派生新偏好;不删除 MASTER 数据
- **子人格 → MASTER**:合并所有子人格的记忆到 MASTER,删除子人格
- **子人格 → 子人格**:跨人格迁移,需用户授权 + 加密导出/导入
- **PRIVATE → 任何**:需用户强确认 + 数据擦除原 PRIVATE 命名空间

详细迁移协议待 M2/M3 期间定稿。

---

## 6. 安全审计清单

每次 PR 涉及 Persona / Memory / Sync 时,tester 必须验证:

- [ ] MASTER 不可删除/重命名
- [ ] 切换人格必须用户确认(无 silent drift)
- [ ] PRIVATE 数据不出设备(memory dump / network capture / external storage 全部检查)
- [ ] 跨人格读取必须显式授权
- [ ] 字段加密往返一致(AES-GCM encrypt → decrypt = plaintext)
- [ ] 信封 envelope 加密往返一致(X25519 + AES-GCM)
- [ ] 助记词派生路径唯一性(BIP39 seed → BIP32 key 一致)
- [ ] SQLCipher 整库加密(hexdump 数据库文件无明文泄漏)

---

## 7. 参考

- [SPEC.md §4](../../SPEC.md#4-数据模型coreprotocol-权威定义三端同构) - 数据模型权威定义
- [SPEC.md §5](../../SPEC.md#5-人格协议persona-protocol) - 人格协议规范
- [SPEC.md §6](../../SPEC.md#6-加密方案) - 加密方案
- [docs/architecture/crypto-spec.md](../../docs/architecture/crypto-spec.md) - 加密落地细节(待补)
- [docs/architecture/data-model.md](../../docs/architecture/data-model.md) - Room schema(待补)
- [../MuseCloud/docs/INTEGRATION_MUSE.md §5](../../../../MuseCloud/docs/INTEGRATION_MUSE.md#5-密文同步m4-主战场) - M4 密文同步协议
