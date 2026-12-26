<img src="../docs/catalog/partner.svg" width="100%" alt="伴侣 · Partner — 两个人的日常，记在同一本手帐里。">

<p align="center">
  <a href="#zh-cn">简体中文</a> · <a href="#zh-tw">繁體中文</a> · <a href="#en">English</a> · <a href="#ja">日本語</a> · <a href="#ko">한국어</a>
</p>

<p align="center">
  <a href="https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview"><b>预览 2.7.12</b></a> · <a href="https://github.com/Douxiaozhu/partner-app/tree/archive/v2.7.26-source"><b>源码 2.7.26</b></a> · <a href="../docs/catalog/README.md"><b>全部版本</b></a>
</p>

<a name="zh-cn"></a>

# 伴侣 · Partner

一人用 iPhone，另一人用 Android，也能一起写手帐。从「想去」里挑一家店，定好下次见面的日子。约会结束后，照片、足迹和那天的故事都能从日历里找回来。

| 见面计划 | 共同回忆 | 个人空间 |
| :--- | :--- | :--- |
| 收藏餐厅，安排约会和纪念日。 | 互发消息，把照片留在共同相册。 | 单独管理礼物开销和私人备份。 |

## 选一个版本

| 平台 | 公开预览 2.7.12 | 内测源码 2.7.26 |
| :--- | :--- | :--- |
| **iPhone** | [Xcode ZIP · 51](https://github.com/Douxiaozhu/partner-app/releases/download/v2.7.12-preview/Partner-iPhone-2.7.12-51-Xcode-QA.zip) | [说明 · 65](https://github.com/Douxiaozhu/partner-app/blob/189f5750a73600605d9ab41391ec10fffa6fcca1/ios/RELEASE-2.7.26.md) |
| **Android** | [未签名 ZIP · 55](https://github.com/Douxiaozhu/partner-app/releases/download/v2.7.12-preview/Partner-Huawei-2.7.12-preview-55-unsigned-QA.zip) | [说明 · 69](https://github.com/Douxiaozhu/partner-app/blob/189f5750a73600605d9ab41391ec10fffa6fcca1/android/RELEASE-2.7.26.md) |

支持 iOS 26+ 和 Android 8.0+，包括可安装 APK 的华为设备。

**已经装过伴侣？** 先备份手帐，单独保存恢复密钥。iPhone 需要在 Mac 上用原 Team 和 Bundle ID 签名。Android 需用原包名和原签名，未签名包不能直接安装。遇到签名冲突请保留旧应用，也请勿用旧版覆盖新版。

[各版变化与源码 ZIP](../docs/catalog/README.md) · [按平台查找附件](../docs/catalog/downloads.md) · [核对文件 SHA-256](../docs/catalog/assets.csv)

## 两个人怎么开始

1. 双方各自登录，在「我们」里用绑定码配对。已经绑定过的账号先核对原来的伴侣。
2. 确认要合并的记录并开启共享。两台手机保持前台，试着在一端新建一条虚构约会，在另一端修改，检查两边是否都更新。
3. 收不到更新时，在登录页或账号页点「检查同步连接」。检查通过只代表入口可达，仍需用一次双向修改确认同步。

位置分享由本人主动开启，最长 30 分钟。私人礼物的开销、备注和专属照片不进入共同账本。换机前请保留独立备份。

<details>
<summary>查看三张界面示例 · iPhone 2.6.8</summary>

| 聊天首页 | 双人对话 | 共同相册 |
| :---: | :---: | :---: |
| <img src="../docs/screenshots/ios-2.6.8/hub.jpg" width="220" alt="聊天和共享相册入口"> | <img src="../docs/screenshots/ios-2.6.8/chat.jpg" width="220" alt="示例对话"> | <img src="../docs/screenshots/ios-2.6.8/album.jpg" width="220" alt="相册里的六张示例图"> |

[这组截图](../docs/screenshots/ios-2.6.8/README.md)在模拟器中使用虚构数据拍摄，展示的是较早版本。

</details>

## 内测版有哪些变化

**以下功能收录在 2.7.26 内测源码中。** [查看完整改动](https://github.com/Douxiaozhu/partner-app/blob/189f5750a73600605d9ab41391ec10fffa6fcca1/CHANGELOG.md) · [对比 2.7.25](https://github.com/Douxiaozhu/partner-app/compare/ef2ccb70f4ad15b7d4e985cdb3bc092bfa021e36...189f5750a73600605d9ab41391ec10fffa6fcca1)

- **共享与聊天**　在「共享」里打开 AI 聊天。右滑查看全屏历史，可搜索、置顶和重命名。约会方案由自己决定是否加入计划。
- **图片问答**　[DeepSeek 测试接口](https://github.com/Douxiaozhu/partner-app/blob/189f5750a73600605d9ab41391ec10fffa6fcca1/server/ai/DEEPSEEK.md)需单独配置。公开源码默认模拟，不附服务密钥或私有授权。联网测试请用公开问题和虚构图片。
- **经期追踪**　[记录与估算](https://github.com/Douxiaozhu/partner-app/blob/189f5750a73600605d9ab41391ec10fffa6fcca1/docs/testing/cycle-tracking.md)在本机完成，共享由记录本人开启。每次选择联网解读都需同意，只发送分组统计。经期记录不在手帐备份内，估算不能用于诊断或避孕。

## 开发与反馈

[构建指南](../CONTRIBUTING.md) · [iOS](../ios/README.md) · [Android](../android/README.md) · [自动检查](https://github.com/Douxiaozhu/partner-app/actions/workflows/checks.yml) · [双机验收](../docs/testing/paired-acceptance.md) · [离线手帐互测](../docs/testing/interop/README.md) · [聊天互测](../docs/testing/contact-interop/README.md)

[报告问题](https://github.com/Douxiaozhu/partner-app/issues/new/choose)时请写明平台、系统、版本、构建号和复现步骤。公开讨论请使用虚构数据，去掉账号、照片、聊天、健康记录、坐标、密钥及原始日志。

---

<a name="zh-tw"></a>

## 繁體中文

**伴侶是兩個人一起寫的生活手帳。** 在 iPhone 和 Android 上規劃約會、分享照片、回顧足跡。雙方確認配對與共享後即可同步，私人禮物支出保留在自己的帳本。

[公開預覽版 2.7.12](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview)提供 Xcode 專案和未簽署的 Android 體驗包。升級前請備份，沿用原本的簽署身分。[內測原始碼 2.7.26](https://github.com/Douxiaozhu/partner-app/tree/archive/v2.7.26-source)包含聊天、圖片問答與經期追蹤。AI 預設使用模擬模式，經期資料需自行開啟共享。[瀏覽所有版本](../docs/catalog/README.md)

<a name="en"></a>

## English

**Partner is a shared journal for two.** Plan a date on an iPhone, add photos on Android, and revisit the day together. Pair both accounts and confirm sharing to sync the journal. Private gift expenses stay out of the shared ledger.

The [2.7.12 preview](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview) includes an Xcode project and an unsigned Android package. Back up first and keep your existing signing identity. [2.7.26 test source](https://github.com/Douxiaozhu/partner-app/tree/archive/v2.7.26-source) adds AI chat, image questions and on-device cycle estimates. AI uses a mock provider by default. Cycle sharing requires opt-in. [All versions](../docs/catalog/README.md) · [Downloads](../docs/catalog/downloads.md)

<a name="ja"></a>

## 日本語

**パートナーは、ふたりでつくる日記アプリです。** iPhone と Android でデートの予定を立て、写真や訪れた場所を一緒に振り返れます。ペア設定後に共有を有効にすると日記が同期されます。プレゼントの出費は相手に共有されません。

[公開プレビュー 2.7.12](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview)には Xcode プロジェクトと未署名の Android パッケージが含まれます。更新前にバックアップを取り、元の署名を使ってください。[テスト版 2.7.26 のソース](https://github.com/Douxiaozhu/partner-app/tree/archive/v2.7.26-source)では AI チャット、画像についての質問、端末内での月経周期の推定を試せます。AI の初期設定はモックで、周期の共有は任意です。[全バージョン](../docs/catalog/README.md)

<a name="ko"></a>

## 한국어

**연인은 두 사람이 함께 쓰는 일기장입니다.** iPhone과 Android에서 데이트를 계획하고 사진과 다녀온 장소를 함께 돌아볼 수 있어요. 계정을 연결하고 공유에 동의하면 일기가 동기화돼요. 개인 선물 비용은 공유되지 않아요.

[공개 미리보기 2.7.12](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview)에는 Xcode 프로젝트와 서명되지 않은 Android 패키지가 들어 있어요. 업데이트 전에 백업하고 기존 서명을 유지하세요. [테스트용 2.7.26 소스](https://github.com/Douxiaozhu/partner-app/tree/archive/v2.7.26-source)에서는 AI 채팅, 이미지 질문, 기기 내 생리 주기 예측을 지원해요. AI는 기본적으로 모의 응답을 사용하며 주기 공유는 직접 켜야 해요. [전체 버전](../docs/catalog/README.md)

---

[返回顶部 / Back to top](#zh-cn) · [MIT License](../LICENSE) · [图标、第三方文件和历史版本的授权范围 / Licensing scope](../LICENSING.md)
