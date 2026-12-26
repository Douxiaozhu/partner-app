# <img src="ios/BetweenUs/Assets.xcassets/AppIcon.appiconset/AppIcon.png" width="46" alt=""> 伴侣 · Partner

**两个人，一本手帐。** 在 iPhone 和 Android 上一起计划下一次见面，把去过的地方、拍下的照片和那天的故事留在一起。

[简体中文](#简体中文)　[繁體中文](#繁體中文)　[English](#english)　[日本語](#日本語)　[한국어](#한국어)

[公开预览版 2.7.12](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview) · [历代版本与源码](docs/versions/README.md) · [更新记录](CHANGELOG.md) · [构建与测试](CONTRIBUTING.md) · [反馈问题](https://github.com/Douxiaozhu/partner-app/issues/new/choose)

| 想去 | 见面 | 回忆 |
| --- | --- | --- |
| 收藏喜欢的餐厅，选一天把它加入约会计划。 | 在聊天里约好地点，见面后一起记下照片和开销。 | 从日历或足迹找回那一天，也能翻看两个人的相册。 |

配对后，双方同意共享的手帐会自动双向同步。礼物开销、礼物备注和专属照片始终留在共同账本之外。

> **先选对版本**　[2.7.12](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview) 提供公开的 Xcode 工程和 Android 未签名体验包。本分支的 [2.7.25](docs/versions/README.md#qa) 是未发布的测试源码，包含重连修复、AI 图片问答、本机对话历史和可选的双人经期共享。公开源码默认关闭真实模型，未附私人授权。

| 聊天首页 | 双人对话 | 共同相册 |
| :---: | :---: | :---: |
| <img src="docs/screenshots/ios-2.6.8/hub.jpg" width="224" alt="聊天首页的双人对话与相册入口"> | <img src="docs/screenshots/ios-2.6.8/chat.jpg" width="224" alt="使用虚构内容展示的双人对话"> | <img src="docs/screenshots/ios-2.6.8/album.jpg" width="224" alt="六张示例图片组成的相册"> |

[演示截图](docs/screenshots/ios-2.6.8/README.md)来自 iPhone 2.6.8 模拟器，使用虚构数据。

## 简体中文

[查看所有版本和构建号](docs/versions/README.md) · [双机验收](docs/testing/paired-acceptance.md) · [附件校验值](docs/versions/assets.csv)

### 下载或自己构建

本分支的 [iPhone 64](ios/RELEASE-2.7.25.md) 和 [华为体验版 68](android/RELEASE-2.7.25.md) 可从源码构建。下表提供公开预览版。保留现有应用，请勿降级。

| 平台 | 2.7.12 预览版 | 构建说明 |
| --- | --- | --- |
| iPhone · iOS 26+ | [Xcode QA 工程](https://github.com/Douxiaozhu/partner-app/releases/download/v2.7.12-preview/Partner-iPhone-2.7.12-51-Xcode-QA.zip) | [原版 51 · 构建指南](ios/README.md) · [更新说明](ios/RELEASE-2.7.12.md) |
| Android 8+ · 含可安装 APK 的华为设备 | [未签名 QA 压缩包](https://github.com/Douxiaozhu/partner-app/releases/download/v2.7.12-preview/Partner-Huawei-2.7.12-preview-55-unsigned-QA.zip) | [体验版 55 · 构建指南](android/README.md) · [更新说明](android/RELEASE-2.7.12.md) |

> 升级前导出本地备份，单独保存恢复密钥。Android 覆盖升级需要原包名和原签名。iPhone 需要在 Mac 上用原 Team 与 Bundle ID 签名。若出现签名冲突或要求卸载，请停止安装并保留旧应用。

### 从第一次约会到下一次见面

- **首页与计划**　看在一起的天数，把餐厅存到「想去」，选好日期后安排约会。
- **共享**　配对后收发文字、照片和语音。对方看到消息后才标记已读。
- **回忆**　从日历、照片或足迹找到同一次约会，回看当时的日记和开销。
- **我们**　管理账号、绑定、纪念日、礼物和备份。可在设置里切换五种语言。

### 两台手机怎么同步

1. 两个人各自注册或登录。在「我们」里由一方生成绑定码，另一方确认。已有绑定的用户直接检查原绑定。
2. 双方同意共享后，先用一条虚构日记验证自动同步。两端保持解锁、应用在前台，等对方收到后再改回一条内容。首次共享前请核对将合并的历史记录。
3. 若没有收到，在登录页或账号页打开「检查同步连接」。2.7.12 使用系统 DNS，线路变慢时用匿名健康检查选择备用入口。切换网络后会重新检查。系统挂起或强制退出时无法保证实时更新。

**哪些内容会共享？** 共同手帐可同步约会、普通开销及关联照片。礼物开销、相关备注和专属照片不进入共同账本。碰面位置需要本人主动开启，最长 30 分钟。原始足迹不会自动发给伴侣。

**哪些内容可以恢复？** 本人可单独开启私人加密云备份。恢复时需要自己的恢复密钥。保留独立本地备份，尤其是在换机、重新安装和恢复之前。

### 首页 → AI 灵感（未发布）

选择城市、两人预算、日期、时间和活动偏好，生成两份约会方案。点「加入计划」后可修改，只有点「保存」才会写入并按原设置同步。「吃饭与打卡」给出选择思路，具体地点、价格和营业时间请向商家核实。纪念日文案可单独选择五种语言和三种风格。

断网时也能从注册或登录页点「离线体验 AI 灵感」，试用前三项。每个主题连续换三组可看六条不同的内容。首页可选 1、2 或 3 小时，查看结束时间并复制纪念日文案。默认使用本机模拟。回忆助手只在本机按月统计约会。无需提供密钥，也不会向模型发送手帐、照片、聊天或开销。[AI 配置与测试](server/ai/README.md)

### 共享 → AI 聊天（内测）

底栏「共享」集中两人聊天、AI 聊天和经期共享。内测 Gemini 页右滑打开全屏历史，左滑回到聊天。点右上角放大镜搜索本机问题和回复，点结果跳到对应消息。

在私有内测包点「共享 → AI 聊天」或登录页「Gemini 在线聊天」，直接发送一般问题。点加号选择一张非私人测试图，点右上角头像查看数据说明。可从历史列表继续对话或点更多选项删除。手机只请求 Cloudflare，由独立 Worker 调用 Gemini。新版通道不按 IP 地区筛选，无需登录、邀请码、绑定设备或逐条确认。仅供符合[使用条款](https://ai.google.dev/gemini-api/terms)和[地区要求](https://ai.google.dev/gemini-api/docs/available-regions)的成年开发者内测。免费服务可能人工审核，禁止发送个人、机密或敏感内容。详见[内测设置](server/ai/FREE.md)。

点聊天页顶部「Gemini → 检查 AI 连接」，也可以在发送失败后点「检查 AI 连接」。这里只测手机到 Cloudflare 的连接和耗时，不传问题或图片，不调用 Gemini，也不占模型额度。连接成功仍需满足 Gemini 的地区、服务和配额要求。失败的消息由你决定是否重发。

### 共享 → 经期共享（测试版）

点选日期记录经期，也可在月历补记多天。默认只存本机。记录者可在「伴侣共享」开启与当前伴侣的加密共享。对方只读查看所有历史与后续日期、预测、流量、症状、妊娠测试、周期因素和绝经阶段。双方独立选择，换绑需重新开启。记录不进手帐备份或 AI，卸载可能丢失。详见[双端测试说明](docs/testing/cycle-tracking.md)。

记录至少三次经期开始日期后，可查看[本机估算的下次开始范围](docs/testing/cycle-tracking.md)。间隔变化较大或选中周期因素、绝经阶段时会暂停。可在「选项」里关闭预测或清空记录。估算不能用于避孕或诊断。

### 2.7.25 重连测试

Android 手动检查会重新尝试同一网络中暂时失败的线路，工作线程忙时在原超时范围内重试。iPhone 在线路过期后先匿名检查，再发送账号或会话请求。手动诊断会复用检查结果，两端继续遵守服务端限流。[Mac 与安卓模拟器自测工具](docs/testing/emulator-connection.command) 检测到隧道时会跳过联网探测。中国广电热点下的登录和双向同步仍待双机验证。

### 测试与反馈

[双机验收步骤](docs/testing/paired-acceptance.md) · [手帐互测](docs/testing/interop/README.md) · [聊天与附件互测](docs/testing/contact-interop/README.md) · [自动检查](https://github.com/Douxiaozhu/partner-app/actions/workflows/checks.yml)

离线测试覆盖双向同步、冲突、丢失回执和附件内容核对。两台真机的原签名升级和移动网络收发仍待验证。匿名检查通过只能说明入口可达。公开反馈请使用虚构数据，不要附账号、绑定码、密钥、坐标、聊天内容或原始日志。

[贡献指南](CONTRIBUTING.md) · [MIT 许可证](LICENSE) · [图标、第三方文件与历史归档授权范围](LICENSING.md)

---

## 繁體中文

在 iPhone 或 Android 上，把想去的餐廳排進約會行程。見面後，把照片和故事留在同一天，日後從月曆或足跡就能找到。配對後，兩人同意分享的手帳會自動雙向同步，禮物支出與專屬照片會保留在共同帳本之外。

[各版下載與原始碼](docs/versions/README.md) · [實機驗收](docs/testing/paired-acceptance.md)

### 五個主要頁面

| 頁面 | 可以做什麼 |
| --- | --- |
| 首頁 | 看交往天數、約會次數和到訪地點，選擇摘要卡片；快速記約會、查看下次行程，也能開啟碰面定位。 |
| 計畫 | 安排約會、追蹤願望和待辦；在「想去」先收藏餐廳和地點，可從收藏直接安排約會，去過後打勾。完成的約會計畫可轉成回憶。 |
| 共享 | 和已配對的另一半傳送文字、照片和語音。看到訊息後才標記已讀。背景推播可能延遲。 |
| 回憶 | 透過時間軸、日曆、相簿和統計回顧約會；在足跡查看到訪地點及相關記錄。 |
| 我們 | 管理帳號、配對、語言和外觀；查看紀念日、日記、時光膠囊、年度回顧、約會與禮物支出，並匯出本機備份。 |

### 開始使用與隱私

1. 建立自己的帳號或登入。顯示名稱可以重複；伴侶 ID 是自選的唯一識別碼，不是身分證號。平常用 ID 和密碼登入。
2. 在「我們」開啟配對，產生邀請碼並由另一半確認。雙方同意後，共享手帳會自動雙向同步；重新開啟 App 或在前景恢復連線時會再檢查。系統暫停或強制關閉後不保證即時更新。從頭接收雲端記錄只用於排除同步問題。
3. 約會支出可以同步，禮物花費、備註與專屬照片不會進入共同帳本。碰面定位由本人開啟，最長 30 分鐘。原始足跡不會自動分享給伴侶。私人加密雲端備份需另行啟用，請妥善保存復原金鑰。

### 2.7.25 · 實機測試

本分支的 2.7.25 為未發行的實機測試版（iPhone 64、Android 68），更新需沿用原簽章。已公開的 [2.7.12 預覽版](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview) 不包含以下變更。 公開原始碼預設關閉線上模型，不含私人測試邀請。

Android 手動檢查可重選暫時失敗的連線，執行緒忙碌時會在原限時內重試。iPhone 在連線過期後先匿名檢查，再傳送帳號請求。兩端遵守限流。[Mac 與 Android 模擬器診斷工具](docs/testing/emulator-connection.command) 偵測到網路隧道時會略過連線探測。中國廣電熱點下的實機同步仍待驗證。

### 共享 → AI 聊天（內測）

底部「共享」集中兩人聊天、AI 聊天和經期共享。內測 Gemini 頁面向右滑可開啟全螢幕歷程，向左滑返回。點右上角放大鏡，在本機搜尋問題和回覆，點選結果可跳至對應訊息。

私有內測版可從「共享」或登入頁直接開啟 Gemini 聊天。點加號選擇一張非私人測試圖，點右上角頭像查看資料說明。可從歷程繼續或刪除本機對話。手機只連線至 Cloudflare，由 Worker 呼叫 Gemini。新通道不依 IP 地區篩選，無須登入、邀請碼、裝置綁定或逐次確認。僅供符合 Google 條款及地區資格的成年開發者內測。免費服務可能人工審查，請勿傳送個人、機密或敏感內容。

點聊天頁頂端「Gemini → 檢查 AI 連線」，也可以在傳送失敗後檢查。只測量手機連到 Cloudflare 的時間，不傳送問題或圖片，也不會呼叫 Gemini 或使用模型額度。連線成功仍須符合 Gemini 的地區、服務及配額要求。失敗的訊息由你決定是否重送。

### 共享 → 經期共享

點選日期記錄經期，也可在月曆補登多天。預設僅存本機。記錄者可為目前伴侶開啟加密共享，對方僅可檢視完整日期、預測、經血量、症狀、驗孕結果、週期因素與停經階段。更換伴侶須重新開啟。不納入手帳備份或 AI，移除 App 可能遺失記錄。

記錄至少三次經期開始日期後，即可查看本機估算的下次開始範圍。間隔差異過大或已選取週期因素、停經階段時會暫停。可在「選項」關閉預測或清除記錄。估算不得用於避孕或診斷。

### 首頁 → AI 靈感

選擇城市、預算、日期、時間與喜好的活動，產生兩份約會提案。點「加入計畫」後可編輯，儲存後才會依現有設定同步。吃飯與打卡提供選擇方向，地點、價格與營業時間請向店家確認。紀念日文案可選五種語言與三種風格。

註冊或登入頁可離線試用前三項。每個主題連續三組共六則不同建議。首頁可選 1、2 或 3 小時、查看結束時間及複製紀念日文案。預設為離線模擬，回憶助手只在本機統計每月約會。手帳、相片、聊天與花費不會傳給模型。[AI 設定與測試](server/ai/README.md)

### 語言、安裝與下載

iPhone 和 Android 都支援簡體中文、繁體中文、英文、日文和韓文。到「我們 → 設定 → 語言與顏色」切換，不會翻譯、改寫既有記錄。

- **iPhone：**[原生 SwiftUI / SwiftData 工程](ios/BetweenUs.xcodeproj)，需要含 iOS 26 或以上 SDK 的 Xcode。模擬器可先跑；實機需自行簽署，覆蓋舊版須沿用 Team 和 Bundle ID。
- **Android：**[原生 Java 工程](android/) 最低 API 26，可用 Android Studio 或 [建置腳本](android/build-apk.sh)。舊 APK 的套件名稱與簽章不同時，請勿覆蓋；先匯出備份。
- **後端：**[server/](server/) 含帳號、配對、同步服務的歷史原始碼，以及聊天與碰面定位 Worker 快照；不包括線上資料庫。
- **版本：**[2.7.12 iOS](ios/RELEASE-2.7.12.md) · [2.7.12 Android](android/RELEASE-2.7.12.md) · [各版下載](https://github.com/Douxiaozhu/partner-app/releases) · [詳細更新史（簡體中文）](CHANGELOG.md)。兩部實機的更新與同步仍待驗證。

---

## English

Partner is a shared journal for iPhone and Android. Save a café you want to try, plan a date, then add photos and a note about your afternoon. Find it again on the calendar or in Footprints. Once you both agree to share, journal edits sync both ways. Gift expenses, notes and photos stay out of the shared ledger.

[Versions and source](docs/versions/README.md) · [Test on two devices](docs/testing/paired-acceptance.md)

### What you can do

| Tab | What it’s for |
| --- | --- |
| Home | See your days together, date and place counts, and upcoming plans. Choose which summary cards to show, log a date quickly, or start meetup location sharing. |
| Plans | Arrange dates, keep to-dos, and track wishes. Save restaurants and other places to your visit list, use a saved place to start a date plan, and mark it visited afterward. Turn a completed date plan into a memory. |
| Shared | Exchange texts, photos and voice messages. Read receipts reflect messages seen in the conversation. Background delivery can be delayed. |
| Memories | Revisit dates in a timeline, calendar, album, or statistics view. Open Footprints to see places you’ve visited and the dates linked to them. |
| Us | Manage your account, pairing, language, appearance, anniversaries, diary, time capsules, spending, year-in-review reports, and local backups. |

### Getting started and privacy

1. Create an account or sign in. Display names can be reused. Your Partner ID is a unique identifier you choose, not a government ID. For routine sign-in, use your Partner ID and password.
2. Open pairing under **Us**, generate an invite, and have your partner accept it. After both agree, eligible journal entries sync both ways automatically. The app checks again when reopened or back online in the foreground. Sync isn’t guaranteed while the system suspends the app or after a force-quit. A full cloud replay is for troubleshooting, not everyday use.
3. Date expenses can sync. Gift expenses, notes and gift-only photos stay out of the shared ledger. You can share a meetup location for up to 30 minutes. Raw location history is never shared automatically with your partner. Private encrypted cloud backup is opt-in. Keep your recovery key and a separate local backup.

### 2.7.25 · Device testing

This branch contains the unreleased 2.7.25 device test (iPhone 64 and Android 68). Use the original signing identity on each platform. The published [2.7.12 preview](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview) predates the following changes. The public source disables online models by default and includes no active invitation.

Android manual checks reconsider temporary failures and retry busy workers within the original deadline. iPhone renews expired routes with anonymous probes before account or session requests. Both respect rate limits. The [Mac and Android emulator diagnostic](docs/testing/emulator-connection.command) skips connectivity probes when it detects a tunnel. Sync on two phones using a China Broadnet hotspot remains unverified.

### Shared → AI Chat (internal test)

The Shared tab brings together partner chat, AI chat and cycle sharing. In the private Gemini build, swipe right for full-screen history and left to return. Tap the top-right search icon to find questions and replies on this device. Select a result to jump to the matching exchange.

Open Gemini from Shared or sign-in in the private build. Tap + to attach a non-private test image, tap your avatar for privacy details. Resume or delete a local chat from history. The app sends one request to Cloudflare. The Worker calls Gemini without an IP country check on this channel. No sign-in, invitations, device enrollment or per-message confirmations are needed. Only eligible adult developers in [supported regions](https://ai.google.dev/gemini-api/docs/available-regions) may test. Free requests may be reviewed by people. Keep personal, confidential and sensitive content out of chat.

Tap **Gemini → Check AI connection** at the top of chat or run the check after a failed send. It measures the time to reach Cloudflare without sending questions or images, contacting Gemini or using model quota. A successful check does not establish Gemini availability, regional eligibility or remaining quota. You choose whether to retry.

### Shared → Cycle sharing

Tap a day to log a period or choose several dates in the calendar. Records stay on this device by default. Each person can enable encrypted sharing for the current pair. The partner gets read-only access to dates, estimates, flow, symptoms, pregnancy tests, cycle factors and menopause stage. A new pairing requires a new opt-in. Diary backups and AI exclude these records. Uninstalling may erase them.

After at least three period starts, the app can estimate the next start window locally. Wide variations, cycle factors or a menopause stage pause estimates. Use Options to disable predictions or clear records. Never use these estimates for contraception or diagnosis.

### Home → AI ideas

Choose a city, budget, date, time and activity to get two suggestions. **Add to plans** opens a draft. Saving it uses your normal sync settings. Dining and photo ideas cover categories only. Confirm the location, prices and hours with the venue. Anniversary notes support three styles and five languages.

Try the first three tools offline from the sign-up or sign-in screen. Each topic has six different ideas across three pairs. From Home, choose one, two or three hours, check the end time or copy an anniversary message. The preview uses local templates. Memory recap counts dates by month on your device. No journal, photos, chat or expenses go to a model. See [AI configuration and tests](server/ai/README.md).

### Languages, builds, and releases

Both apps support Simplified Chinese, Traditional Chinese, English, Japanese, and Korean. Choose a language under **Us → Settings → Language & Color**. Existing journal text is not translated or rewritten.

- **iPhone:** Open the [SwiftUI / SwiftData project](ios/BetweenUs.xcodeproj) in Xcode with the iOS 26 SDK or later. Run on a simulator first, or sign the app for your own device. To update an existing installation, keep the same signing team and bundle ID.
- **Android:** Open the [native Java project](android/) in Android Studio or use the [build script](android/build-apk.sh). The minimum is API 26. Back up first and check the package name and signing certificate before installing over an older APK.
- **Backend:** [Server archives](server/) contain historical account, pairing, and journal-sync code and a snapshot of the chat/meetup Worker. They do not contain the production database.
- **Releases:** [iOS 2.7.12](ios/RELEASE-2.7.12.md) · [Android 2.7.12](android/RELEASE-2.7.12.md) · [Version downloads](https://github.com/Douxiaozhu/partner-app/releases) · [Detailed changelog in Simplified Chinese](CHANGELOG.md). In-place upgrades and sync on two physical phones still need testing.

---

## 日本語

「パートナー」は iPhone と Android で使える、ふたりのための手帳です。気になるお店をデートの予定に入れ、帰りに写真やその日の出来事を残せます。あとからカレンダーや足跡で振り返ることもできます。ふたりが共有に同意すると手帳は双方向に同期されます。プレゼントの出費やメモ、専用の写真は共有の家計簿に入りません。

[過去のバージョンとソース](docs/versions/README.md) · [実機テスト](docs/testing/paired-acceptance.md)

### 5つのタブ

| タブ | 主な機能 |
| --- | --- |
| ホーム | 交際日数やデート回数、訪れた場所、次の予定を確認。サマリーカードを選んだり、デートをすぐに記録したり、待ち合わせの位置共有を始めたりできます。 |
| 予定 | デートの予定や、やること、ふたりで叶えたいことを管理。気になるお店や場所を「行きたい場所」に保存し、そこから予定を立てたり、訪問済みにしたりできます。終わった予定は思い出に残せます。 |
| 共有 | 連携した相手とメッセージ、写真、音声を送受信できます。実際に表示したメッセージに既読が付きます。バックグラウンドでの通知は遅れる場合があります。 |
| 思い出 | デートをタイムライン、カレンダー、アルバム、統計で振り返る。「足跡」では訪れた場所と関連する記録を確認できます。 |
| ふたり | アカウント連携、言語、表示設定のほか、記念日、日記、タイムカプセル、デートや贈り物の出費、年間の振り返り、端末内のバックアップを扱えます。 |

### はじめ方とプライバシー

1. それぞれアカウントを作成するか、既存のアカウントでログインします。表示名は重複しても構いません。パートナー ID は自分で選ぶ一意の ID で、公的な身分証番号ではありません。通常は ID とパスワードでログインします。
2. 「ふたり」から招待コードを発行し、相手が承認します。双方の同意後、対象の記録は双方向に自動同期されます。アプリの再起動時や、前面で通信が復旧したときに再確認します。OS による一時停止中や強制終了後の即時同期は保証されません。クラウドからの再取得はトラブル時に使います。
3. デートの支出は同期できます。プレゼントの支出、メモ、専用写真は共有の家計簿に入りません。待ち合わせの位置共有は本人が開始し、最長 30 分間です。移動の生データが相手に自動送信されることはありません。個人用の暗号化クラウドバックアップは任意で有効にできます。復元キーは別途保管してください。

### 2.7.25 · 実機テスト

このブランチは実機テスト用の未リリース版 2.7.25（iPhone 64、Android 68）です。更新には元の署名を使用してください。配布中の [2.7.12 プレビュー版](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview) には以下の変更は含まれません。 公開ソースではオンラインモデルは初期設定で無効です。有効なテスト招待は含まれません。

Android は手動接続チェック時に経路を再選択し、処理が混み合っても既存の制限時間内で再試行します。iPhone は経路の期限が切れるとアカウント操作の前に匿名で接続を確認します。両端末ともリクエスト制限を守ります。[Mac と Android エミュレータの診断ツール](docs/testing/emulator-connection.command) はトンネルを検出すると通信テストを行いません。中国広電のテザリング環境での同期は未検証です。

### 共有 → AI チャット（内部テスト）

「共有」タブから二人のチャット、AI チャット、周期の共有を開けます。非公開版の Gemini で右にスワイプすると履歴を全画面で表示し、左にスワイプすると戻ります。右上の虫眼鏡で端末内の質問と回答を検索し、結果をタップすると該当のやり取りに移動できます。

非公開テスト版では「共有」またはログイン画面から Gemini を開けます。＋で公開可能なテスト画像を1枚添付し、右上のアイコンで送信内容を確認できます。端末内の履歴からチャットを再開・削除できます。端末から Cloudflare に送信し、Worker が Gemini を呼び出します。この経路で IP の地域判定は行いません。ログイン、招待、端末登録、送信ごとの確認は不要です。利用規約と地域要件を満たす成人開発者のみが対象です。人による確認があり得るため、個人情報や機密・センシティブな内容を送信しないでください。

チャット上部の「Gemini → AI の接続を確認」をタップします。送信に失敗したときも確認できます。端末から Cloudflare までの応答時間だけを測定し、質問や画像の送信、Gemini の呼び出し、モデルの割り当ての消費はありません。接続後も Gemini の地域条件や利用上限が適用されます。再送は手動です。

### 共有 → 周期の共有

日付をタップして記録し、カレンダーで複数の日を選択できます。初期状態では端末にのみ保存されます。記録者が暗号化共有を有効にすると、現在のパートナーは日付、予測、経血量、症状、妊娠検査、周期の要因、閉経段階を閲覧できます。再連携時は再度同意が必要です。手帳バックアップや AI には含まれず、削除時に記録を失う場合があります。

月経開始日を3回以上記録すると、次の開始時期の目安を端末上で計算します。間隔のばらつきが大きい場合や、周期に影響する要因や閉経の段階を設定した場合は予測を休止します。「オプション」で予測の停止や記録の削除ができます。避妊や診断には使用できません。

### ホーム → AI アイデア

街、予算、日時、過ごし方を選ぶと、2つのデート案が表示されます。「予定に追加」で編集し、保存すると現在の設定で同期されます。食事や写真の提案は選び方のヒントです。場所、料金、営業時間は施設にご確認ください。記念日の言葉は3種類の雰囲気と5言語から選べます。

登録・ログイン画面から最初の3機能をオフラインで試せます。各テーマで2件ずつ、3回で異なる6件を表示します。ホームでは1〜3時間を選んで終了時刻を確認したり、記念日の言葉をコピーしたりできます。初期設定は端末内のプレビューです。思い出の振り返りは端末内で月別に集計します。手帳、写真、チャット、支出はモデルに送信しません。[AI の設定とテスト](server/ai/README.md)

### 対応言語・ビルド・配布

iPhone と Android は簡体字中国語、繁体字中国語、英語、日本語、韓国語に対応しています。「ふたり → 設定 → 言語とカラー」で変更できます。入力済みの記録は翻訳・変更されません。

- **iPhone：**[SwiftUI / SwiftData の Xcode プロジェクト](ios/BetweenUs.xcodeproj) を iOS 26 以降の SDK がある Xcode で開きます。シミュレータで試すことができます。実機には自身の署名が必要で、上書き時は同じ Team と Bundle ID を使います。
- **Android：**[Java プロジェクト](android/) を Android Studio で開くか、[ビルドスクリプト](android/build-apk.sh) を使います。最小 API は26です。上書き前にバックアップをとり、パッケージ名と署名証明書を確認してください。
- **サーバー：**[server/](server/) にアカウント、連携、記録同期の過去のソースと、チャット・待ち合わせ用 Worker のスナップショットがあります。本番データベースの内容は含みません。
- **バージョン：**[iOS 2.7.12](ios/RELEASE-2.7.12.md) · [Android 2.7.12](android/RELEASE-2.7.12.md) · [バージョン別ダウンロード](https://github.com/Douxiaozhu/partner-app/releases) · [変更履歴（簡体字中国語）](CHANGELOG.md)。実機2台での上書き更新と同期は未検証です。

---

## 한국어

‘연인’은 iPhone과 Android에서 함께 쓰는 커플 일기예요. 가 보고 싶은 카페를 데이트 일정에 넣고, 다녀온 날의 사진과 이야기를 남겨 보세요. 나중에 달력이나 발자취에서 그날을 다시 찾을 수 있어요. 두 사람이 공유에 동의하면 일기가 양쪽으로 자동 동기화돼요. 선물 비용과 메모, 선물 사진은 공동 가계부에서 제외돼요.

[버전별 자료와 소스](docs/versions/README.md) · [두 기기에서 테스트](docs/testing/paired-acceptance.md)

### 다섯 가지 탭

| 탭 | 주요 기능 |
| --- | --- |
| 홈 | 함께한 날, 데이트 횟수, 가 본 곳과 다음 일정을 확인합니다. 원하는 요약 카드를 고르고, 데이트를 빠르게 기록하거나 만남을 위한 위치 공유를 시작할 수 있습니다. |
| 계획 | 데이트 일정, 할 일과 함께 이루고 싶은 목표를 관리합니다. 가고 싶은 식당이나 장소를 저장해 바로 데이트 일정을 만들고, 다녀온 뒤 방문 완료로 표시할 수 있습니다. 완료한 데이트 계획은 추억으로 남길 수 있습니다. |
| 공유 | 연결된 상대와 문자, 사진, 음성 메시지를 주고받습니다. 대화에서 실제로 본 메시지만 읽음으로 표시됩니다. 백그라운드 전송은 지연될 수 있습니다. |
| 추억 | 데이트를 타임라인, 달력, 사진첩, 통계로 돌아봅니다. 발자취에서는 방문한 장소와 관련 기록을 볼 수 있습니다. |
| 우리 | 계정, 연결, 언어 및 화면 설정을 관리합니다. 기념일, 일기, 타임캡슐, 데이트와 선물 지출, 연간 돌아보기와 기기 내 백업도 이곳에서 이용할 수 있습니다. |

### 시작하기와 개인정보 보호

1. 각각 계정을 만들거나 기존 계정으로 로그인합니다. 표시 이름은 같아도 됩니다. 연인 ID는 직접 정하는 고유 식별자이며 주민등록번호가 아닙니다. 평소에는 ID와 비밀번호로 로그인합니다.
2. **우리** 탭에서 초대 코드를 만들고 상대가 수락하면 됩니다. 두 사람 모두 동의하면 공유 대상 기록이 양쪽에 자동으로 동기화됩니다. 앱을 다시 열거나 앱을 사용하는 중에 연결이 돌아오면 다시 확인합니다. 시스템이 앱을 일시 중지했거나 강제 종료한 상태에서는 실시간 동기화를 보장하지 않습니다. 클라우드 기록을 처음부터 다시 받는 기능은 문제 해결용입니다.
3. 데이트 지출은 동기화할 수 있습니다. 선물 지출, 메모와 선물 전용 사진은 공유 가계부에서 제외됩니다. 만남 위치는 본인이 직접 켜면 최대 30분간 공유됩니다. 원본 이동 기록은 상대에게 자동으로 공유되지 않습니다. 개인 암호화 클라우드 백업은 별도로 켜야 합니다. 복구 키는 따로 보관하세요.

### 2.7.25 · 기기 테스트

이 브랜치는 실제 기기 테스트용 2.7.25 버전(iPhone 64, Android 68)으로 아직 출시하지 않았어요. 기존 서명을 사용하세요. 공개된 [2.7.12 미리보기](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview)에는 아래 변경 사항이 들어 있지 않아요. 공개 소스는 기본적으로 온라인 모델을 사용하지 않으며 유효한 테스트 초대가 포함되어 있지 않아요.

Android에서는 수동 검사 시 일시적으로 실패한 경로를 다시 확인하고 작업이 몰리면 기존 제한 시간 안에서 재시도해요. iPhone은 경로 유효 기간이 지나면 계정 요청 전에 익명으로 연결을 확인해요. 두 기기 모두 요청 제한을 지켜요. [Mac 및 Android 에뮬레이터 진단 도구](docs/testing/emulator-connection.command)는 터널 감지 시 연결 검사를 건너뛰어요. 중국 광전 핫스팟에서의 기기 간 동기화는 아직 확인하지 않았어요.

### 공유 → AI 채팅 (내부 테스트)

공유 탭에서 둘만의 채팅, AI 채팅과 생리 주기 공유를 열 수 있어요. 비공개 Gemini 화면에서 오른쪽으로 밀면 전체 화면 기록이 열리고 왼쪽으로 밀면 돌아가요. 오른쪽 위 돋보기로 기기에 저장된 질문과 답변을 검색하고 결과를 눌러 해당 메시지로 이동하세요.

비공개 테스트 버전의 공유 탭이나 로그인 화면에서 Gemini를 여세요. ＋로 공개 가능한 테스트 이미지 한 장을 첨부하고 오른쪽 위 프로필에서 전송 항목을 확인할 수 있어요. 기기의 기록에서 대화를 이어 가거나 삭제할 수 있어요. 휴대폰이 Cloudflare로 보내면 Worker가 Gemini를 호출합니다. 이 경로에서는 IP 지역을 확인하지 않으며 로그인, 초대, 기기 등록, 매번 확인이 필요 없어요. Google 약관과 지역 조건을 충족하는 성인 개발자만 사용할 수 있어요. 사람이 검토할 수 있으므로 개인 정보, 기밀 또는 민감한 내용을 보내지 마세요.

채팅 상단의 ‘Gemini → AI 연결 확인’을 누르세요. 전송에 실패한 경우에도 확인할 수 있어요. 기기에서 Cloudflare까지의 응답 시간만 측정해요. 질문이나 이미지를 보내지 않고 Gemini를 호출하거나 모델 할당량을 쓰지 않아요. 연결에 성공해도 Gemini의 서비스 지역과 사용 한도는 그대로 적용돼요. 다시 보낼지는 직접 결정할 수 있어요.

### 공유 → 생리 주기 공유

날짜를 탭하거나 달력에서 여러 날을 기록하세요. 기본적으로 기기에만 저장됩니다. 기록자가 암호화 공유를 켜면 현재 파트너가 모든 날짜, 예측, 생리량, 증상, 임신 검사, 주기 요인과 폐경 단계를 읽기 전용으로 볼 수 있어요. 새로 연결할 때 다시 동의해야 합니다. 다이어리 백업이나 AI에 포함되지 않으며 앱 삭제 시 기록이 사라질 수 있어요.

생리 시작일을 세 번 이상 기록하면 다음 시작일 범위를 기기에서 추정해요. 간격 차이가 크거나 주기 요인 또는 폐경 단계를 설정하면 예측을 일시 중지해요. 옵션에서 예측을 끄거나 기록을 지울 수 있어요. 피임이나 진단에 사용할 수 없어요.

### 홈 → AI 아이디어

도시와 예산, 날짜와 시간, 선호 활동을 고르면 데이트 계획 두 가지를 제안해요. ‘계획에 추가’에서 수정하고 저장해야 기존 설정에 따라 동기화돼요. 식사와 사진 촬영 장소를 고르는 팁을 제공해요. 위치, 가격, 영업시간은 업체에 확인하세요. 기념일 문구는 세 가지 스타일과 다섯 언어로 만들 수 있어요.

가입 또는 로그인 화면에서 처음 세 기능을 오프라인으로 체험할 수 있어요. 주제별로 두 개씩 세 번, 여섯 가지 다른 제안을 볼 수 있어요. 홈에서 1~3시간을 선택해 종료 시각을 확인하거나 기념일 문구를 복사하세요. 기본 모드는 기기 내 모의 기능이에요. 추억 돌아보기는 기기에서 월별 데이트 횟수를 집계해요. 일기, 사진, 채팅, 지출 내역은 모델로 보내지 않아요. [AI 설정과 테스트](server/ai/README.md)

### 지원 언어, 빌드 및 다운로드

iPhone과 Android 모두 중국어 간체·번체, 영어, 일본어, 한국어를 지원합니다. **우리 → 설정 → 언어 및 색상**에서 변경할 수 있으며 이미 입력한 기록은 번역되거나 바뀌지 않습니다.

- **iPhone:** iOS 26 이상 SDK가 설치된 Xcode에서 [SwiftUI / SwiftData 프로젝트](ios/BetweenUs.xcodeproj)를 엽니다. 시뮬레이터에서 먼저 실행할 수 있고, 실제 기기에 설치하려면 직접 서명해야 합니다. 기존 앱을 업데이트할 때는 같은 팀과 번들 ID를 사용하세요.
- **Android:** Android Studio에서 [Java 프로젝트](android/)를 열거나 [빌드 스크립트](android/build-apk.sh)를 사용합니다. 최소 버전은 API 26입니다. 이전 앱에 덮어쓰기 전에 백업하고 패키지 이름과 서명 인증서를 확인하세요.
- **서버:** [server/](server/)에는 계정, 연결, 기록 동기화의 이전 소스와 채팅·만남 위치 기능의 Worker 스냅샷이 있습니다. 운영 데이터베이스는 포함하지 않습니다.
- **버전:** [iOS 2.7.12](ios/RELEASE-2.7.12.md) · [Android 2.7.12](android/RELEASE-2.7.12.md) · [버전별 다운로드](https://github.com/Douxiaozhu/partner-app/releases) · [변경 이력(중국어 간체)](CHANGELOG.md). 실제 기기 두 대에서 업데이트와 동기화는 아직 검증하지 않았어요.

[iPhone 2.6.8 · Screenshots / 界面截图](docs/screenshots/ios-2.6.8/README.md) · [Release notes / 版本说明](ios/RELEASE-2.6.8.md)
