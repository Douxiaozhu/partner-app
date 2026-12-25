# 伴侣 · Android 2.7.23-preview（66）

华为设备须支持 APK 安装。请用原签名库为未签名 APK 签名，包名保持 `app.betweenus.diary.polishpreview`。升级前导出备份，出现签名冲突时保留现有应用。

**内部开发测试，未发布。** 配套 iPhone 62 和 Android 体验版 66。

## 聊天与共享

在私有内测包点首页「AI 聊天」或登录页「Gemini 在线聊天」，直接发送一般问题。点加号选择一张非私人测试图，点右上角头像查看数据说明，向左滑动可继续或删除本机对话。手机只请求 Cloudflare，由独立 Worker 调用 Gemini。新版通道不按 IP 地区筛选，无需登录、邀请码、绑定设备或逐条确认。仅供符合[使用条款](https://ai.google.dev/gemini-api/terms)和[地区要求](https://ai.google.dev/gemini-api/docs/available-regions)的成年开发者内测。免费服务可能人工审核，禁止发送个人、机密或敏感内容。详见[内测设置](../server/ai/FREE.md)。

图片仅随当前问题发送，应用在本机重新编码并清理元数据。每个账号和访客分开保留最近 20 段对话，每段最多 24 轮，不保存图片。切换对话时只带该对话最近两条成功提问，不带历史回复或图片。公开源码默认关闭联网。

点选日期记录经期，也可在月历补记多天。默认只存本机。记录者可在「伴侣共享」开启与当前伴侣的加密共享。对方只读查看所有历史与后续日期、预测、流量、症状、妊娠测试、周期因素和绝经阶段。双方独立选择，换绑需重新开启。记录不进手帐备份或 AI，卸载可能丢失。详见[双端测试说明](../docs/testing/cycle-tracking.md)。

## Languages

- 简体中文　内测聊天支持图片、头像和本机历史。当前伴侣经本人开启后可以只读查看完整经期记录。
- 繁體中文　內測聊天支援圖片、頭像和本機記錄。開啟共享後，目前伴侶可唯讀查看所有經期資料。
- English　Private chat adds image questions, a profile button and local history. Cycle tracking supports optional, read-only sharing with the current partner.
- 日本語　非公開チャットに画像入力、プロフィール、端末履歴を追加しました。周期記録は現在のパートナーに閲覧専用で共有できます。
- 한국어　비공개 채팅에 이미지, 프로필, 기기 기록을 추가했어요. 선택하면 현재 파트너에게 생리 기록을 읽기 전용으로 공유합니다.
