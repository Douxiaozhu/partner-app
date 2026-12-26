# 伴侣 · iPhone 2.7.15（54）

内部真机测试，未发布。与 Android 2.7.15-preview（58）配套。

## 经期追踪

- 从首页打开，横向轻扫切换日期，轻点选中的圆圈记录或取消经期。右上角月历可一次补记多天，点「完成」保存。
- 可选流量、点滴出血、十种症状与妊娠测试结果。摘要显示历史及下次开始的大致范围。预测可以在「选项」中关闭。
- 记录按账号单独保存在这台设备。文件启用完整保护，目录排除系统备份。无伴侣共享、手帐备份、健康 App 或模型接口。清空、删除账号或卸载可能使这些数据永久丢失。
- [本机估算与测试方法](https://github.com/Douxiaozhu/partner-app/blob/codex/reconnect-ai-device-test/docs/testing/cycle-tracking.md)。估算仅供参考，不能用于避孕或诊断。

## 覆盖原应用

先备份手帐并另存恢复密钥。使用原 Team 和 Bundle ID，默认标识为 `app.betweenus.offlinediary`。在 Xcode 核对 BetweenUs 目标、原 iPhone、版本 2.7.15（54）。保留旧应用。如提示另装、卸载或签名冲突，请停下核对。先检查原账号、绑定与旧记录，再用虚构数据测试。重连修复与离线 AI 灵感保留，真实模型关闭。

## English

Unreleased iPhone test paired with Android build 58. Use the original signing team and app identifier. Home → Cycle Tracking stores personal entries on this device only. No HealthKit, sharing, diary backups or model requests. Estimates are optional and cannot be used for contraception or diagnosis.
