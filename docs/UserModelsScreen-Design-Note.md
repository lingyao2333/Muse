# User Models Screen — Compose UI 设计记录(Sprint 27.9)
> **状态**:🟡 **设计完成,实装留待 `:feature:settings`**(Sprint 27.9 部分完成)
> **日期**:2026-09-15
> **理由**:`:core:plugin` 模块保持轻量(纯契约层),Compose UI 依赖过重,迁移到 `:feature:settings` 实际落地。

---

## 1. UI 设计规格

### 1.1 显示位置
**Settings > AI Models**(`:feature:settings` 模块)

### 1.2 元素清单

```
┌─────────────────────────────────────┐
│ AI 模型                            │
├─────────────────────────────────────┤
│ ┌─────────────────────────────────┐│
│ │ ✓ model_qwen_7b.mlmodelc       ││
│ │   4.2 MB · κ 0.85 · ios-arm64   ││
│ │   训练 12 次                   ││
│ └─────────────────────────────────┘│
│                                     │
│ [导入新模型] [重置为内置]          │
│                                     │
│ 已安装模型 (3)                      │
│                                     │
│ ┌─────────────────────────────────┐│
│ │ ML model_qwen_7b.mlmodelc       ││
│ │    4.2 MB · κ 0.85 · file_picker││
│ │                          [激活][删]│
│ ├─────────────────────────────────┤│
│ │ TF model_personal_v1.tflite     ││
│ │    2.1 MB · κ 0.78 · air_drop   ││
│ │                          [激活][删]│
│ ├─────────────────────────────────┤│
│ │ ON model_llama_8b.onnx          ││
│ │    4.7 GB · κ 0.92 · url        ││
│ │                          [激活][删]│
│ └─────────────────────────────────┘│
└─────────────────────────────────────┘
```

### 1.3 交互流程

```
用户点击 [导入新模型]
    ↓
启动 UserImportActivity(Intent.ACTION_OPEN_DOCUMENT)
    ↓
SAF 文件选择器(系统标准)
    ↓
用户选择 .mlmodelc / .tflite / .onnx
    ↓
UserImportActivity.handleImportUri()
    ↓
UserModelManager.importFile()
    ↓
- 复制到 user_imports/<id>.<ext>
- 计算 sha256
- 写入 index.json
- (可选)激活新模型

UI 自动刷新(订阅 StateFlow)
```

### 1.4 Compose 代码骨架(待 :feature:settings 实装)

```kotlin
// :feature:settings/src/main/java/com/muse/settings/aimodels/UserModelsScreen.kt

@Composable
fun UserModelsScreen(
    stateFlow: StateFlow<UserModelsUiState>,
    onImportClick: () -> Unit,
    onActivateClick: (String) -> Unit,
    onDeleteClick: (String) -> Unit,
    onResetClick: () -> Unit
) {
    val state by stateFlow.collectAsState()
    // ... 见 Sprint 27.9 设计稿
}
```

---

## 2. 数据契约

### 2.1 UserModelUiState(已实装在 `:core:plugin`)

```kotlin
data class UserModelsUiState(
    val models: List<UserModel> = emptyList(),
    val activeModel: UserModel? = null,
    val isImporting: Boolean = false,
    val errorMessage: String? = null
)
```

### 2.2 ViewModel 接口(待 :feature:settings 实装)

```kotlin
interface UserModelsViewModel {
    val uiState: StateFlow<UserModelsUiState>
    fun importFromUri(uri: Uri)
    fun activate(modelId: String)
    fun delete(modelId: String)
    fun resetToDefault()
}
```

---

## 3. 触发入口(4 种)

| 方式 | 平台 | 实现 |
|------|------|------|
| **SAF 文件选择器** | Android | `Intent.ACTION_OPEN_DOCUMENT`(已实装 `UserImportActivity`)|
| **Share Sheet "Open in Muse"** | Android | `Intent.ACTION_SEND` + `EXTRA_STREAM` |
| **AirDrop** | iOS | `UIDocumentPickerViewController`(Sprint 27.5 deferred)|
| **URL 粘贴** | Android/iOS | 内嵌输入框 + `URLSession.download` |

---

## 4. 关键设计决策

| 决策 | 选择 | 理由 |
|------|------|------|
| 默认激活谁 | 内置版本 | 安全,避免导入失败导致 app 无法启动 |
| 是否自动激活新模型 | ❌(用户手动) | 避免覆盖用户当前选择 |
| 删除确认 | 是(弹窗) | 防止误删 |
| 列表排序 | 按 importedAt desc | 最新导入在前 |
| 类型图标 | ML/TF/ON 三色 | 视觉区分 |
| κ 显示 | "0.85" / "—" | 已激活的显示,未评估显示 — |

---

## 5. Sprint 27.9 实际完成状态

| 项 | 状态 |
|----|------|
| UserModel data class | ✅ `:core:plugin/rsi/UserModel.kt` |
| UserModelManager 完整功能 | ✅ `:core:plugin/rsi/UserModelManager.kt` |
| UserImportActivity(Android Intent)| ✅ `:core:plugin/rsi/UserImportActivity.kt` |
| UserModelsScreen(Compose UI)| 🟡 设计完整,实装留待 `:feature:settings` |
| 单元测试(UserModelManager 10 个)| ✅ `:core:plugin/test/...UserModelManagerTest.kt` |

---

## 文档修订记录

| 版本 | 日期 | 状态 | 作者 |
|------|------|------|------|
| v1.0 | 2026-09-15 | 设计完成 | MiniMax-M3 |
