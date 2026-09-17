# CloudSync 架构 — Sprint 27.10

> **状态**:🟢 设计完成,实装开始
> **日期**:2026-09-16
> **核心原则**:**4 层隐私防护**(数据边界 / 颗粒化同意 / E2E 加密 / 可审计可撤销)
> **关联**:[`feedback-personal-privacy-isolation.md`](../../Users/Administrator/.zcode/cli/memories/projects/ai-project-15a32ab77d686a09/memory/feedback/feedback-personal-privacy-isolation.md)

---

## 1. 4 层防护架构

```
┌─────────────────────────────────────────────────────────────┐
│ Layer 4: 可审计可撤销                                       │
│ - 推送日志(本地保存)│
│ - 撤销立即生效(关闭云端 + 清密文)|
│ - 密钥轮换(切断与云端)|
└──────────────────┬──────────────────────────────────────────┘
                   │
┌──────────────────┴──────────────────────────────────────────┐
│ Layer 3: 端到端加密                                         │
│ - 数据在 Muse 端加密(Nacl/ChaCha20-Poly1305)|
│ - 密钥 Muse 实例生成,本地存储 │
│ - 云端只看到密文(零知识)|
└──────────────────┬──────────────────────────────────────────┘
                   │
┌──────────────────┴──────────────────────────────────────────┐
│ Layer 2: 颗粒化同意                                         │
│ - 上报 κ 度量 [✓ opt-in]  │
│ - 上传 LoRA [  opt-in]  │
│ - 备份 Memory [  opt-in]  │
│ - 接收推送 [✓ 默认开,无隐私风险]│
│ - 下载模板 [  opt-in]  │
│ - 跨设备同步 [  opt-in]  │
│ 默认:全关(除推送接收)|
└──────────────────┬──────────────────────────────────────────┘
                   │
┌──────────────────┴──────────────────────────────────────────┐
│ Layer 1: 数据边界                                           │
│ - Memory / LoRA / Persona / Feedback 默认本地 │
│ - App 沙箱 + 文件加密 │
│ - 命名空间隔离(每用户独立)|
└─────────────────────────────────────────────────────────────┘
```

---

## 2. 颗粒化同意 — 6 个独立开关

| 数据项 | 默认 | 关闭时 | 开启时 |
|--------|------|-------|-------|
| **接收云端推送** | ✅ 开 | 收不到云端更新(本地仍工作)| 接收云端 LoRA / promoter |
| **上报 κ 度量** | ❌ 关 | κ 永远在本地 | κ 度量聚合到云端(脱敏) |
| **上传 LoRA adapter** | ❌ 关 | LoRA 仅本地 | 用户贡献的 LoRA 上传云端 |
| **备份 Memory** | ❌ 关 | Memory 仅本地 | Memory 加密上传 |
| **下载 Persona 模板** | ❌ 关 | 仅用本地 Persona | 下载云端共享模板 |
| **跨设备同步** | ❌ 关 | Memory 仅本机 | 同步到登录账户的其他设备 |

**关键约束**:
- 上传类数据 → 默认关
- 接收类数据 → 默认开(无隐私风险)
- 每个开关独立,互不影响

---

## 3. 端到端加密设计

### 3.1 密钥管理

```
Muse 实例启动:
├─ 生成本地密钥对(Nacl Box 或 ChaCha20-Poly1305)
├─ 私钥:EncryptedSharedPreferences 存储(AES-GCM 包装)
├─ 公钥:可选上传到云端(让云端能加密推送给你)
└─ 密钥 ID(本地生成)用于密钥轮换
```

### 3.2 数据流加密

```
设备 ─→ 云端:
  plaintext
    → Muse 端用云端公钥加密(E2E)
    → 上传密文
    → 云端只看到密文(无法解密)

云端 ─→ 设备:
  云端用设备公钥加密
    → 下发密文
    → Muse 端用本地私钥解密
    → plaintext
```

### 3.3 加密算法选择

| 用途 | 算法 | 理由 |
|------|------|------|
| **本地敏感数据** | AES-GCM-256(Jetpack Security)| 系统级集成 |
| **端到端加密** | X25519 + ChaCha20-Poly1305 | 现代、抗量子(部分)|
| **签名** | ed25519 | 已集成(Sprint 27.2) |

---

## 4. 数据流矩阵

| 数据类型 | 流向 | 加密 | 默认 |
|---------|------|------|------|
| Memory entry | 设备 → 云端(opt-in) | E2E | 关 |
| LoRA adapter | 设备 → 云端(opt-in) | E2E | 关 |
| κ 度量 | 设备 → 云端(opt-in) | TLS 即可(已聚合) | 关 |
| 云端 LoRA | 云端 → 设备 | E2E | 开(接收)|
| 云端 Promoter | 云端 → 设备 | E2E | 开(接收)|
| Persona 模板 | 双向(opt-in) | E2E | 关 |
| 跨设备 Memory | 双向(opt-in) | E2E | 关 |
| **任何未明确同意的数据** | — | — | **永不离开设备** |

---

## 5. 撤销机制

### 5.1 立即撤销

```
用户关闭云端开关
  ↓
本地:标记 cloudEnabled = false(立即生效)
  ↓
本地:停止所有待发送的推送队列
  ↓
云端(下次同步时):收到撤销信号
  ↓
云端:标记用户为"撤销",保留数据 30 天(用户可要求立即删除)
  ↓
本地:30 天后从云端拉取"数据已删除"确认
```

### 5.2 密钥轮换

```
用户点击"轮换密钥"
  ↓
本地:生成新密钥对
  ↓
本地:用旧密钥解密所有历史数据
  ↓
本地:用新密钥重新加密
  ↓
云端:接收新公钥(用旧公钥加密发送)
  ↓
云端:下次推送用新公钥加密
  ↓
旧密钥完全废弃
```

### 5.3 彻底删除

```
用户点击"彻底删除云端数据"
  ↓
本地:发送"删除请求"(签名)
  ↓
云端:验证签名 → 删除所有用户数据
  ↓
云端:返回"已删除"确认
  ↓
本地:清除本地密钥
  ↓
本地:清除所有 opt-in 记录
```

---

## 6. 数据最小化(Privacy by Design)

### 6.1 κ 度量上报(脱敏)

```json
{
  "user_id_hash": "sha256(...)",      // 哈希,不可逆
  "metrics": {
    "overall": 0.75,                  // 聚合值,无原始数据
    "accuracy": 0.78,
    "sample_size": 100,               // 仅数量
    "time_window": "2026-09-15"        // 时间段,非精确
  },
  "demographics_hash": "...",          // 完全脱敏
  "no_personal_data": true
}
```

### 6.2 LoRA 上传(可选)

```json
{
  "user_optional": true,              // 用户主动选择
  "lora_data": "<encrypted>",
  "base_model": "qwen-7b",
  "metadata": {
    "size_bytes": 1234567,
    "training_samples": 100,
    "kappa": 0.85
  },
  "no_personal_data_in_lora": true
}
```

### 6.3 不上传的数据(永不离设备)

| 数据 | 原因 |
|------|------|
| Feedback 原始条目 | 太敏感 |
| Persona 具体配置 | 个人偏好 |
| Memory 全文 | 包含用户思维 |
| κ 度量原始计算过程 | 包含用户数据 |
| Self-reflection 日志 | 思考过程 |
| 任何未明确同意的数据 | 默认安全 |

---

## 7. 审计日志(本地保存)

```
CloudAuditLog(JSON Lines):
[
  {
    "timestamp": "2026-09-16T10:00:00Z",
    "action": "cloud_enabled",
    "data_type": "kappa_upload",
    "consent": true,
    "encrypted_size": 256
  },
  {
    "timestamp": "2026-09-16T10:05:00Z",
    "action": "cloud_disabled",
    "data_type": "all",
    "reason": "user_revoked"
  },
  ...
]

用户可随时查看(Settings > Privacy > Audit Log)
不可编辑,不可删除(只追加)
云端无法访问(本地存储)
```

---

## 8. 命名空间隔离(多用户场景)

```
用户 A:
├─ memory/user-a-xxx (EncryptedSharedPreferences)
├─ lora/user-a-yyy (加密文件)
└─ feedback/user-a-zzz

用户 B:
├─ memory/user-b-xxx (独立加密)
├─ lora/user-b-yyy
└─ feedback/user-b-zzz

跨用户访问:严禁(物理上不可达)
```

---

## 9. 加密实现细节

### 9.1 本地加密(Jetpack Security)

```kotlin
val masterKey = MasterKey.Builder(context)
    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
    .build()

val encryptedPrefs = EncryptedSharedPreferences.create(
    context,
    "muse_secure_prefs",
    masterKey,
    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
)

// 使用
encryptedPrefs.edit().putString("local_privkey_hex", privKeyHex).apply()
```

### 9.2 端到端加密(Nacl / Tink)

```kotlin
// 加密(Muse 端)
val sharedKey = curve25519ScalarMult(
    myPrivateKey,
    cloudPublicKey
)
val encrypted = encryptChaCha20Poly1305(sharedKey, plaintext)

// 解密(Muse 端,接收云端推送)
val sharedKey = curve25519ScalarMult(
    myPrivateKey,
    cloudEphemeralPublic
)
val plaintext = decryptChaCha20Poly1305(sharedKey, ciphertext)
```

---

## 10. 隐私测试要求

| 测试类别 | 测试 |
|---------|------|
| **默认安全** | `cloudEnabled=false`,无任何数据上传 |
| **opt-in 边界** | 每个开关独立,关闭一个不影响其他 |
| **加密验证** | 上传数据 = 密文(不等同明文)|
| **撤销** | 关闭云端后,无新数据上传 |
| **数据最小化** | κ 上报只含聚合值,无原始条目 |
| **命名空间** | 用户 A 不能读用户 B 数据(物理隔离) |
| **审计** | 所有云端操作在本地有日志 |
| **密钥** | 私钥只在本地,云端不可访问 |

---

## 11. 风险与缓解

| 风险 | 缓解 |
|------|------|
| 私钥泄露 | EncryptedSharedPreferences + 设备绑定 |
| 云端被入侵 | E2E 加密(云端无法解密)|
| 用户撤销不彻底 | 30 天延迟删除 + 确认机制 |
| 第三方 SDK 后门 | 审计所有云端调用,只允许 opt-in 数据 |
| 重放攻击 | 时间戳 + nonce + ed25519 签名 |
| 元数据泄露 | κ 上报前聚合,不传原始数据 |

---

## 12. 实现计划

### 12.1 Go 侧(GrandSource)

```
pkg/cloud/
├── config.go           // CloudConfig + 颗粒化开关
├── push.go             // PushClient(主动推送)
├── pull.go             // PullClient(接收推送)
├── encryption.go       // E2E 加密工具
├── audit.go            // 审计日志
└── *_test.go
```

### 12.2 Kotlin 侧(Muse Android)

```
core/plugin/src/main/java/com/muse/plugin/cloud/
├── CloudConfig.kt           // 与 Go 侧对应
├── CloudSyncManager.kt      // 统一管理,强制隐私边界
├── CloudAuditLog.kt         // 审计日志
├── KeyManager.kt            // E2E 密钥管理
└── ConsentManager.kt        // 颗粒化同意
```

---

## 文档修订记录

| 版本 | 日期 | 状态 | 作者 |
|------|------|------|------|
| v1.0 | 2026-09-16 | 架构设计完成 | MiniMax-M3 |
