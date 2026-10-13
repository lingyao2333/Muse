# 真机测试(已并入测试指南)

> **本文已于 2026-10-13 并入 [`TESTING-GUIDE.md`](TESTING-GUIDE.md)。**
>
> 原文档面向"真机独占"的场景,但随后端侧多模态链路的验证主要落在模拟器上,
> 而真机与模拟器共用同一套 fixture、同一批已知坑。拆成两份文档会导致
> 同一件事在两处各写一遍、然后慢慢漂移,所以合并成一份。
>
> 内容对照:
> | 原章节 | 现在在哪 |
> |---|---|
> | 环境配置(设备/宿主/依赖) | [TESTING-GUIDE.md §1](TESTING-GUIDE.md) |
> | 打包与安装 | [TESTING-GUIDE.md §2](TESTING-GUIDE.md) |
> | 自动化测试流程 | [TESTING-GUIDE.md §3](TESTING-GUIDE.md) |
> | 手工功能冒烟 | [TESTING-GUIDE.md §4](TESTING-GUIDE.md) |
> | 基座 AAR 变更流程 | [TESTING-GUIDE.md §5](TESTING-GUIDE.md) |
> | 已知问题与坑 | [TESTING-GUIDE.md §6](TESTING-GUIDE.md)(已扩充到 20 条) |
> | 命令速查 | [TESTING-GUIDE.md §7](TESTING-GUIDE.md) |
>
> 图片 / 语音专项见 [`MULTIMODAL-TESTING.md`](MULTIMODAL-TESTING.md)。