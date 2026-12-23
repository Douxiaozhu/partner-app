# 伴侣 · Android 2.7.12-preview（55）

开发版 · [构建与原签名升级](README.md) · [配套 iPhone 2.7.12（51）](../ios/RELEASE-2.7.12.md)

## 本版要点

- 登录或重连时使用系统 DNS。首选线路响应慢时，约 2 秒后开始检查备用线路。并行检查仅使用匿名 HTTPS 请求。同一服务同时发起的自动检查会合并。
- 修复关闭部分弹窗后共同手帐停止同步的问题。前台遇到短暂断网后约 6 秒重试，连续失败时逐步延长等待。切换网络仍遵守服务器限流。
- 等待连接期间若切换账号或撤销共享授权，发送前会再次核对状态。匿名探测遭拒不会使当前账号退出。

用虚构记录验证离线保存、重连补传和重复消息。所有入口同时不可用时仍需等待网络恢复。实际覆盖安装与跨设备收发需真机验证。

## English

Development build 55 pairs with iPhone build 51. Android uses system DNS and shares anonymous HTTPS checks across concurrent requests. Foreground journal sync resumes after a dismissed dialog or a brief outage. Before sending a queued change, the app checks that the account and sharing permission are still valid.

Verify upgrades with the original package name and signing certificate. Test offline edits and message delivery on both phones.
