# 伴侣 · iPhone 2.7.12（51）

开发版 · [构建与原身份升级](README.md) · [配套 Android 2.7.12-preview（55）](../android/RELEASE-2.7.12.md)

## 本版要点

- 首次登录和换网后使用系统 DNS 检查连接。首选线路响应慢时，约 2.5 秒后开始匿名检查备用线路。选定线路后再发送账号请求。
- 在 Wi-Fi 和蜂窝网络间切换时重新选择线路。旧连接迟到的响应不会覆盖新选择。应用分别提示域名解析失败与连接超时。
- 前台共同手帐在短暂断网后约 6 秒重试，连续失败时逐步延长等待。服务器限流期间保留等待时间。

建议在两部手机上验证切网后的自动同步、照片查看和语音播放。所有入口同时不可用时仍需等待网络恢复。模拟器构建与离线测试无法确认真机覆盖或蜂窝网络表现。

## English

Development build 51 pairs with Android build 55. Anonymous HTTPS checks use system DNS and start a fallback check when the preferred route stalls. After a network switch, stale responses cannot override the new route. Foreground journal sync retries after a brief outage and honors server rate limits.

Keep the original Team and Bundle Identifier for upgrades. Verify automatic sync, photos and voice messages on both phones.
