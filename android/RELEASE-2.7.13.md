# 伴侣 · Android 2.7.13-preview（56）

内部真机测试，未发布。与 iPhone 2.7.13（52）配套。

- 手动检查可在同一网络重新尝试暂时失败的入口。工作线程忙时在原超时范围内重试，继续排除明确拒绝的入口并遵守限流。
- 「首页 → AI 灵感」提供本机模拟的约会方案、餐饮与拍照建议、纪念日文案以及本机回忆统计。无需 Google Play，真实 AI 请求关闭。
- 「加入计划」允许先编辑。仅在本人保存后才会写入并按原设置同步。

## 覆盖体验版

仅适用于支持 Android APK 的设备。先备份手帐，保留旧应用。体验版包名为 `app.betweenus.diary.polishpreview`，versionCode 为 56，最低 API 26，目标 API 36。未签名 APK 必须由原体验版证书对应的私钥签名。核对证书和包名后，只在系统提示更新已有应用时继续。不要卸载或清空数据。

## English

Unreleased device test paired with iPhone build 52. Sign the unsigned preview with the original preview key. Check the package, signing certificate and retained records before testing reconnection and offline ideas.
