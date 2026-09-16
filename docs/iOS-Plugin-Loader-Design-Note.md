# iOS Plugin Loader 设计记录(Sprint 27.5 - Deferred)

> **状态**:🟡 **Deferred**(暂不实装,Sprint 27.5 跳过)
> **日期**:2026-09-15
> **理由**:iOS 端 RSI 通过 §12 iOS 方案 已能完整工作(数据/模型/规则 100% 可热替换),Plugin Loader 在 iOS 上是辅助场景(主要数据已通过 OTA 模型更新走通)。当 Muse iOS 客户端启动且需要动态加载 SDK framework 时再实装。
>
> **优先级**:P2(非阻塞)
> **依赖**:Muse iOS 客户端启动

---

## 1. 为什么可以暂缓

iOS 上 RSI 的核心机制**不需要** Plugin Loader:
- **数据层**:JSON / CoreML .mlmodelc / WASM 规则 — 通过 OTA 直接写入 Application Support,绕过 Plugin Loader
- **代码层**:framework 静态打包进 app,跟 app 一起发版,不走 Plugin Loader
- **能力路由**:iOS app 启动时直接 dlopen embedded framework,选择当前激活的版本(由 active.json 配置决定)

**只有需要"运行时切换多个 framework 版本"**的场景才需要 Plugin Loader。当前 Muse iOS 优先级里没有这个需求。

---

## 2. 何时需要实装

触发条件(任一):
- [ ] Muse iOS 客户端启动
- [ ] 需要在 iOS 上做本地 RSI 训练(目前不需要,因为 Muse M3 走云端推理)
- [ ] 需要在 iOS 上支持多 framework 版本切换(目前只需要 1 个 embedded framework)

---

## 3. 未来实现路径(参考)

详细的 iOS 实现方案已在 [Plugin-SPI-Architecture.md §12](../Plugin-SPI-Architecture.md) 完整记录。要点:

### 3.1 App bundle 结构

```
Muse.app/
├─ Muse                         # 主可执行
├─ Frameworks/                  # embedded frameworks 目录
│   ├─ GrandSource_v45_27.framework/
│   ├─ GrandSource_v45_30.framework/    # 当前默认
│   └─ GrandSource_v45_31.framework/    # 占位,下次发版替换
├─ plugins-config/              # 首次启动时创建
│   ├─ active.json              # 当前激活版本配置
│   └─ v45_30/                   # 数据层(可 OTA 替换)
│       ├─ promoter_v1.24.json
│       ├─ l1_v1.25.mlmodelc
│       └─ rules_v1.24.wasm
```

### 3.2 iOS 端 Plugin Loader 关键代码骨架

```swift
final class IOSPluginLoader {
    func activate(_ manifest: PluginManifest) throws -> MusePlugin {
        // 1) 找匹配的 embedded framework
        let frameworks = availableFrameworks()
        guard let fwURL = frameworks[manifest.version] else {
            throw PluginError.versionNotInBundle
        }
        
        // 2) dlopen(intra-bundle,App Store 合规)
        let handle = dlopen(fwURL.path, RTLD_NOW)
        guard handle != nil else {
            throw PluginError.dlopenFailed(String(cString: dlerror()))
        }
        
        // 3) 查 entry symbol
        guard let sym = dlsym(handle, "muse_plugin_entry") else {
            throw PluginError.entrySymbolMissing
        }
        
        // 4) 调 entry,获取 opaque pointer
        typealias EntryFn = @convention(c) () -> UnsafeMutableRawPointer
        let entry = unsafeBitCast(sym, to: EntryFn.self)
        let opaque = entry()
        
        // 5) C-ABI 桥接(Sprint 27.7+ 实装)
        return SwiftCBridgePlugin(opaque: opaque, manifest: manifest)
    }
}
```

### 3.3 关键技术点

| 项 | 方案 |
|----|------|
| dlopen 限制 | App Store 允许 dlopen **bundle 内** embedded framework,禁止 dlopen **bundle 外** .dylib |
| framework 选择 | `Bundle.main.privateFrameworksURL` 扫描 + active.json 配置 |
| C-ABI 符号 | `dlsym(handle, "muse_plugin_entry")` 查找 |
| 数据层 OTA | `Application Support/plugins-config/v<version>/` atomic write |
| 签名验证 | CryptoKit Ed25519(已在 Sprint 27.2 Kotlin 侧实现,iOS 端复用) |
| 沙箱测试 | GCD concurrent queue + 内存限制(Android 用 bubblewrap,Linux 用 sandbox-exec,iOS 用此) |

---

## 4. 与 Sprint 27 的关系

| Sprint | iOS 关系 |
|--------|---------|
| 27.1-27.4 | 不涉及 iOS(Sprint 27.5 才涉及)|
| **27.5** | **本记录 — deferred** |
| 27.6 Sandbox Test 框架 | iOS 实装在 27.5 内 |
| 27.7 Plugin Manager | iOS 实装在 27.7 内(Plugin SPI 跨平台统一)|
| 27.8-27.10 | iOS 端 RSI 数据层热替换已在 §12 实装 |

---

## 5. 触发实装的决策点

当出现以下任一情况,启动 Sprint 27.5 实装:

1. **Muse iOS 客户端 MVP 完成** — iOS dev 团队到位
2. **Plugin SPI 跨 iOS/Android 对称要求** — 团队决定 iOS 也走 Capability 间接调用
3. **RSI L1 v2 需要 iOS 端 Operator** — RSI 进化的 operator 部分下沉到 mobile

---

## 文档修订记录

| 版本 | 日期 | 状态 | 作者 |
|------|------|------|------|
| v1.0 | 2026-09-15 | Deferred | MiniMax-M3 |

