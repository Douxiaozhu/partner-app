# 伴侣 · Partner

两个人的日常，记在同一本手帐里。用 iPhone 或 Android 一起安排约会、分享照片、记录开销，回看走过的地方。

[简体中文](#简体中文)　[繁體中文](#繁體中文)　[English](#english)　[日本語](#日本語)　[한국어](#한국어)

[下载预览版](https://github.com/Douxiaozhu/partner-app/releases) · [版本记录](CHANGELOG.md) · [构建与测试](CONTRIBUTING.md) · [反馈问题](https://github.com/Douxiaozhu/partner-app/issues/new/choose)

**[项目首页 / Partner](.github/README.md)** · [所有版本 / All versions](docs/catalog/README.md) · [历史下载 / Downloads](docs/catalog/downloads.md) · [校验清单 / SHA-256](docs/catalog/assets.csv)

| 公开预览 / Public preview | 内测源码 / Test source |
| --- | --- |
| [2.7.12](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview) · iPhone 51 / Android 55 | [2.7.26](https://github.com/Douxiaozhu/partner-app/tree/archive/v2.7.26-source) · iPhone 65 / Android 69 |

| 聊天首页 | 双人对话 | 共同相册 |
| :---: | :---: | :---: |
| <img src="docs/screenshots/ios-2.6.8/hub.jpg" width="224" alt="聊天首页的双人对话与相册入口"> | <img src="docs/screenshots/ios-2.6.8/chat.jpg" width="224" alt="使用虚构内容展示的双人对话"> | <img src="docs/screenshots/ios-2.6.8/album.jpg" width="224" alt="六张示例图片组成的相册"> |

[演示截图](docs/screenshots/ios-2.6.8/README.md)来自 iPhone 2.6.8 模拟器，使用虚构数据。

## 简体中文
> **[2.7.12 公开预览版](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview)已发布。** 请从发布页获取 iPhone 工程和 Android 未签名包。下方保留当时的开发说明，其中的发布状态与下载表是历史记录。

### 下载或自己构建

**本分支包含 2.7.12 之后尚未发布的重连修复。** 已有 [2.7.12 预览版](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview) 的未签名 Android QA 包和 iPhone Xcode 工程；它们不包含本次分支改动。下表的 2.7.8 是历史预览版，已装更高版本请勿降级。

| 平台 | 已发布的 2.7.8 | 2.7.12 客户端源码 |
| --- | --- | --- |
| iPhone · iOS 26+ | [Xcode 工程 ZIP](https://github.com/Douxiaozhu/partner-app/releases/download/v2.7.8-preview/Partner-iPhone-2.7.8-Xcode.zip) | [原版 51 · 构建指南](ios/README.md) · [更新说明](ios/RELEASE-2.7.12.md) |
| Android 8+ · 含可安装 APK 的华为设备 | [伴侣·体验 APK](https://github.com/Douxiaozhu/partner-app/releases/download/v2.7.8-preview/Partner-Android-2.7.8-Preview.apk) | [体验版 55 · 构建指南](android/README.md) · [更新说明](android/RELEASE-2.7.12.md) |

> 升级前导出本地备份，单独保存恢复密钥。Android 覆盖升级需要原包名和原签名。iPhone 需要在 Mac 上用原 Team 与 Bundle ID 签名。若出现签名冲突或要求卸载，请停止安装并保留旧应用。

### 从第一次约会到下一次见面

- **首页与计划**　看在一起的天数，把餐厅存到「想去」，选好日期后安排约会。
- **聊天**　配对后收发文字、照片和语音。对方看到消息后才标记已读。
- **回忆**　从日历、照片或足迹找到同一次约会，回看当时的日记和开销。
- **我们**　管理账号、绑定、纪念日、礼物和备份。可在设置里切换五种语言。

### 两台手机怎么同步

1. 两个人各自注册或登录。在「我们」里由一方生成绑定码，另一方确认。已有绑定的用户直接检查原绑定。
2. 双方同意共享后，先用一条虚构日记验证自动同步。两端保持解锁、应用在前台，等对方收到后再改回一条内容。首次共享前请核对将合并的历史记录。
3. 若没有收到，在登录页或账号页打开「检查同步连接」。2.7.12 使用系统 DNS，线路变慢时用匿名健康检查选择备用入口。切换网络后会重新检查。系统挂起或强制退出时无法保证实时更新。

**本次未发布修复：** Android 手动检查可在同一网络重选暂时失败的线路，线程池繁忙时在原超时预算内重试；iPhone 在已验证线路过期后重新做匿名健康检查，避免直接发送账号或会话信息。本次连接检查复用匿名探测结果，遵守服务器限流。可用 [Mac 与安卓模拟器自测工具](docs/testing/emulator-connection.command) 检查配置；检测到隧道时不进行联网探测。尚未完成中国广电热点下双真机验收，模拟器或匿名接口成功不等于实际登录或同步成功。

**哪些内容会共享？** 共同手帐可同步约会、普通开销及关联照片。礼物开销、相关备注和专属照片不进入共同账本。碰面位置需要本人主动开启，最长 30 分钟。原始足迹不会自动发给伴侣。

**哪些内容可以恢复？** 本人可单独开启私人加密云备份。恢复时需要自己的恢复密钥。保留独立本地备份，尤其是在换机、重新安装和恢复之前。

### 测试与反馈

[双机验收步骤](docs/testing/paired-acceptance.md) · [手帐互测](docs/testing/interop/README.md) · [聊天与附件互测](docs/testing/contact-interop/README.md) · [自动检查](https://github.com/Douxiaozhu/partner-app/actions/workflows/checks.yml)

离线测试覆盖双向同步、冲突、丢失回执和附件内容核对。两台真机的原签名升级和移动网络收发仍待验证。匿名检查通过只能说明入口可达。公开反馈请使用虚构数据，不要附账号、绑定码、密钥、坐标、聊天内容或原始日志。

[贡献指南](CONTRIBUTING.md) · [MIT 许可证](LICENSE) · [图标、第三方文件与历史归档授权范围](LICENSING.md)

---

## 繁體中文
> **[2.7.12 公開預覽版](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview)已發布。** 下方保留開發時的說明。請從發布頁下載 Xcode 專案與未簽署的 Android 體驗包。

此分支包含 2.7.12 之後尚未發行的重新連線修正。[2.7.12 預覽版](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview) 的未簽章 Android QA 套件與 iPhone Xcode 專案不含本次修正。下方 2.7.8 為歷史預覽版；兩部實機在中國廣電熱點下的更新與同步仍待驗證。

本次修正：Android 手動重新選擇連線，執行緒池忙碌時在原逾時限制內重試；iPhone 在連線有效期結束時先匿名檢查，再進行帳號操作。另附 [Mac 與 Android 模擬器診斷工具](docs/testing/emulator-connection.command)，偵測到網路隧道時略過連線探測。

### 伴侶：兩個人的生活手帳

從第一次約會到下一次見面，把時間、地點、照片和想做的事留在同一本手帳。兩人各用自己的帳號，配對後仍在熟悉的頁面看見彼此的更新，不必另外開啟「共同空間」。

### 五個主要頁面

| 頁面 | 可以做什麼 |
| --- | --- |
| 首頁 | 看交往天數、約會次數和到訪地點，選擇摘要卡片；快速記約會、查看下次行程，也能開啟碰面定位。 |
| 計畫 | 安排約會、追蹤願望和待辦；在「想去」先收藏餐廳和地點，可從收藏直接安排約會，去過後打勾。完成的約會計畫可轉成回憶。 |
| 聊天 | 和已配對的另一半傳送文字、照片和語音。看到訊息後才標記已讀。背景推播可能延遲。 |
| 回憶 | 透過時間軸、日曆、相簿和統計回顧約會；在足跡查看到訪地點及相關記錄。 |
| 我們 | 管理帳號、配對、語言和外觀；查看紀念日、日記、時光膠囊、年度回顧、約會與禮物支出，並匯出本機備份。 |

### 開始使用與隱私

1. 建立自己的帳號或登入。顯示名稱可以重複；伴侶 ID 是自選的唯一識別碼，不是身分證號。平常用 ID 和密碼登入。
2. 在「我們」開啟配對，產生邀請碼並由另一半確認。雙方同意後，共享手帳會自動雙向同步；重新開啟 App 或在前景恢復連線時會再檢查。系統暫停或強制關閉後不保證即時更新。從頭接收雲端記錄只用於排除同步問題。
3. 約會支出可以同步，禮物花費、備註與專屬照片不會進入共同帳本。碰面定位由本人開啟，最長 30 分鐘。原始足跡不會自動分享給伴侶。私人加密雲端備份需另行啟用，請妥善保存復原金鑰。

### 語言、安裝與下載

iPhone 和 Android 都支援簡體中文、繁體中文、英文、日文和韓文。到「我們 → 設定 → 語言與顏色」切換，不會翻譯、改寫既有記錄。

- **iPhone：**[原生 SwiftUI / SwiftData 工程](ios/BetweenUs.xcodeproj)，需要含 iOS 26 或以上 SDK 的 Xcode。模擬器可先跑；實機需自行簽署，覆蓋舊版須沿用 Team 和 Bundle ID。
- **Android：**[原生 Java 工程](android/) 最低 API 26，可用 Android Studio 或 [建置腳本](android/build-apk.sh)。舊 APK 的套件名稱與簽章不同時，請勿覆蓋；先匯出備份。
- **後端：**[server/](server/) 含帳號、配對、同步服務的歷史原始碼，以及聊天與碰面定位 Worker 快照；不包括線上資料庫。
- **版本：**[2.7.8 iOS](ios/RELEASE-2.7.8.md) · [2.7.8 Android](android/RELEASE-2.7.8.md) · [各版下載](https://github.com/Douxiaozhu/partner-app/releases) · [詳細更新史（簡體中文）](CHANGELOG.md)。這是原始碼與歷史版本頁，不是 App Store 或 Google Play 上架；個人簽署的 IPA 不公開。2.7.4 的回歸檢查通過，Android 簽章已核對，iPhone 完成模擬器建置，尚未驗證兩支實機之間的完整同步流程。

---

## English
> **[Preview 2.7.12 is available](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview).** Get the Xcode project and unsigned Android package from the release page. The release status and links below reflect the earlier development period.

This branch contains unreleased reconnect fixes after the [2.7.12 preview](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview). That preview's unsigned Android QA kit and iPhone Xcode project do not include these fixes. The 2.7.8 links below are historical. In-place upgrades and sync on two physical phones on a China Broadnet hotspot remain unverified.

Unreleased changes: Android manual checks can reconsider transport failures and retry busy health-check workers within the existing deadline. iPhone renews expired routes via anonymous health checks before account or session requests. Rate limits remain enforced. The [Mac and Android emulator diagnostic](docs/testing/emulator-connection.command) skips connectivity probes when a tunnel is detected; a health check is not proof of login or sync.

### Partner: a journal for two

Partner is a native iPhone and Android app for recording your relationship as it happens. Keep photos and practical details from a date, plan your next outing, and see the places you’ve visited over time. Once you pair your accounts, read and edit the shared journal in the same screens you already use. There’s no separate shared workspace to keep opening.

### What you can do

| Tab | What it’s for |
| --- | --- |
| Home | See your days together, date and place counts, and upcoming plans. Choose which summary cards to show, log a date quickly, or start meetup location sharing. |
| Plans | Arrange dates, keep to-dos, and track wishes. Save restaurants and other places to your visit list, use a saved place to start a date plan, and mark it visited afterward. Turn a completed date plan into a memory. |
| Chat | Exchange texts, photos and voice messages. Read receipts reflect messages seen in the conversation. Background delivery can be delayed. |
| Memories | Revisit dates in a timeline, calendar, album, or statistics view. Open Footprints to see places you’ve visited and the dates linked to them. |
| Us | Manage your account, pairing, language, appearance, anniversaries, diary, time capsules, spending, year-in-review reports, and local backups. |

### Getting started and privacy

1. Create an account or sign in. Display names can be reused. Your Partner ID is a unique identifier you choose, not a government ID. For routine sign-in, use your Partner ID and password.
2. Open pairing under **Us**, generate an invite, and have your partner accept it. After both agree, eligible journal entries sync both ways automatically. The app checks again when reopened or back online in the foreground. Sync isn’t guaranteed while the system suspends the app or after a force-quit. A full cloud replay is for troubleshooting, not everyday use.
3. Date expenses can sync. Gift expenses, notes and gift-only photos stay out of the shared ledger. You can share a meetup location for up to 30 minutes. Raw location history is never shared automatically with your partner. Private encrypted cloud backup is opt-in. Keep your recovery key and a separate local backup.

### Languages, builds, and releases

Both apps support Simplified Chinese, Traditional Chinese, English, Japanese, and Korean. Choose a language under **Us → Settings → Language & Color**. Existing journal text is not translated or rewritten.

- **iPhone:** Open the [SwiftUI / SwiftData project](ios/BetweenUs.xcodeproj) in Xcode with the iOS 26 SDK or later. Run on a simulator first, or sign the app for your own device. To update an existing installation, keep the same signing team and bundle ID.
- **Android:** Open the [native Java project](android/) in Android Studio or use the [build script](android/build-apk.sh). The minimum is API 26. Back up first and check the package name and signing certificate before installing over an older APK.
- **Backend:** [Server archives](server/) contain historical account, pairing, and journal-sync code and a snapshot of the chat/meetup Worker. They do not contain the production database.
- **Releases:** [iOS 2.7.8](ios/RELEASE-2.7.8.md) · [Android 2.7.8](android/RELEASE-2.7.8.md) · [Version downloads](https://github.com/Douxiaozhu/partner-app/releases) · [Detailed changelog in Simplified Chinese](CHANGELOG.md). This is a source repository with historical downloads, not an App Store or Google Play listing. Device-signed IPAs are not published. Both 2.7.4 regression suites passed; Android signing and the iPhone simulator build were verified; end-to-end sync between two physical phones has not been verified.

---

## 日本語
> **[2.7.12 のプレビュー版](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview)を公開しました。** Xcode プロジェクトと未署名の Android パッケージは公開ページから入手できます。以下は開発当時の記録です。

このブランチには [2.7.12 プレビュー版](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview) 以降の未リリースの再接続修正が含まれます。公開済みの未署名 Android QA パッケージと iPhone Xcode プロジェクトには今回の修正は含まれていません。下の 2.7.8 は以前のプレビュー版です。中国広電（China Broadnet）のテザリング環境での実機 2 台による上書き更新と同期は未検証です。

今回の修正：Android は手動接続チェック時に経路を再選択し、スレッドプール混雑時も既存の制限時間内で再試行します。iPhone は経路の有効期限が切れると匿名のヘルスチェックを行ってからアカウント操作を実行します。[Mac と Android エミュレータの診断ツール](docs/testing/emulator-connection.command) はトンネルを検出すると接続テストを行いません。

### パートナー：ふたりの日々を残す記録アプリ

「パートナー」は iPhone と Android 向けのネイティブアプリです。デートの写真や行き先、その日の出来事を残し、次に会う予定を立てられます。アカウントを連携したあとは、別の共有スペースに切り替えず、いつもの画面で記録を見たり編集したりできます。

### 5つのタブ

| タブ | 主な機能 |
| --- | --- |
| ホーム | 交際日数やデート回数、訪れた場所、次の予定を確認。サマリーカードを選んだり、デートをすぐに記録したり、待ち合わせの位置共有を始めたりできます。 |
| 予定 | デートの予定や、やること、ふたりで叶えたいことを管理。気になるお店や場所を「行きたい場所」に保存し、そこから予定を立てたり、訪問済みにしたりできます。終わった予定は思い出に残せます。 |
| チャット | 連携した相手とメッセージ、写真、音声を送受信できます。実際に表示したメッセージに既読が付きます。バックグラウンドでの通知は遅れる場合があります。 |
| 思い出 | デートをタイムライン、カレンダー、アルバム、統計で振り返る。「足跡」では訪れた場所と関連する記録を確認できます。 |
| ふたり | アカウント連携、言語、表示設定のほか、記念日、日記、タイムカプセル、デートや贈り物の出費、年間の振り返り、端末内のバックアップを扱えます。 |

### はじめ方とプライバシー

1. それぞれアカウントを作成するか、既存のアカウントでログインします。表示名は重複しても構いません。パートナー ID は自分で選ぶ一意の ID で、公的な身分証番号ではありません。通常は ID とパスワードでログインします。
2. 「ふたり」から招待コードを発行し、相手が承認します。双方の同意後、対象の記録は双方向に自動同期されます。アプリの再起動時や、前面で通信が復旧したときに再確認します。OS による一時停止中や強制終了後の即時同期は保証されません。クラウドからの再取得はトラブル時に使います。
3. デートの支出は同期できます。プレゼントの支出、メモ、専用写真は共有の家計簿に入りません。待ち合わせの位置共有は本人が開始し、最長 30 分間です。移動の生データが相手に自動送信されることはありません。個人用の暗号化クラウドバックアップは任意で有効にできます。復元キーは別途保管してください。

### 対応言語・ビルド・配布

iPhone と Android は簡体字中国語、繁体字中国語、英語、日本語、韓国語に対応しています。「ふたり → 設定 → 言語とカラー」で変更できます。入力済みの記録は翻訳・変更されません。

- **iPhone：**[SwiftUI / SwiftData の Xcode プロジェクト](ios/BetweenUs.xcodeproj) を iOS 26 以降の SDK がある Xcode で開きます。シミュレータで試すことができます。実機には自身の署名が必要で、上書き時は同じ Team と Bundle ID を使います。
- **Android：**[Java プロジェクト](android/) を Android Studio で開くか、[ビルドスクリプト](android/build-apk.sh) を使います。最小 API は26です。上書き前にバックアップをとり、パッケージ名と署名証明書を確認してください。
- **サーバー：**[server/](server/) にアカウント、連携、記録同期の過去のソースと、チャット・待ち合わせ用 Worker のスナップショットがあります。本番データベースの内容は含みません。
- **バージョン：**[iOS 2.7.8](ios/RELEASE-2.7.8.md) · [Android 2.7.8](android/RELEASE-2.7.8.md) · [バージョン別ダウンロード](https://github.com/Douxiaozhu/partner-app/releases) · [変更履歴（簡体字中国語）](CHANGELOG.md)。ストア配信ページではなく、端末用に署名された個人向け IPA は公開していません。2.7.4 の回帰チェック、Android の署名検証、iPhone のシミュレータビルドが完了しましたが、2台の実機間での全同期は未検証です。

---

## 한국어
> **[2.7.12 미리보기](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview)가 공개됐어요.** Xcode 프로젝트와 서명되지 않은 Android 패키지는 공개 페이지에서 받으세요. 아래 배포 정보는 개발 당시의 기록이에요.

이 브랜치에는 [2.7.12 미리보기](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview) 이후의 미출시 재연결 수정 사항이 포함되어 있습니다. 기존에 공개된 서명되지 않은 Android QA 키트와 iPhone Xcode 프로젝트에는 이번 수정 사항이 없습니다. 아래 2.7.8 링크는 이전 미리보기입니다. 중국 광전(China Broadnet) 핫스팟에서 실제 기기 두 대의 덮어쓰기 업데이트 및 동기화는 아직 검증되지 않았습니다.

이번 수정: Android에서는 수동 연결 검사 시 경로를 다시 선택하고 스레드 풀이 바쁠 때 기존 제한 시간 내에 재시도합니다. iPhone에서는 경로의 유효 시간이 지나면 계정 요청 전에 익명 상태 확인을 다시 수행합니다. [Mac 및 Android 에뮬레이터 진단 도구](docs/testing/emulator-connection.command)는 터널 감지 시 연결 테스트를 건너뜁니다.

### 연인: 두 사람의 일상을 기록하는 앱

‘연인’은 iPhone과 Android에서 쓸 수 있는 커플 일기 앱입니다. 데이트의 장소와 사진, 그날의 이야기를 남기고 다음 만남을 계획할 수 있습니다. 두 계정을 연결하면 별도의 공유 공간으로 들어갈 필요 없이 평소 쓰던 화면에서 기록을 보고 수정할 수 있습니다.

### 다섯 가지 탭

| 탭 | 주요 기능 |
| --- | --- |
| 홈 | 함께한 날, 데이트 횟수, 가 본 곳과 다음 일정을 확인합니다. 원하는 요약 카드를 고르고, 데이트를 빠르게 기록하거나 만남을 위한 위치 공유를 시작할 수 있습니다. |
| 계획 | 데이트 일정, 할 일과 함께 이루고 싶은 목표를 관리합니다. 가고 싶은 식당이나 장소를 저장해 바로 데이트 일정을 만들고, 다녀온 뒤 방문 완료로 표시할 수 있습니다. 완료한 데이트 계획은 추억으로 남길 수 있습니다. |
| 채팅 | 연결된 상대와 문자, 사진, 음성 메시지를 주고받습니다. 대화에서 실제로 본 메시지만 읽음으로 표시됩니다. 백그라운드 전송은 지연될 수 있습니다. |
| 추억 | 데이트를 타임라인, 달력, 사진첩, 통계로 돌아봅니다. 발자취에서는 방문한 장소와 관련 기록을 볼 수 있습니다. |
| 우리 | 계정, 연결, 언어 및 화면 설정을 관리합니다. 기념일, 일기, 타임캡슐, 데이트와 선물 지출, 연간 돌아보기와 기기 내 백업도 이곳에서 이용할 수 있습니다. |

### 시작하기와 개인정보 보호

1. 각각 계정을 만들거나 기존 계정으로 로그인합니다. 표시 이름은 같아도 됩니다. 연인 ID는 직접 정하는 고유 식별자이며 주민등록번호가 아닙니다. 평소에는 ID와 비밀번호로 로그인합니다.
2. **우리** 탭에서 초대 코드를 만들고 상대가 수락하면 됩니다. 두 사람 모두 동의하면 공유 대상 기록이 양쪽에 자동으로 동기화됩니다. 앱을 다시 열거나 앱을 사용하는 중에 연결이 돌아오면 다시 확인합니다. 시스템이 앱을 일시 중지했거나 강제 종료한 상태에서는 실시간 동기화를 보장하지 않습니다. 클라우드 기록을 처음부터 다시 받는 기능은 문제 해결용입니다.
3. 데이트 지출은 동기화할 수 있습니다. 선물 지출, 메모와 선물 전용 사진은 공유 가계부에서 제외됩니다. 만남 위치는 본인이 직접 켜면 최대 30분간 공유됩니다. 원본 이동 기록은 상대에게 자동으로 공유되지 않습니다. 개인 암호화 클라우드 백업은 별도로 켜야 합니다. 복구 키는 따로 보관하세요.

### 지원 언어, 빌드 및 다운로드

iPhone과 Android 모두 중국어 간체·번체, 영어, 일본어, 한국어를 지원합니다. **우리 → 설정 → 언어 및 색상**에서 변경할 수 있으며 이미 입력한 기록은 번역되거나 바뀌지 않습니다.

- **iPhone:** iOS 26 이상 SDK가 설치된 Xcode에서 [SwiftUI / SwiftData 프로젝트](ios/BetweenUs.xcodeproj)를 엽니다. 시뮬레이터에서 먼저 실행할 수 있고, 실제 기기에 설치하려면 직접 서명해야 합니다. 기존 앱을 업데이트할 때는 같은 팀과 번들 ID를 사용하세요.
- **Android:** Android Studio에서 [Java 프로젝트](android/)를 열거나 [빌드 스크립트](android/build-apk.sh)를 사용합니다. 최소 버전은 API 26입니다. 이전 앱에 덮어쓰기 전에 백업하고 패키지 이름과 서명 인증서를 확인하세요.
- **서버:** [server/](server/)에는 계정, 연결, 기록 동기화의 이전 소스와 채팅·만남 위치 기능의 Worker 스냅샷이 있습니다. 운영 데이터베이스는 포함하지 않습니다.
- **버전:** [iOS 2.7.8](ios/RELEASE-2.7.8.md) · [Android 2.7.8](android/RELEASE-2.7.8.md) · [버전별 다운로드](https://github.com/Douxiaozhu/partner-app/releases) · [변경 이력(중국어 간체)](CHANGELOG.md). 앱 스토어 등록 페이지가 아니며 개인 기기용으로 서명된 IPA는 공개하지 않습니다. 2.7.4는 회귀 검사, Android 서명과 iPhone 시뮬레이터 빌드를 확인했지만 두 대의 실제 휴대전화 사이의 전체 동기화는 검증하지 않았습니다.


[iPhone 2.6.8 · Screenshots / 界面截图](docs/screenshots/ios-2.6.8/README.md) · [Release notes / 版本说明](ios/RELEASE-2.6.8.md)
