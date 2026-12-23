# 伴侣 · iPhone 2.7.13（52）

内部真机测试，未发布。与华为「伴侣·体验」2.7.13-preview（56）配套。

- 线路过期后，在账号、会话和手帐请求之前重新做匿名健康检查。手动诊断复用检查结果，并遵守服务端限流。
- 在「首页 → AI 灵感」离线生成约会、餐饮或拍照建议，试用五种语言的纪念日文案。回忆按本机约会日期统计。模型与 AI 网络入口均关闭。
- 「加入计划」只打开草稿。取消后检查没有新增记录，保存后使用原有同步设置。

## 覆盖原应用

先导出备份并单独保管恢复密钥。使用上次安装时的 Team 和 Bundle ID，默认标识为 `app.betweenus.offlinediary`。在 Xcode 里核对 BetweenUs 目标、原 iPhone 和版本 2.7.13（52）。不使用 .synctest，不删除旧应用。升级后先核对旧记录和绑定，再用虚构内容测试断网编辑、恢复连接与双向收发。

## English

Unreleased device test paired with Android build 56. Keep the original team and bundle ID. Check account and data retention before testing reconnect recovery and offline AI ideas.
