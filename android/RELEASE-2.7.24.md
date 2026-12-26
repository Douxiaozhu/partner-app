# 伴侣 · Android 2.7.24-preview（67）

华为设备须支持 APK 安装。请用原签名库为未签名 APK 签名，包名保持 `app.betweenus.diary.polishpreview`。升级前导出备份，出现签名冲突时保留现有应用。

**内部开发测试，未发布。** 配套 iPhone 63 和 Android 体验版 67。

## Gemini 连接检查和弱网优化

**简体中文**　聊天增加匿名连接检查。弱网下延长等待时间，缩小上传图片，区分网络故障和服务端错误。 点聊天页顶部「Gemini → 检查 AI 连接」，也可以在发送失败后点「检查 AI 连接」。这里只测手机到 Cloudflare 的连接和耗时，不传问题或图片，不调用 Gemini，也不占模型额度。连接成功仍需满足 Gemini 的地区、服务和配额要求。失败的消息由你决定是否重发。

**繁體中文**　聊天新增匿名連線檢查。網路較慢時延長等待時間，縮小上傳圖片，分別提示網路與伺服器錯誤。 點聊天頁頂端「Gemini → 檢查 AI 連線」，也可以在傳送失敗後檢查。只測量手機連到 Cloudflare 的時間，不傳送問題或圖片，也不會呼叫 Gemini 或使用模型額度。連線成功仍須符合 Gemini 的地區、服務及配額要求。失敗的訊息由你決定是否重送。

**English**　Chat adds an anonymous connection check, more time on slow networks, smaller uploads and separate network and server errors. Tap **Gemini → Check AI connection** at the top of chat or run the check after a failed send. It measures the time to reach Cloudflare without sending questions or images, contacting Gemini or using model quota. A successful check does not establish Gemini availability, regional eligibility or remaining quota. You choose whether to retry.

**日本語**　チャットに匿名の接続確認を追加しました。低速回線の待ち時間を延長し、送信画像を小さくして、通信とサーバーのエラーを区別します。 チャット上部の「Gemini → AI の接続を確認」をタップします。送信に失敗したときも確認できます。端末から Cloudflare までの応答時間だけを測定し、質問や画像の送信、Gemini の呼び出し、モデルの割り当ての消費はありません。接続後も Gemini の地域条件や利用上限が適用されます。再送は手動です。

**한국어**　채팅에 익명 연결 확인 기능을 추가했어요. 느린 네트워크에서 대기 시간을 늘리고 이미지 크기를 줄였어요. 네트워크 오류와 서버 오류를 구분해 안내해요. 채팅 상단의 ‘Gemini → AI 연결 확인’을 누르세요. 전송에 실패한 경우에도 확인할 수 있어요. 기기에서 Cloudflare까지의 응답 시간만 측정해요. 질문이나 이미지를 보내지 않고 Gemini를 호출하거나 모델 할당량을 쓰지 않아요. 연결에 성공해도 Gemini의 서비스 지역과 사용 한도는 그대로 적용돼요. 다시 보낼지는 직접 결정할 수 있어요.

## 复测步骤

1. 在私有内测包打开「AI 聊天」，先检查连接。记录页面提示或毫秒数即可。无需提供密钥、账号和截图。
2. 在无网络环境下检查提示，恢复后点「重新检查」。失败时检查原页面的草稿和图片，确认没有自动重发。
3. 仅限实际位于[支持地区](https://ai.google.dev/gemini-api/docs/available-regions)且符合[服务条款](https://ai.google.dev/gemini-api/terms)的成年开发者测试联网问答。只用通用问题或一张公开测试图，不传私人记录、人物照片、健康或身份信息。
4. 单张 JPEG 最多 160 KiB。问答在手机上最多等待 45 秒，超时不代表服务端没有收到请求，重发可能再次占用配额。

公开源码默认关闭联网聊天。详见[内测配置与故障排查](../server/ai/FREE.md#link-check)。本版沿用原测试服务，不更改登录、双人同步、备份和签名。
