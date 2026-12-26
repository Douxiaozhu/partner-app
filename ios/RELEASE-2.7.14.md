# 伴侣 · iPhone 2.7.14（53）

内部真机测试，未发布。与华为「伴侣·体验」2.7.14-preview（57）配套。

- 线路过期后，在账号、会话和手帐请求之前重新做匿名健康检查。手动诊断复用检查结果，并遵守服务端限流。
- 在「首页 → AI 灵感」离线生成约会、餐饮或拍照建议，试用五种语言的纪念日文案。回忆按本机约会日期统计。模型与 AI 网络入口均关闭。
- 「加入计划」只打开草稿。取消后检查没有新增记录，保存后使用原有同步设置。

## 离线体验

- 登录或注册页可点「离线体验 AI 灵感」。只用本机选项，不能读取手帐、查看回忆或保存计划。请勿为此退出已有账号。
- 首页九个主题各有六条内容。固定条件下连续看三组，两条一组。新增武汉、重庆等 12 个城市。可选 1、2 或 3 小时，查看结束时间和跨日日期，文案可复制。
- 本机构建无需 Google、云端 AI、登录请求或定位权限即可生成。已保存的计划沿用手帐原有同步规则。账号和同步服务仍需可用网络。
\n## 覆盖原应用

先导出备份并单独保管恢复密钥。使用上次安装时的 Team 和 Bundle ID，默认标识为 `app.betweenus.offlinediary`。在 Xcode 里核对 BetweenUs 目标、原 iPhone 和版本 2.7.14（53）。不使用 .synctest，不删除旧应用。升级后先核对旧记录和绑定，再用虚构内容测试断网编辑、恢复连接与双向收发。

## English

Unreleased device test paired with Android build 57. Keep the original team and bundle ID. Check account and data retention before testing reconnect recovery and offline AI ideas.
\nTry local ideas from the welcome screen without opening a diary. Six ideas per topic. Choose a duration, check the end time and copy greetings from Home. No real AI provider is enabled.\n