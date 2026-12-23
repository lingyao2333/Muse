# Muse 发布保留项清单(RELEASE-CHECKLIST)

> 2026-10-05 建立，2026-10-13 更新。当前状态:**可打包、可测试、可内部验证**;本文列出对外发布给最终用户前必须处理或如实标注的保留项。
> 基线:Muse `aeea84f`(Sprint 60)/ GrandSource `29f0fa5`(高危修复包)/ AAR `v45.33.0` sha `054983b6…dc73`。
> 三层测试基线(2026-10-13 实测):全仓 JVM 单测 **560** 个全绿 + 根级 instrumented **110** 用例全绿 + UI 冒烟闭环(注册→助记词→chat→回复)。
> 测试环境与 fixture 准备见 [TESTING-GUIDE.md](TESTING-GUIDE.md);:core:llama / :core:local 依赖 GGUF fixture,缺失时报"缺少 fixture"而非"用例通过"。

## A. 发布阻塞项(不改不能发)

- [x] ~~**A1. MuseCloud 服务地址**~~ → 2026-12-23 已改为 `-PmuseCloudBaseUrl` 可配置:debug 默认 `http://localhost:8443/`,release 默认 `https://115.191.42.13/`;版本号支持 `-PmuseVersionCode` / `-PmuseVersionName`。**发布前仍需 owner 确认正式地址与版本号并重新打包**。
- [ ] **A2. 签名**:~~未配置正式签名~~ → 已配好生产 keystore(Sprint 39/40,`android/keystore.properties` + `muse-release-production.jks`,CN=Muse Release,SHA-256 `c8e3366e…0f9f`)。2026-10-22 实测 release APK 签名有效(v2 方案),R8 混淆跑通。上渠道前仍需复核 `minifyEnabled` 混淆规则。
- [ ] **A3. 合规**:中国境内发布需备案/软著/等保(见 2026-09-20 融资调研结论:不公开仓库,主动避免监管视野)。
- [x] ~~A4. release 首启崩溃~~ → 2026-10-22 实测发现并修复:`AndroidKeystoreKeyWrapper.generateMasterKey()` 构造了 `KeyGenParameterSpec` 却从未 `keyGen.init(builder.build())`,release 包(非 debuggable → 走 Keystore 分支)首次启动必抛 `IllegalStateException: Not initialized`。**debug+emulator 走 `SoftwareFallbackKeyWrapper` 所以从未暴露,真机 release 是唯一暴露路径**。修复后重建 → 装 → 启动正常。

## B. 功能保留项(可发布但需修复或如实标注)

- [x] ~~**B1. 插件验签 pin 公钥全零**~~ → 2026-12-23 已生成正式 ed25519 密钥对并 pin 公钥(`17b223eb…823e`);私钥在 gitignored `secrets/plugin-signing-ed25519.key`;签名工具 `android/scripts/PluginSigning.java`。
- [ ] **B2. 联系人分析器全占位**(`feature/contact`):doubao/wenxin/openai `available()=false`,仅"手动填写"可用。**2026-12-23 owner 决定暂不使用云端模型**,云端实现已回退,对外话术:联系人分析为手动模式;MLKit 估龄 TODO。
- [ ] **B3. 无模型且无云端时的兜底体验**:聊天回落基座 `AgentRun` echo 占位(用户可见"占位服务回答"横幅)。根治 = GAP-6(基座 `AgentRunWithTools` 真 provider)或引导用户完成模型导入/云端配置。横幅文案已如实,可带此状态发布。
- [x] ~~**B4. RSI 建议无消费入口**~~ → 2026-12-23 已补审阅屏(`RsiSuggestionsScreen` + 设置页「查看建议」入口 + 接受/刷新);基座建议数据源是否恒空需真机核实。
- [x] ~~**B5. 推理路由硬编码 3 规则**~~ → 2026-12-23 `InferenceRouter.decide()` 已改接基座 `DualModelDecide`(`DualModelDecider`),异常回落本地规则;发布前需做一次真机/模拟器回归(ChatML、水印、PRIVATE 强制离线)。

## C. 已在 2026-10-05 修复(存档备查)

- [x] ~~isOffline 硬编码 false~~ → `ConnectivityNetworkStatusMonitor`(core/inference,Hilt 绑定,4 单测);断网强制 OFFLINE 规则恢复生效
- [x] ~~鸿元黄金面文档漂移~~ → README/AGENTS 41→81、CONSTRAINTS 78→81(基座 `eb16f2c`);基座 README 新增交付边界章节

## D. 发布前回归清单(每次发版跑一遍)

1. `./gradlew testDebugUnitTest` — 全仓 JVM 单测
2. 准备 fixture(见 [TESTING-GUIDE.md §1.3](TESTING-GUIDE.md))，然后 `./gradlew connectedDebugAndroidTest` — 全模块 instrumented(基线 110 用例)
3. 模拟器 UI 冒烟:注册→助记词→chat 发消息→回复+徽标(账号 `muse.smoke@test.local` 已就位于 AVD `muse_test_34`)
3.1 徽标与横幅一致性:徽标显示 `qwen35-0.8b · 本地` 时不得同时出现"未检测到可用本地模型"横幅(两者矛盾 = `MuseLocalProvider` 被重复注入)
3.2 图片链路:附件→相册→选图→发送,气泡内应渲染真实缩略图,回复应对图片内容作出具体描述
3.3 语音链路(需**真机**，模拟器无真实麦克风输入):录音→发送→logcat 确认 `ASR 换出=... 恢复=true`
4. PRIVATE 档验证:开启 PRIVATE 人格后发消息,确认 `HongyuanRemoteProvider.complete` 第一行拦截(数据不出设备)
   > ⚠️ 实测(2026-10-13):开了 muse-cloud 同步后**切不到 PRIVATE 人格** —— 确认弹窗自己就写着
   > "⚠️ PRIVATE 强制本地禁云,数据不出设备;需先关闭 muse-cloud 同步",点"确认切换"后
   > "当前激活"仍停在原人格。按这条做回归前先关掉云同步,否则会误判成"PRIVATE 坏了"。
5. 断网验证:关闭模拟器网络(FVD Extended Control → Cellular off),确认消息仍可走本地档(OFFLINE 槽位)
6. `checkAarIntegrity` / `checkJnaContractAlign` 随构建自动执行,绿为准
