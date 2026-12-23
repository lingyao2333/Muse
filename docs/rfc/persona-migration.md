# RFC: 人格迁移与作用域边界（记忆 4.2）

- 状态：已实现（2026-12-23）
- 范围：Android `core:memory` / `core:plugin`
- 代码：`core/memory/.../repo/PersonaMigrationService.kt`、`PersonaProfileStore.kt`、`MemoryScope.kt`

## 1. 背景

`persona-protocol.md §5` 要求子人格是 MASTER 的投影视图，可复制 / 合并 / 迁移 / 擦除，
同时 PRIVATE 数据不得离开私密作用域。此前只有 `persona_id` 隔离，没有迁移实现。

## 2. 记忆作用域

| 人格 | 写入 persona_id | 读取作用域 |
|---|---|---|
| MASTER | `persona-MASTER` | 仅 MASTER |
| WORK | `persona-WORK` | WORK + MASTER（共享基础） |
| LIFE | `persona-LIFE` | LIFE + MASTER（共享基础） |
| PRIVATE | `persona-PRIVATE` | 仅 PRIVATE（独立密钥 `v3.`） |
| system | `system` | 全人格 `system:*`（全局事实 / 审计） |

## 3. 操作语义

所有操作必须 `confirmed = true`（禁止静默漂移），每次操作写一条
`system:persona.migration.<ts>` 审计记忆。

| 操作 | 语义 | 冲突策略 |
|---|---|---|
| `copy(source, target)` | 复制源人格全部记忆（含画像 `profile.*`）到目标 | 目标已有同 key → 跳过 |
| `merge(source, target)` | 复制 + 冲突合并 | 目标已有同 key 且源 `salience` 更高才覆盖 |
| `migrate(source, target)` | 先复制，再清空源人格全部记忆 | 同 copy |
| `erase(type)` | 清空指定人格全部记忆（含画像） | — |

key 重写：`persona:<SOURCE>:<rest>` → `persona:<TARGET>:<rest>`；`system:*` 不参与迁移。

## 4. 隐私硬规则

- `source == PRIVATE` 的 copy / merge / migrate 一律拒绝（PRIVATE 记忆零外传）。
- `target == PRIVATE` 允许（数据进入私密保险箱）。
- MASTER 不可 `migrate`（不得清空主人格记忆），不可 `erase`。
- 同步 / 导出路径使用 `MemoryRepository.listForSync()`：强制排除
  `persona-PRIVATE` 与 `TAINTED`，PRIVATE 写入使用独立密钥（`MemoryCrypto` v3）。
- PRIVATE 私钥文件 `persona_privkey_v1_persona-PRIVATE` 与记忆独立密钥
  `memory_private_ikm_v1.bin` 均由 `SecureFileStore` 保护，不入同步/备份。

## 5. 后续

- UI 入口（设置页人格管理）可按本 RFC 调用 `PersonaMigrationService`。
- 跨设备恢复时需按 target 人格重新派生密钥（当前仅本地迁移）。
