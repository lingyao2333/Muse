# Crypto Spec(加密落地)— 占位

> **状态**:⚠️ 占位文档。M3 启动时填实。
>
> **受众**:安全工程师 + Android/iOS/HarmonyOS 工程师
> **范围**:Argon2id 参数、BIP39/BIP32 派生路径、AES-256-GCM nonce 策略、X25519 信封打包格式

---

## 待补充内容

### 1. 密钥层次(Spec §6)

- Keystore → DEK 派生路径
- DEK → 字段级 AES-256-GCM 加密细节
- passphrase 派生(Argon2id 参数锁定)

### 2. BIP39 助记词恢复

- 词表来源(BIP39 English / 中文?)
- seed 派生(BIP39 mnemonic → seed)
- BIP32 master key 派生路径(如 m/44'/0'/0'/0)
- 私钥存储位置(Keystore vs Keychain vs HUKS)

### 3. AES-256-GCM nonce 策略

- nonce 长度(12 字节标准)
- 生成方式(每条消息唯一 / counter / random)
- 重复使用风险与缓解

### 4. X25519 信封打包(M4 协议)

- ECDH(priv, pub) → shared_secret
- HKDF 派生 wrap_key
- envelope 格式(版本号 / device_key_id / encrypted_dek / nonce / ciphertext / aad)
- 跨平台兼容性(macOS/iOS 的 CryptoKit vs Java/libsodium)

---

## 临时引用

- [`../../SPEC.md §6`](../../SPEC.md#6-加密方案) - 总体密钥层次图
- [`../../.harness/docs/persona-protocol.md`](../../.harness/docs/persona-protocol.md) §3.3 - 隐私边界
- [`../../../MuseCloud/docs/INTEGRATION_MUSE.md §5.4`](../../../MuseCloud/docs/INTEGRATION_MUSE.md#54-envelope-加密规范m4-g1--文档先行代码待补) - 信封加密规范

---

## 下一步

M3 启动时,基于 persona-protocol §3.3 把加密细节落到 `android/core/crypto/`。
