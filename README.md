# 伴侣 · Partner

[简体中文](#简体中文) · [繁體中文](#繁體中文) · [English](#english) · [日本語](#日本語) · [한국어](#한국어)

[维护与贡献 / Contributing](CONTRIBUTING.md) · [软件许可 / MIT](LICENSE) · [授权范围 / Licensing scope](LICENSING.md)

> **预览版下载 / Preview downloads:** [GitHub Releases](https://github.com/Douxiaozhu/partner-app/releases)
> **最新源码 / Latest source / 最新原始碼 / 最新ソース / 최신 소스:** iOS · Android **2.7.8**. [五语更新说明 / Release notes](ios/RELEASE-2.7.8.md) · [发行版 / Releases](https://github.com/Douxiaozhu/partner-app/releases).
> 安卓请下载具名 APK；iPhone 请下载具名 Xcode ZIP，在 Mac 上自行签名安装（不是 IPA）。
> The tagged source and the named downloads serve different purposes. Choose the APK for Android, or the Xcode ZIP for signing on a Mac.

| 想找什么 / Start here | 入口 / Link |
| --- | --- |
| 项目界面 / Screenshots | [iPhone 2.6.8 · 三张演示截图](docs/screenshots/ios-2.6.8/README.md) |
| 完整版本史 / Changelog | [CHANGELOG.md](CHANGELOG.md) |
| 独立发行版 / Releases | [GitHub Releases](https://github.com/Douxiaozhu/partner-app/releases) |
| 维护、构建与贡献 / Contribute | [CONTRIBUTING.md](CONTRIBUTING.md) |

## 简体中文

**版本与截图：** 主分支按顺序保留 2.7 系列的客户端源码和近期稳定性修改。请在发行页下载具名 APK 或 Xcode 工程；跨两台真机的同步还未验证。

**两个人的日常，记在同一本手帐里。**

「伴侣」是一款原生 iPhone 和 Android 情侣手帐。从记录在一起的时间、一次约会和一笔开支，到安排下次见面、回顾照片和走过的路。双方各用自己的账号，绑定后，不必切换到另一个「共同空间」，直接在原来的页面查看和编辑同步记录。

| 从这里开始 | 链接 |
| --- | --- |
| 看完整更新史：从「我们的时光」初版到 2.7.8 | [CHANGELOG.md](CHANGELOG.md) |
| 看当前版本改动 | [iOS 2.7.8](ios/RELEASE-2.7.8.md) · [Android 2.7.8](android/RELEASE-2.7.8.md) |
| 下历史源码和安卓安装包 | [按版本下载](https://github.com/Douxiaozhu/partner-app/releases) · [历史总归档](https://github.com/Douxiaozhu/partner-app/releases/tag/history-archive-2026-12-14) · [逐文件下载索引](https://github.com/Douxiaozhu/partner-app/releases/download/history-archive-2026-12-14/VERSION-INDEX.md) |

**支持语言：** iPhone 和安卓均支持简体中文、繁體中文、English、日本語和한국어。在「我们 → 设置 → 语言与颜色」切换；不会翻译或改写已保存的手帐。

## 五个页面

- **首页**：恋爱天数、约会和足迹统计、自选摘要、近期计划、快速记约会，以及「定位 → 约会碰面」。
- **计划**：安排约会、管理愿望和待办；在「想去」提前收藏餐厅和地点，从收藏直接安排约会，去过后可以打勾。完成约会计划后可转成回忆。
- **聊天**：绑定双方收发加密文字；看到对方的消息后才标记已读。此版不承诺后台推送。
- **回忆**：约会时间线、日历、照片、统计与足迹；可以回看去过的地点和关联约会。
- **我们**：账号、绑定、设置、约会与礼物支出、纪念日、日记、年度回顾、时光胶囊及本地备份。

## 第一次使用

1. 两个人分别注册或登录自己的账号。
2. 在「我们」进入绑定，一方生成绑定码，另一方确认。
3. 绑定后继续在原来的首页、计划和回忆里记东西。不需要再找一个共享空间，也不用每次手动同步。

## 同步与隐私

- 新安装可创建账号或登录：可重名的是显示名，唯一的是自选「伴侣 ID」，不是身份证号。日常使用 ID + 密码，旧账号另保留恢复入口。
- 双方同意绑定后，当前版本会自动尝试上传和接收共享手帐；前台重新联网或重新打开会再检查。无需日常手动点同步。系统暂停或强制退出后不保证后台实时更新。「从头接收云端记录」是排障入口。
- 各自管理显示名和头像；礼物开销、相关备注和仅属于礼物的照片不进入共享账本和共享统计。约会支出与礼物支出不同，约会支出可同步。系统权限和设备设置不会被对方的设备改写。
- 碰面位置须本人开启，最长 30 分钟。单独开启的约会足迹在前台约每 5 分钟尝试采样；原始点只留本机，只有手动选作约会地点的点进入手帐。

## 源码与安装

| 部分 | 路径与使用方式 |
| --- | --- |
| iPhone | [ios/](ios/)：Swift、SwiftUI、SwiftData。用包含 iOS 26 或更新 SDK 的 Xcode 打开 [BetweenUs.xcodeproj](ios/BetweenUs.xcodeproj)。模拟器可直接选设备运行；真机须自行签名，已有安装需沿用 Team 与 Bundle ID。 |
| Android | [android/](android/)：原生 Java，最低 API 26。可用 Android Studio 或项目的 [构建脚本](android/build-apk.sh)。历史包有多个应用 ID 和签名渠道，不能只凭版本号覆盖。升级前先导出备份。 |
| 服务端 | [server/](server/)：包含账号、绑定和手帐同步历史源码归档，以及聊天／碰面定位 Worker 快照。历史归档不等于对当前线上环境做了镜像，也不含线上数据库。 |

iOS 和 Android 子目录里较旧的 README 是历史构建说明；当前改动见 2.7.8 的五语说明；下载请使用发行页上的具名附件。公开仓库不等于 App Store 或 Google Play 上架。历史安卓安装包放在 Releases，不在主分支；真实手帐、个人开发签名 IPA 和签名私钥不在公开下载中。

**验证边界：**版本史区分了源码、构建、模拟器与真机。2.7.4 两端回归通过，安卓已校验签名、iPhone 完成模拟器构建；两台真实手机之间的完整同步未验证。原创客户端代码按 MIT 授权；图标、第三方文件和历史包不随之重新授权，详见[授权范围](LICENSING.md)。

---

## 繁體中文

**版本與截圖：** 主分支依序保留 2.7 系列的用戶端原始碼和近期穩定性修改。請從發行頁下載具名 APK 或 Xcode 專案；尚未驗證兩部實機之間的同步。

### 伴侶：兩個人的生活手帳

從第一次約會到下一次見面，把時間、地點、照片和想做的事留在同一本手帳。兩人各用自己的帳號，配對後仍在熟悉的頁面看見彼此的更新，不必另外開啟「共同空間」。

### 五個主要頁面

| 頁面 | 可以做什麼 |
| --- | --- |
| 首頁 | 看交往天數、約會次數和到訪地點，選擇摘要卡片；快速記約會、查看下次行程，也能開啟碰面定位。 |
| 計畫 | 安排約會、追蹤願望和待辦；在「想去」先收藏餐廳和地點，可從收藏直接安排約會，去過後打勾。完成的約會計畫可轉成回憶。 |
| 聊天 | 和已配對的另一半傳送加密文字，實際看到訊息才標記已讀；此版本不保證背景推播。 |
| 回憶 | 透過時間軸、日曆、相簿和統計回顧約會；在足跡查看到訪地點及相關記錄。 |
| 我們 | 管理帳號、配對、語言和外觀；查看紀念日、日記、時光膠囊、年度回顧、約會與禮物支出，並匯出本機備份。 |

### 開始使用與隱私

1. 建立自己的帳號或登入。顯示名稱可以重複；伴侶 ID 是自選的唯一識別碼，不是身分證號。平常用 ID 和密碼登入。
2. 在「我們」開啟配對，產生邀請碼並由另一半確認。雙方同意後，共享手帳會自動雙向同步；重新開啟 App 或在前景恢復連線時會再檢查。系統暫停或強制關閉後不保證即時更新。從頭接收雲端記錄只用於排除同步問題。
3. 暱稱與頭像由本人管理。約會支出可同步；禮物支出、備註和專屬照片不進共享帳本或統計。碰面位置需本人開啟，最長 30 分鐘；另行開啟的約會足跡約每五分鐘在前景嘗試採樣，原始座標留在本機，只有手動選成約會地點才會同步。

### 語言、安裝與下載

iPhone 和 Android 都支援簡體中文、繁體中文、英文、日文和韓文。到「我們 → 設定 → 語言與顏色」切換，不會翻譯、改寫既有記錄。

- **iPhone：**[原生 SwiftUI / SwiftData 工程](ios/BetweenUs.xcodeproj)，需要含 iOS 26 或以上 SDK 的 Xcode。模擬器可先跑；實機需自行簽署，覆蓋舊版須沿用 Team 和 Bundle ID。
- **Android：**[原生 Java 工程](android/) 最低 API 26，可用 Android Studio 或 [建置腳本](android/build-apk.sh)。舊 APK 的套件名稱與簽章不同時，請勿覆蓋；先匯出備份。
- **後端：**[server/](server/) 含帳號、配對、同步服務的歷史原始碼，以及聊天與碰面定位 Worker 快照；不包括線上資料庫。
- **版本：**[2.7.8 iOS](ios/RELEASE-2.7.8.md) · [2.7.8 Android](android/RELEASE-2.7.8.md) · [各版下載](https://github.com/Douxiaozhu/partner-app/releases) · [詳細更新史（簡體中文）](CHANGELOG.md)。這是原始碼與歷史版本頁，不是 App Store 或 Google Play 上架；個人簽署的 IPA 不公開。2.7.4 的回歸檢查通過，Android 簽章已核對，iPhone 完成模擬器建置，尚未驗證兩支實機之間的完整同步流程。

---

## English

**Versions and screenshots:** The main branch records the 2.7 client snapshots and the recent stability updates in order. Download the named APK or Xcode project from Releases. Sync between two physical devices has not been verified.

### Partner: a journal for two

Partner is a native iPhone and Android app for recording your relationship as it happens. Keep photos and practical details from a date, plan your next outing, and see the places you’ve visited over time. Once you pair your accounts, read and edit the shared journal in the same screens you already use. There’s no separate shared workspace to keep opening.

### What you can do

| Tab | What it’s for |
| --- | --- |
| Home | See your days together, date and place counts, and upcoming plans. Choose which summary cards to show, log a date quickly, or start meetup location sharing. |
| Plans | Arrange dates, keep to-dos, and track wishes. Save restaurants and other places to your visit list, use a saved place to start a date plan, and mark it visited afterward. Turn a completed date plan into a memory. |
| Chat | Send encrypted text messages to your paired partner. A message is marked as read only when they see it; this version does not promise background push notifications. |
| Memories | Revisit dates in a timeline, calendar, album, or statistics view. Open Footprints to see places you’ve visited and the dates linked to them. |
| Us | Manage your account, pairing, language, appearance, anniversaries, diary, time capsules, spending, year-in-review reports, and local backups. |

### Getting started and privacy

1. Create an account or sign in. Display names can be reused. Your Partner ID is a unique identifier you choose, not a government ID. For routine sign-in, use your Partner ID and password.
2. Open pairing under **Us**, generate an invite, and have your partner accept it. After both agree, eligible journal entries sync both ways automatically. The app checks again when reopened or back online in the foreground. Sync isn’t guaranteed while the system suspends the app or after a force-quit. A full cloud replay is for troubleshooting, not everyday use.
3. Each person manages their own name and avatar. Date expenses can sync; gift expenses, gift notes, and gift-only photos stay out of the shared journal and its totals. Meetup location sharing requires your explicit action and lasts at most 30 minutes. If you enable date footprints separately, the app attempts a foreground sample about every five minutes. Raw points stay on your device; only a point you choose as a date location becomes part of the journal.

### Languages, builds, and releases

Both apps support Simplified Chinese, Traditional Chinese, English, Japanese, and Korean. Choose a language under **Us → Settings → Language & Color**. Existing journal text is not translated or rewritten.

- **iPhone:** Open the [SwiftUI / SwiftData project](ios/BetweenUs.xcodeproj) in Xcode with the iOS 26 SDK or later. Run on a simulator first, or sign the app for your own device. To update an existing installation, keep the same signing team and bundle ID.
- **Android:** Open the [native Java project](android/) in Android Studio or use the [build script](android/build-apk.sh). The minimum is API 26. Back up first and check the package name and signing certificate before installing over an older APK.
- **Backend:** [Server archives](server/) contain historical account, pairing, and journal-sync code and a snapshot of the chat/meetup Worker. They do not contain the production database.
- **Releases:** [iOS 2.7.8](ios/RELEASE-2.7.8.md) · [Android 2.7.8](android/RELEASE-2.7.8.md) · [Version downloads](https://github.com/Douxiaozhu/partner-app/releases) · [Detailed changelog in Simplified Chinese](CHANGELOG.md). This is a source repository with historical downloads, not an App Store or Google Play listing. Device-signed IPAs are not published. Both 2.7.4 regression suites passed; Android signing and the iPhone simulator build were verified; end-to-end sync between two physical phones has not been verified.

---

## 日本語

**バージョンと画面例：** main ブランチでは 2.7 シリーズのクライアントソースと最近の安定性修正を順に確認できます。Releases から名前付きの APK または Xcode プロジェクトを取得してください。2 台の実機間の同期は未検証です。

### パートナー：ふたりの日々を残す記録アプリ

「パートナー」は iPhone と Android 向けのネイティブアプリです。デートの写真や行き先、その日の出来事を残し、次に会う予定を立てられます。アカウントを連携したあとは、別の共有スペースに切り替えず、いつもの画面で記録を見たり編集したりできます。

### 5つのタブ

| タブ | 主な機能 |
| --- | --- |
| ホーム | 交際日数やデート回数、訪れた場所、次の予定を確認。サマリーカードを選んだり、デートをすぐに記録したり、待ち合わせの位置共有を始めたりできます。 |
| 予定 | デートの予定や、やること、ふたりで叶えたいことを管理。気になるお店や場所を「行きたい場所」に保存し、そこから予定を立てたり、訪問済みにしたりできます。終わった予定は思い出に残せます。 |
| チャット | 連携した相手と暗号化されたテキストを送受信。相手が実際にメッセージを見たときに既読が付きます。バックグラウンドでのプッシュ通知は保証していません。 |
| 思い出 | デートをタイムライン、カレンダー、アルバム、統計で振り返る。「足跡」では訪れた場所と関連する記録を確認できます。 |
| ふたり | アカウント連携、言語、表示設定のほか、記念日、日記、タイムカプセル、デートや贈り物の出費、年間の振り返り、端末内のバックアップを扱えます。 |

### はじめ方とプライバシー

1. それぞれアカウントを作成するか、既存のアカウントでログインします。表示名は重複しても構いません。パートナー ID は自分で選ぶ一意の ID で、公的な身分証番号ではありません。通常は ID とパスワードでログインします。
2. 「ふたり」から招待コードを発行し、相手が承認します。双方の同意後、対象の記録は双方向に自動同期されます。アプリの再起動時や、前面で通信が復旧したときに再確認します。OS による一時停止中や強制終了後の即時同期は保証されません。クラウドからの再取得はトラブル時に使います。
3. 表示名とプロフィール写真は各自が管理します。デートの出費は同期できますが、贈り物の費用・メモ・専用写真は共有記録や集計に含めません。待ち合わせの位置共有は本人が開始し、最長30分です。別途有効にした足跡は、前面で約5分ごとに位置取得を試みます。取得した点は端末内に残り、手動でデート場所に選んだ点だけが記録に入ります。

### 対応言語・ビルド・配布

iPhone と Android は簡体字中国語、繁体字中国語、英語、日本語、韓国語に対応しています。「ふたり → 設定 → 言語とカラー」で変更できます。入力済みの記録は翻訳・変更されません。

- **iPhone：**[SwiftUI / SwiftData の Xcode プロジェクト](ios/BetweenUs.xcodeproj) を iOS 26 以降の SDK がある Xcode で開きます。シミュレータで試すことができます。実機には自身の署名が必要で、上書き時は同じ Team と Bundle ID を使います。
- **Android：**[Java プロジェクト](android/) を Android Studio で開くか、[ビルドスクリプト](android/build-apk.sh) を使います。最小 API は26です。上書き前にバックアップをとり、パッケージ名と署名証明書を確認してください。
- **サーバー：**[server/](server/) にアカウント、連携、記録同期の過去のソースと、チャット・待ち合わせ用 Worker のスナップショットがあります。本番データベースの内容は含みません。
- **バージョン：**[iOS 2.7.8](ios/RELEASE-2.7.8.md) · [Android 2.7.8](android/RELEASE-2.7.8.md) · [バージョン別ダウンロード](https://github.com/Douxiaozhu/partner-app/releases) · [変更履歴（簡体字中国語）](CHANGELOG.md)。ストア配信ページではなく、端末用に署名された個人向け IPA は公開していません。2.7.4 の回帰チェック、Android の署名検証、iPhone のシミュレータビルドが完了しましたが、2台の実機間での全同期は未検証です。

---

## 한국어

**버전과 화면 예시:** main 브랜치에서 2.7 클라이언트 소스와 최근 안정성 변경를 순서대로 볼 수 있습니다. Releases에서 파일명이 표시된 APK 또는 Xcode 프로젝트를 받으세요. 실제 기기 두 대 사이의 동기화는 아직 검증하지 않았습니다.

### 연인: 두 사람의 일상을 기록하는 앱

‘연인’은 iPhone과 Android에서 쓸 수 있는 커플 일기 앱입니다. 데이트의 장소와 사진, 그날의 이야기를 남기고 다음 만남을 계획할 수 있습니다. 두 계정을 연결하면 별도의 공유 공간으로 들어갈 필요 없이 평소 쓰던 화면에서 기록을 보고 수정할 수 있습니다.

### 다섯 가지 탭

| 탭 | 주요 기능 |
| --- | --- |
| 홈 | 함께한 날, 데이트 횟수, 가 본 곳과 다음 일정을 확인합니다. 원하는 요약 카드를 고르고, 데이트를 빠르게 기록하거나 만남을 위한 위치 공유를 시작할 수 있습니다. |
| 계획 | 데이트 일정, 할 일과 함께 이루고 싶은 목표를 관리합니다. 가고 싶은 식당이나 장소를 저장해 바로 데이트 일정을 만들고, 다녀온 뒤 방문 완료로 표시할 수 있습니다. 완료한 데이트 계획은 추억으로 남길 수 있습니다. |
| 채팅 | 연결된 상대와 암호화된 문자 메시지를 주고받습니다. 상대가 메시지를 실제로 봤을 때 읽음으로 표시되며, 이 버전은 백그라운드 푸시 알림을 보장하지 않습니다. |
| 추억 | 데이트를 타임라인, 달력, 사진첩, 통계로 돌아봅니다. 발자취에서는 방문한 장소와 관련 기록을 볼 수 있습니다. |
| 우리 | 계정, 연결, 언어 및 화면 설정을 관리합니다. 기념일, 일기, 타임캡슐, 데이트와 선물 지출, 연간 돌아보기와 기기 내 백업도 이곳에서 이용할 수 있습니다. |

### 시작하기와 개인정보 보호

1. 각각 계정을 만들거나 기존 계정으로 로그인합니다. 표시 이름은 같아도 됩니다. 연인 ID는 직접 정하는 고유 식별자이며 주민등록번호가 아닙니다. 평소에는 ID와 비밀번호로 로그인합니다.
2. **우리** 탭에서 초대 코드를 만들고 상대가 수락하면 됩니다. 두 사람 모두 동의하면 공유 대상 기록이 양쪽에 자동으로 동기화됩니다. 앱을 다시 열거나 앱을 사용하는 중에 연결이 돌아오면 다시 확인합니다. 시스템이 앱을 일시 중지했거나 강제 종료한 상태에서는 실시간 동기화를 보장하지 않습니다. 클라우드 기록을 처음부터 다시 받는 기능은 문제 해결용입니다.
3. 이름과 프로필 사진은 각자 관리합니다. 데이트 지출은 동기화할 수 있지만 선물 지출, 메모와 선물 전용 사진은 공유 기록과 합계에서 제외됩니다. 만남용 위치 공유는 본인이 직접 시작해야 하며 최장 30분입니다. 별도로 발자취를 켜면 앱을 사용하는 동안 약 5분마다 위치를 가져오려고 시도합니다. 원본 위치 정보는 기기에 남고, 사용자가 데이트 장소로 선택한 위치만 기록에 들어갑니다.

### 지원 언어, 빌드 및 다운로드

iPhone과 Android 모두 중국어 간체·번체, 영어, 일본어, 한국어를 지원합니다. **우리 → 설정 → 언어 및 색상**에서 변경할 수 있으며 이미 입력한 기록은 번역되거나 바뀌지 않습니다.

- **iPhone:** iOS 26 이상 SDK가 설치된 Xcode에서 [SwiftUI / SwiftData 프로젝트](ios/BetweenUs.xcodeproj)를 엽니다. 시뮬레이터에서 먼저 실행할 수 있고, 실제 기기에 설치하려면 직접 서명해야 합니다. 기존 앱을 업데이트할 때는 같은 팀과 번들 ID를 사용하세요.
- **Android:** Android Studio에서 [Java 프로젝트](android/)를 열거나 [빌드 스크립트](android/build-apk.sh)를 사용합니다. 최소 버전은 API 26입니다. 이전 앱에 덮어쓰기 전에 백업하고 패키지 이름과 서명 인증서를 확인하세요.
- **서버:** [server/](server/)에는 계정, 연결, 기록 동기화의 이전 소스와 채팅·만남 위치 기능의 Worker 스냅샷이 있습니다. 운영 데이터베이스는 포함하지 않습니다.
- **버전:** [iOS 2.7.8](ios/RELEASE-2.7.8.md) · [Android 2.7.8](android/RELEASE-2.7.8.md) · [버전별 다운로드](https://github.com/Douxiaozhu/partner-app/releases) · [변경 이력(중국어 간체)](CHANGELOG.md). 앱 스토어 등록 페이지가 아니며 개인 기기용으로 서명된 IPA는 공개하지 않습니다. 2.7.4는 회귀 검사, Android 서명과 iPhone 시뮬레이터 빌드를 확인했지만 두 대의 실제 휴대전화 사이의 전체 동기화는 검증하지 않았습니다.


[iPhone 2.6.8 · Screenshots / 界面截图](docs/screenshots/ios-2.6.8/README.md) · [Release notes / 版本说明](ios/RELEASE-2.6.8.md)
