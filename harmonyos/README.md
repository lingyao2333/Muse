# HarmonyOS 端 - Muse

纯 HarmonyOS 原生实现。**不使用 Flutter / React Native / ArkTS-Web / 任何跨平台框架**。

## 技术栈

- 语言：ArkTS（主） / C/C++（高性能 / 推理桥接）
- UI：ArkUI（声明式）
- 应用模型：Stage 模型（推荐） / FA 模型
- 最低支持：HarmonyOS NEXT (API 12) 优先，兼容 API 9+（视设备分布而定）
- 架构：MVVM + Ability 切片
- 异步：Promise / async-await / TaskPool
- 本地推理：MindSpore Lite / 端侧大模型推理框架 / NNRt
- 加密：HUKS（HarmonyOS Universal KeyStore） + Crypto Architecture Kit
- 持久化：RelationalStore（加密 RDB）

## 目录骨架（待填）

```
harmonyos/
├── AppScope/                # 应用级配置：app.json5、package.json5
├── entry/                   # 主 Entry Ability
│   └── src/main/
│       ├── ets/             # ArkTS 源码
│       ├── resources/       # 资源
│       └── module.json5
├── core/                    # 核心库：人格、加密、记忆
├── features/
│   ├── chat/                # 对话
│   ├── persona/             # 人格管理
│   └── settings/            # 设置
├── oh-package.json5         # 三方依赖
├── oh-package-lock.json5
├── build-profile.json5
├── hvigorfile.ts
└── obfuscation-rules.txt
```

## 平台集成（HarmonyOS 原生能力）

- 分布式软总线（跨设备流转）
- 原子化服务（元服务 / Service Widget）
- 统一偏好设置（Preferences）
- 分布式数据管理（RelationalStore / KV-Store）
- 端侧 AI 框架（MindSpore Lite / 端侧大模型）
- 安全单元（Secure Element / HUKS）
- 端云识别（PetalAI / 华为账号可选接入，**默认关闭**）

## 隐私

- 密钥、模型权重仅存 HUKS，**不出设备**
- `private` 人格数据加密落盘
- 不调用任何华为分析/广告 SDK；端云能力默认关闭
- 隐私标签（Privacy Statement）在 `AppScope/app.json5` 严格按"最小必要"声明

## 构建与运行

> 待 `developer` rein 根据选定栈填入具体命令（DevEco Studio 版本、hvigorw 命令、模拟器等）。
