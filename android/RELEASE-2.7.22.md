# 伴侣 · Android 2.7.22-preview（65）

华为设备须支持 APK 安装。请用原签名库为未签名 APK 签名，包名保持 `app.betweenus.diary.polishpreview`。升级前导出备份，出现签名冲突时保留现有应用。

**内部开发测试，未发布。** 配套 iPhone 61 和 Android 体验版 65。

## Gemini 在线聊天

1. 在注册或登录页点「Gemini 在线聊天」。已有账号可从「首页 → AI 灵感 → AI 聊天」进入。无需登录、邀请码或设备绑定，首次发送也只请求一次。
2. 试问「为什么彩虹是弧形的？」或直接输入其他一般问题。支持多行，每条最多 1200 个 UTF-16 单元。可追问「能用更简单的话解释吗？」。模型看到当前及最近两条成功发送的提问，不会看到之前的回复。
3. 在手帐内的聊天页点「切换话题」可清除后续追问的上下文。关闭页面会清空本轮问答。断网后可手动重试，或在手帐内切换本机回复。免费配额由所有设备共享，限额或超时不会自动重发。

仅限实际身处美国或日本、年满 18 岁的开发人员内测。手机通过 HTTPS 连接自有 Cloudflare Worker，由 Worker 调用 Gemini。Google 可能保留或人工审核问答。请勿输入个人、机密或敏感资料。手帐、私聊、经期记录和本机草稿不会加入请求。应用会拦截部分隐私特征和链接，无法识别全部私人信息。

**请勿转发私人包。** 内部构建使用可撤销的共享标识，没有逐台设备限制。拿到该标识的人也可能使用免费额度。[服务端与停用说明](../server/ai/FREE.md)

## 其他语言

**繁體中文**　內部測試版可從註冊或登入頁直接開啟「Gemini 線上聊天」，也可前往「首頁 → AI 靈感 → AI 聊天」。限實際在美國或日本的成年開發人員，無須登入、邀請碼、裝置綁定或逐次確認。Cloudflare 會將本次提問和最近兩則成功送出的問題交給 Gemini。請勿輸入個人、機密或敏感資訊。手帳、私聊和本機草稿不會加入提問。點「切換話題」即可重置上下文。兩端共用免費專案額度。

**English**　Adult developers testing the private build in the US or Japan can open Gemini chat from sign-up, sign-in or Home → AI ideas → AI Chat. Type a general question and tap Send. No account, invitation, device registration or confirmation is needed. Cloudflare sends the current question and up to two previous successful questions to Gemini. Keep personal, confidential and sensitive information out of this chat. Journals, private messages and local drafts stay separate. Switch topics to reset context. Both phones share the free project quota.

**日本語**　米国または日本にいる成人開発者向けの内部テスト版では、登録・ログイン画面またはホームの「AI アイデア」から Gemini チャットを開けます。ログインや招待、端末登録、送信前の確認は不要です。送信すると Cloudflare 経由で今回の質問と直近の送信成功分 2 件までが Gemini に渡ります。個人情報や機密情報は入力しないでください。手帳、個人間のチャット、端末内の下書きは別に扱います。話題の切り替えで文脈をリセットできます。無料枠は両端末で共有します。

**한국어**　미국이나 일본에 있는 성인 개발자를 위한 내부 테스트 버전이에요. 가입 또는 로그인 화면에서 Gemini 채팅을 열거나 홈의 AI 아이디어에서 시작하세요. 로그인, 초대, 기기 등록이나 매번 확인할 필요 없이 바로 보낼 수 있어요. Cloudflare가 이번 질문과 최근 전송에 성공한 질문 최대 두 개를 Gemini에 전달해요. 개인 정보, 기밀 또는 민감한 정보는 입력하지 마세요. 일기, 개인 대화, 기기 내 초안은 분리돼요. 주제를 바꾸면 맥락이 초기화돼요. 두 기기가 무료 프로젝트 할당량을 공유해요.
