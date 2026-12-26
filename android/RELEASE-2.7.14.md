# 伴侣 · Android 2.7.14-preview（57）

内部真机测试，未发布。与 iPhone 2.7.14（53）配套。

- 手动检查可在同一网络重新尝试暂时失败的入口。工作线程忙时在原超时范围内重试，继续排除明确拒绝的入口并遵守限流。
- 「首页 → AI 灵感」提供本机模拟的约会方案、餐饮与拍照建议、纪念日文案以及本机回忆统计。无需 Google Play，真实 AI 请求关闭。
- 「加入计划」允许先编辑。仅在本人保存后才会写入并按原设置同步。

## 离线体验

- 登录或注册页可点「离线体验 AI 灵感」。只用本机选项，不能读取手帐、查看回忆或保存计划。请勿为此退出已有账号。
- 首页九个主题各有六条内容。固定条件下连续看三组，两条一组。新增武汉、重庆等 12 个城市。可选 1、2 或 3 小时，查看结束时间和跨日日期，文案可复制。
- 本机构建无需 Google、云端 AI、登录请求或定位权限即可生成。已保存的计划沿用手帐原有同步规则。账号和同步服务仍需可用网络。
- 登录页体验可快速选择明天上午、下午或晚上。进入手帐后可选具体日期和时间。\n\n## 覆盖体验版

仅适用于支持 Android APK 的设备。先备份手帐，保留旧应用。体验版包名为 `app.betweenus.diary.polishpreview`，versionCode 为 57，最低 API 26，目标 API 36。未签名 APK 必须由原体验版证书对应的私钥签名。核对证书和包名后，只在系统提示更新已有应用时继续。不要卸载或清空数据。

## English

Unreleased device test paired with iPhone build 53. Sign the unsigned preview with the original preview key. Check the package, signing certificate and retained records before testing reconnection and offline ideas.
\nTry local ideas from the welcome screen without opening a diary. Six ideas per topic. Choose a duration, check the end time and copy greetings from Home. No real AI provider is enabled.\n