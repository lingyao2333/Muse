# CloudSync UI 集成设计(Sprint 27.12 实装记录)

> **状态**:🟢 Controller + ViewModel 实装,UI 集成留给 `:feature:settings`
> **日期**:2026-09-16
> **关联**:[`CloudSync-Architecture-v1.md`](./CloudSync-Architecture-v1.md) §UI

---

## 1. 架构分层

```
┌─────────────────────────────────────────────┐
│ :feature:settings(UI 层,Compose)│
│ ├─ CloudSyncSettingsScreen.kt │
│ ├─ PrivacyDashboardScreen.kt │
│ └─ collectAsState()消费 StateFlow│
└──────────────────┬──────────────────────────┘
                   │ (依赖)
┌──────────────────┴──────────────────────────┐
│ :core:plugin(逻辑层,无 Compose)│
│ ├─ CloudSyncController.kt ← Sprint 27.12 新增 │
│ ├─ CloudConfig.kt │
│ ├─ CloudAuditLog.kt │
│ └─ CloudSyncManager.kt │
└─────────────────────────────────────────────┘
```

**为什么分层**:避免 :core:plugin 引入 Compose 依赖(offline cache 限制),把 UI 集成留给 :feature:settings。

---

## 2. Controller 接口(Sprint 27.12 已实装)

### 2.1 状态

```kotlin
data class CloudSyncUiState(
    val cloudEnabled: Boolean,
    val endpoint: String,
    val consents: Map<DataType, Boolean>,  // 6 个 DataType 状态
    val revoked: Boolean,
    val auditLogSize: Int,
    val loading: Boolean,
    val errorMessage: String?
) {
    val activeUploadConsents: List<DataType>  // 计算属性
    val isAnyUploadActive: Boolean                // 计算属性
}
```

### 2.2 命令

```kotlin
class CloudSyncController(
    private var config: CloudConfig,
    private val auditLog: CloudAuditLog?
) {
    val state: StateFlow<CloudSyncUiState>
    
    suspend fun enableCloud(endpoint: String): CloudSyncResult
    suspend fun disableCloud(): CloudSyncResult
    suspend fun toggleConsent(dt: DataType, enabled: Boolean): CloudSyncResult
    suspend fun revoke(): CloudSyncResult
    fun getConfig(): CloudConfig
    fun restoreConfig(cfg: CloudConfig)
    fun clearError()
}
```

---

## 3. UI 集成代码示例(给 :feature:settings)

### 3.1 Settings 页面(顶级入口)

```kotlin
@Composable
fun SettingsScreen(controller: CloudSyncController) {
    val state by controller.state.collectAsState()
    
    LazyColumn {
        item {
            SettingsRow(
                title = "云端同步",
                subtitle = if (state.cloudEnabled) "已启用" else "未启用(默认)",
                icon = Icons.Default.Cloud,
                onClick = { navController.navigate("cloud_sync_detail") }
            )
        }
        item {
            SettingsRow(
                title = "隐私面板",
                subtitle = "查看当前共享状态",
                icon = Icons.Default.Security,
                onClick = { navController.navigate("privacy_dashboard") }
            )
        }
    }
}
```

### 3.2 CloudSync 详情页(6 项 toggle)

```kotlin
@Composable
fun CloudSyncDetailScreen(controller: CloudSyncController) {
    val state by controller.state.collectAsState()
    
    Column {
        // 顶部:全局开关(默认关闭)
        Row {
            Text("启用云端同步")
            Switch(
                checked = state.cloudEnabled,
                onCheckedChange = { enabled ->
                    if (enabled) {
                        controller.enableCloud(endpoint = state.endpoint.ifEmpty { "https://cloud.muse.app" })
                    } else {
                        controller.disableCloud()
                    }
                }
            )
        }
        
        // 警告:上传类默认全关(隐私优先)
        if (state.cloudEnabled) {
            ConsentToggle(
                title = "上报 κ 度量",
                description = "聚合后的反馈质量指标(脱敏)",
                enabled = state.consents[DataType.KAPPA_UPLOAD] == true,
                defaultOn = false,  // ← 隐私优先
                onToggle = { controller.toggleConsent(DataType.KAPPA_UPLOAD, it) }
            )
            ConsentToggle(
                title = "上传 LoRA adapter",
                description = "贡献训练产物帮助全局优化",
                enabled = state.consents[DataType.LORA_UPLOAD] == true,
                defaultOn = false,
                onToggle = { controller.toggleConsent(DataType.LORA_UPLOAD, it) }
            )
            // ... 等等
        }
        
        // 接收类(无隐私风险)
        ConsentToggle(
            title = "接收云端推送",
            description = "新 LoRA / promoter 配置(无隐私风险)",
            enabled = state.consents[DataType.RECEIVE_PUSH] == true,
            defaultOn = true,
            onToggle = { controller.toggleConsent(DataType.RECEIVE_PUSH, it) }
        )
        
        // 撤销按钮(红色,警示)
        DangerButton(
            text = "撤销云端授权(立即生效)",
            onClick = { controller.revoke() }
        )
    }
}
```

### 3.3 PrivacyDashboardScreen(审计日志)

```kotlin
@Composable
fun PrivacyDashboardScreen(auditLog: CloudAuditLog) {
    val entries = remember { auditLog.entries() }
    
    LazyColumn {
        items(entries) { entry ->
            AuditLogRow(entry)
        }
    }
}

@Composable
fun AuditLogRow(entry: AuditEntry) {
    Row {
        Text(entry.timestamp.toString())  // 格式化时间
        Text(entry.action)
        Text(entry.dataType ?: "-")
        Text(if (entry.encrypted) "🔒 已加密" else "⚠️ 未加密")
        Text(entry.result)
    }
}
```

---

## 4. 集成清单(给 :feature:settings 实装者)

### 4.1 build.gradle.kts 添加

```kotlin
dependencies {
    implementation(project(":core:plugin"))  // ← 加这个
    // ... 其他依赖
}
```

### 4.2 Application 初始化

```kotlin
@HiltAndroidApp
class MuseApp : Application() {
    @Inject lateinit var controller: CloudSyncController  // 单例
    
    override fun onCreate() {
        super.onCreate()
        // 恢复用户配置(从 DataStore / EncryptedSharedPreferences)
        controller.restoreConfig(loadSavedConfig())
    }
}
```

### 4.3 Hilt Module

```kotlin
@Module
@InstallIn(SingletonComponent::class)
object CloudSyncModule {
    @Provides @Singleton
    fun provideCloudSyncController(auditLog: CloudAuditLog): CloudSyncController =
        CloudSyncController(CloudConfig.DEFAULT, auditLog)
    
    @Provides @Singleton
    fun provideAuditLog(@ApplicationContext ctx: Context): CloudAuditLog =
        CloudAuditLog(File(ctx.filesDir, "rsi_audit.jsonl"))
}
```

---

## 5. 已完成 vs 待完成

| 项 | 状态 | 文件 |
|----|------|------|
| CloudConfig | ✅ Sprint 27.10 | `cloud/CloudConfig.kt` |
| CloudSyncManager | ✅ Sprint 27.10 | `cloud/CloudSyncManager.kt` |
| CloudAuditLog | ✅ Sprint 27.10 | `cloud/CloudAuditLog.kt` |
| **CloudSyncController** | ✅ **Sprint 27.12** | `cloud/CloudSyncController.kt` |
| **StateFlow + 命令接口** | ✅ **Sprint 27.12** | 同上 |
| **UI 集成代码示例** | ✅ **Sprint 27.12** | 本文档 |
| 实际 Compose UI | 🟡 留待 :feature:settings | 本文档 §3 |

---

## 6. 测试覆盖

| 测试 | 状态 |
|------|------|
| Controller 16 个测试 | ✅ 16/16 PASS |
| CloudSyncUiState 计算属性 | ✅ activeUploadConsents |
| 颗粒化 toggle 独立 | ✅ 多个测试 |
| 撤销立即生效 | ✅ revoked flag |
| 审计日志记录 | ✅ enable_cloud / disable_cloud |
| StateFlow 反应性 | ✅ initial → updated |
| 错误清理 | ✅ clearError |
| 配置恢复 | ✅ restoreConfig |

---

## 文档修订记录

| 版本 | 日期 | 状态 | 作者 |
|------|------|------|------|
| v1.0 | 2026-09-16 | Controller 实装 + UI 集成设计 | MiniMax-M3 |
