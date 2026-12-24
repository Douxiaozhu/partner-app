# 伴侣 · Android 2.7.21-preview（64）

内部真机测试，未发布。配套版本为 iPhone 60 与 Android 体验版 64。

## AI 聊天

美国私人内测包仅限获准的成年开发人员本人使用。沿用原账号登录，打开「首页 → AI 灵感 → AI 聊天」。看到「Gemini 私人内测」后，可试问“为什么天空是蓝色的？”，接着问“用一个小朋友能听懂的比喻解释一下”。不需要先选话题或逐条确认。首次联网发送时绑定，和上一版共用原邀请与期限。每个平台限一台，请勿转发。

点发送后，问题正文及最近两条成功发送的普通问题会经测试 Worker 发给 Google。每条限 600 个 UTF-16 单元、单行。Google 可能保存或人工审核问答。禁止输入个人、机密、敏感或医疗咨询内容。规则只能发现部分风险，不能自动匿名化。点「切换话题」让下一条问题不带旧问题。

本机草稿与联网提问分开保存到退出页面为止。手帐只能在本机处理，私聊不会接入问答。切换本机模式、清空或退出会重置后续问题的上下文。断网时可使用原有九类本机回复。详见 [Cloudflare 内测配置](../server/ai/FREE.md)。

## 覆盖测试

适用于支持 APK 的 Android 8 及以上设备，无需 Google Play。包名 `app.betweenus.diary.polishpreview`，versionCode 64。保留旧应用并备份手帐，在原打包 Mac 用原体验版密钥签名，系统提示更新已有应用时再安装。 若出现新图标、签名冲突或卸载要求，请先停下。核对原账号、绑定和数据后再测试同步。

## English

Unreleased US adult developer test. General questions and up to two prior questions go to Google through the test Worker when you tap Send. Do not enter personal, sensitive or confidential data. Records and private chats remain outside the feature. Use the original signing identity and keep the package private.
