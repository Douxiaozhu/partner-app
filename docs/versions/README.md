# 伴侣 · Partner 版本索引

[项目介绍 / About](../../README.md) · [公开预览 / Preview](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview) · [测试源码 / QA](#qa) · [历史版本 / History](#history) · [附件清单 / Files](assets.csv)

| 想找什么 | 从这里开始 |
| --- | --- |
| 下载公开预览 | [2.7.12](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview) 提供 iPhone 51 的 Xcode 工程和 Android 55 的未签名体验包，覆盖升级需原签名。 |
| 试用离线 AI 或本机经期追踪 | [2.7.21 源码](https://github.com/Douxiaozhu/partner-app/tree/e3a4de68308a14ecb9fef0298f2b4bf2548fdbb8) · [iOS 构建](../../ios/README.md) · [Android 构建](../../android/README.md)。真实模型默认关闭，源码不含有效的私人邀请。 |
| 找某一版的工程 | [2.7.9 至 2.7.12](#paired) · [2.7.0 至 2.7.8](#chat) · [2.6](#sync) · [2.0 至 2.5](#account) · [1.x](#journal) |
| 核对旧文件 | [128 个公开附件的名称、大小和 SHA-256](assets.csv) · [早期合辑内部清单](https://github.com/Douxiaozhu/partner-app/releases/download/history-archive-2026-12-14/VERSION-INDEX.md) · [详细版本史](../../CHANGELOG.md) |

> 已有手帐请先导出备份，单独保存恢复密钥。建议在备用设备上用虚构数据试旧版。请勿为降级卸载现有应用。早期两端独立编号，iPhone 1.12 对应 Android 2.1。

<details>
<summary>繁體中文 · English · 日本語 · 한국어</summary>

- **繁體中文**　公開預覽版為 2.7.12。2.7.9 至 2.7.11 是雙端原始碼存檔，2.7.13 至 2.7.27 是未發行的測試版。點選組建號查看各平台說明。請先備份，保留原簽章，避免降級。
- **English**　2.7.12 is the public preview. Versions 2.7.9–11 are client source archives and 2.7.13–27 are unreleased tests. Select a build number for platform notes. ZIP links in the source columns contain code only. Back up first, keep your signing identity and avoid downgrading.
- **日本語**　公開プレビューは 2.7.12 です。2.7.9〜11 は両端末のソース、2.7.13〜27 は未リリースのテスト版です。ビルド番号から各端末の説明を開けます。更新前にバックアップを取り、元の署名を使用してください。旧版への上書きは避けてください。
- **한국어**　공개 미리보기는 2.7.12예요. 2.7.9~11은 두 앱의 소스 보관본이고 2.7.13~27은 미출시 테스트 버전이에요. 빌드 번호를 누르면 기기별 안내를 볼 수 있어요. 먼저 백업하고 원래 서명을 유지하세요. 이전 버전으로 덮어쓰지 마세요.

</details>

<a name="qa"></a>

## 2.7.13 – 2.7.27 · 真机测试 / Device tests

当前分支收录 **2.7.27** 的 [iPhone 66](../../ios/RELEASE-2.7.27.md) 与 [Android 70](../../android/RELEASE-2.7.27.md)。更新了首页、共享、编辑按钮和大字号布局。[检查说明](../testing/interface-2.7.27.md)列出了升级时需要核对的操作。线上模型默认关闭。公开仓库不包含内测包标识。

点构建号打开当时的说明。源码链接固定到对应提交。ZIP 只含仓库文件，使用依赖 Git 的打包脚本时请克隆仓库并检出表中提交。授权范围按各版当时的测试设置记录。

| 版本 / Version | iPhone | Android | 变化 / Highlights | 源码 / Source |
| --- | ---: | ---: | --- | --- |
| [2.7.26](https://github.com/Douxiaozhu/partner-app/tree/189f5750a73600605d9ab41391ec10fffa6fcca1) | [65](https://github.com/Douxiaozhu/partner-app/blob/189f5750a73600605d9ab41391ec10fffa6fcca1/ios/RELEASE-2.7.26.md) | [69](https://github.com/Douxiaozhu/partner-app/blob/189f5750a73600605d9ab41391ec10fffa6fcca1/android/RELEASE-2.7.26.md) | 周期分析与 DeepSeek 内测 · Cycle insights and DeepSeek QA | [189f575](https://github.com/Douxiaozhu/partner-app/tree/189f5750a73600605d9ab41391ec10fffa6fcca1) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/189f5750a73600605d9ab41391ec10fffa6fcca1.zip) |
| [2.7.25](https://github.com/Douxiaozhu/partner-app/tree/ef2ccb70f4ad15b7d4e985cdb3bc092bfa021e36) | [64](https://github.com/Douxiaozhu/partner-app/blob/ef2ccb70f4ad15b7d4e985cdb3bc092bfa021e36/ios/RELEASE-2.7.25.md) | [68](https://github.com/Douxiaozhu/partner-app/blob/ef2ccb70f4ad15b7d4e985cdb3bc092bfa021e36/android/RELEASE-2.7.25.md) | 共享标签、全屏历史和搜索 · Shared tab and searchable history | [ef2ccb7](https://github.com/Douxiaozhu/partner-app/tree/ef2ccb70f4ad15b7d4e985cdb3bc092bfa021e36) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/ef2ccb70f4ad15b7d4e985cdb3bc092bfa021e36.zip) |
| [2.7.24](https://github.com/Douxiaozhu/partner-app/tree/a88eb32f42934cac8ece405b0d9ead71a3145788) | [63](https://github.com/Douxiaozhu/partner-app/blob/a88eb32f42934cac8ece405b0d9ead71a3145788/ios/RELEASE-2.7.24.md) | [67](https://github.com/Douxiaozhu/partner-app/blob/a88eb32f42934cac8ece405b0d9ead71a3145788/android/RELEASE-2.7.24.md) | 连接检查和弱网优化 · Connection checks and slow networks | [a88eb32](https://github.com/Douxiaozhu/partner-app/tree/a88eb32f42934cac8ece405b0d9ead71a3145788) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/a88eb32f42934cac8ece405b0d9ead71a3145788.zip) |
| [2.7.23](https://github.com/Douxiaozhu/partner-app/tree/dbe24fff318eb0f76de990fe9059042b60e5fd10) | [62](https://github.com/Douxiaozhu/partner-app/blob/dbe24fff318eb0f76de990fe9059042b60e5fd10/ios/RELEASE-2.7.23.md) | [66](https://github.com/Douxiaozhu/partner-app/blob/dbe24fff318eb0f76de990fe9059042b60e5fd10/android/RELEASE-2.7.23.md) | 图片问答、本机历史和经期共享 · Image questions, history and cycle sharing | [dbe24ff](https://github.com/Douxiaozhu/partner-app/tree/dbe24fff318eb0f76de990fe9059042b60e5fd10) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/dbe24fff318eb0f76de990fe9059042b60e5fd10.zip) |
| [2.7.22](https://github.com/Douxiaozhu/partner-app/tree/87ffea5e75da368200b9d47fb4d2513b458a492c) | [61](https://github.com/Douxiaozhu/partner-app/blob/87ffea5e75da368200b9d47fb4d2513b458a492c/ios/RELEASE-2.7.22.md) | [65](https://github.com/Douxiaozhu/partner-app/blob/87ffea5e75da368200b9d47fb4d2513b458a492c/android/RELEASE-2.7.22.md) | 内测包免登录聊天 · Direct QA chat before sign-in | [87ffea5](https://github.com/Douxiaozhu/partner-app/tree/87ffea5e75da368200b9d47fb4d2513b458a492c) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/87ffea5e75da368200b9d47fb4d2513b458a492c.zip) |
| [2.7.21](https://github.com/Douxiaozhu/partner-app/tree/e3a4de68308a14ecb9fef0298f2b4bf2548fdbb8) | [60](https://github.com/Douxiaozhu/partner-app/blob/e3a4de68308a14ecb9fef0298f2b4bf2548fdbb8/ios/RELEASE-2.7.21.md) | [64](https://github.com/Douxiaozhu/partner-app/blob/e3a4de68308a14ecb9fef0298f2b4bf2548fdbb8/android/RELEASE-2.7.21.md) | 普通问答和上下文追问，共用免费项目配额 · General questions and shared project quota | [e3a4de6](https://github.com/Douxiaozhu/partner-app/tree/e3a4de68308a14ecb9fef0298f2b4bf2548fdbb8) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/e3a4de68308a14ecb9fef0298f2b4bf2548fdbb8.zip) |
| [2.7.20](https://github.com/Douxiaozhu/partner-app/tree/2cf1010c240b1324abb18031ec16878871df1a72) | [59](https://github.com/Douxiaozhu/partner-app/blob/2cf1010c240b1324abb18031ec16878871df1a72/ios/RELEASE-2.7.20.md) | [63](https://github.com/Douxiaozhu/partner-app/blob/2cf1010c240b1324abb18031ec16878871df1a72/android/RELEASE-2.7.20.md) | 可直接发送支持的话题 · One-tap topic chat | [2cf1010](https://github.com/Douxiaozhu/partner-app/tree/2cf1010c240b1324abb18031ec16878871df1a72) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/2cf1010c240b1324abb18031ec16878871df1a72.zip) |
| [2.7.19](https://github.com/Douxiaozhu/partner-app/tree/88f5c8247423b5997cb312d8d345cb9d15d5739a) | [58](https://github.com/Douxiaozhu/partner-app/blob/88f5c8247423b5997cb312d8d345cb9d15d5739a/ios/RELEASE-2.7.19.md) | [62](https://github.com/Douxiaozhu/partner-app/blob/88f5c8247423b5997cb312d8d345cb9d15d5739a/android/RELEASE-2.7.19.md) | 美国私人测试包按设备授权 · Per-install access for US tests | [88f5c82](https://github.com/Douxiaozhu/partner-app/tree/88f5c8247423b5997cb312d8d345cb9d15d5739a) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/88f5c8247423b5997cb312d8d345cb9d15d5739a.zip) |
| [2.7.18](https://github.com/Douxiaozhu/partner-app/tree/e76c963255586a60b9336345a7538658f42d8134) | [57](https://github.com/Douxiaozhu/partner-app/blob/e76c963255586a60b9336345a7538658f42d8134/ios/RELEASE-2.7.18.md) | [61](https://github.com/Douxiaozhu/partner-app/blob/e76c963255586a60b9336345a7538658f42d8134/android/RELEASE-2.7.18.md) | 扩展至美国和日本的手动授权测试 · US and Japan pilot | [e76c963](https://github.com/Douxiaozhu/partner-app/tree/e76c963255586a60b9336345a7538658f42d8134) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/e76c963255586a60b9336345a7538658f42d8134.zip) |
| [2.7.17](https://github.com/Douxiaozhu/partner-app/tree/009ac9810ea0b3dce795ba7f63f9d73aecbf6701) | [56](https://github.com/Douxiaozhu/partner-app/blob/009ac9810ea0b3dce795ba7f63f9d73aecbf6701/ios/RELEASE-2.7.17.md) | [60](https://github.com/Douxiaozhu/partner-app/blob/009ac9810ea0b3dce795ba7f63f9d73aecbf6701/android/RELEASE-2.7.17.md) | 日本限定的免费话题问答 · Japan topic pilot | [009ac98](https://github.com/Douxiaozhu/partner-app/tree/009ac9810ea0b3dce795ba7f63f9d73aecbf6701) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/009ac9810ea0b3dce795ba7f63f9d73aecbf6701.zip) |
| [2.7.16](https://github.com/Douxiaozhu/partner-app/tree/beff48e40318040db2bcdaa6e13d0c5910aef804) | [55](https://github.com/Douxiaozhu/partner-app/blob/beff48e40318040db2bcdaa6e13d0c5910aef804/ios/RELEASE-2.7.16.md) | [59](https://github.com/Douxiaozhu/partner-app/blob/beff48e40318040db2bcdaa6e13d0c5910aef804/android/RELEASE-2.7.16.md) | 本机聊天、追问和草稿 · On-device chat and drafts | [beff48e](https://github.com/Douxiaozhu/partner-app/tree/beff48e40318040db2bcdaa6e13d0c5910aef804) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/beff48e40318040db2bcdaa6e13d0c5910aef804.zip) |
| [2.7.15](https://github.com/Douxiaozhu/partner-app/tree/4b3721149dbc5fa33909895171cc6f419b245535) | [54](https://github.com/Douxiaozhu/partner-app/blob/4b3721149dbc5fa33909895171cc6f419b245535/ios/RELEASE-2.7.15.md) | [58](https://github.com/Douxiaozhu/partner-app/blob/4b3721149dbc5fa33909895171cc6f419b245535/android/RELEASE-2.7.15.md) | 本机经期记录和估算 · Private cycle tracking | [4b37211](https://github.com/Douxiaozhu/partner-app/tree/4b3721149dbc5fa33909895171cc6f419b245535) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/4b3721149dbc5fa33909895171cc6f419b245535.zip) |
| [2.7.14](https://github.com/Douxiaozhu/partner-app/tree/c072d8048e73f1b33ef318ce0d6a598d3b525fba) | [53](https://github.com/Douxiaozhu/partner-app/blob/c072d8048e73f1b33ef318ce0d6a598d3b525fba/ios/RELEASE-2.7.14.md) | [57](https://github.com/Douxiaozhu/partner-app/blob/c072d8048e73f1b33ef318ce0d6a598d3b525fba/android/RELEASE-2.7.14.md) | 登录前离线体验、约会时长 · Offline ideas before sign-in | [c072d80](https://github.com/Douxiaozhu/partner-app/tree/c072d8048e73f1b33ef318ce0d6a598d3b525fba) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/c072d8048e73f1b33ef318ce0d6a598d3b525fba.zip) |
| [2.7.13](https://github.com/Douxiaozhu/partner-app/tree/3971ce44fe074f691e962d12c24641ae9c8db316) | [52](https://github.com/Douxiaozhu/partner-app/blob/3971ce44fe074f691e962d12c24641ae9c8db316/ios/RELEASE-2.7.13.md) | [56](https://github.com/Douxiaozhu/partner-app/blob/3971ce44fe074f691e962d12c24641ae9c8db316/android/RELEASE-2.7.13.md) | 整合重连修复与约会、餐饮、文案和回忆助手 · Reconnection and local ideas | [3971ce4](https://github.com/Douxiaozhu/partner-app/tree/3971ce44fe074f691e962d12c24641ae9c8db316) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/3971ce44fe074f691e962d12c24641ae9c8db316.zip) |

2.7.21 的[首个客户端提交](https://github.com/Douxiaozhu/partner-app/tree/dd104fe33b8c6dc50b97eb22232408cb80ab290c)和表中的配额更新使用同一份客户端代码。[查看差异](https://github.com/Douxiaozhu/partner-app/compare/dd104fe33b8c6dc50b97eb22232408cb80ab290c...e3a4de68308a14ecb9fef0298f2b4bf2548fdbb8) · [内测说明](../../server/ai/FREE.md)

<a name="paired"></a>

## 2.7.9 – 2.7.12 · 双端源码 / Paired clients

2.7.9、2.7.10、2.7.11 各有独立的客户端归档分支。保留两端源码、资源和测试，仅更新说明文件并附上构建步骤。三版均已通过 Swift、Java 回归及双端无签名构建。2.7.12 的版本号链接到已有的公开预览页。

| 版本 / Version | iPhone | Android | 变化 / Highlights | 源码 / Source |
| --- | ---: | ---: | --- | --- |
| [2.7.12](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview) | [51](https://github.com/Douxiaozhu/partner-app/blob/8cef2820a997ceb29f2be741c33cff3141b7e2e7/ios/RELEASE-2.7.12.md) | [55](https://github.com/Douxiaozhu/partner-app/blob/8cef2820a997ceb29f2be741c33cff3141b7e2e7/android/RELEASE-2.7.12.md) | 系统 DNS、切换网络后恢复同步 · System DNS and sync recovery | [8cef282](https://github.com/Douxiaozhu/partner-app/tree/8cef2820a997ceb29f2be741c33cff3141b7e2e7) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/8cef2820a997ceb29f2be741c33cff3141b7e2e7.zip) |
| [2.7.11](https://github.com/Douxiaozhu/partner-app/tree/archive/v2.7.11-source) | [50](https://github.com/Douxiaozhu/partner-app/blob/5d9b177e2ed7cd792b804ae2fa4abf89953ee2e3/ios/RELEASE-2.7.11.md) | [54](https://github.com/Douxiaozhu/partner-app/blob/5d9b177e2ed7cd792b804ae2fa4abf89953ee2e3/android/RELEASE-2.7.11.md) | 聊天续传和可选的私人加密备份 · Chat retries and personal backups | [5d9b177](https://github.com/Douxiaozhu/partner-app/tree/5d9b177e2ed7cd792b804ae2fa4abf89953ee2e3) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/5d9b177e2ed7cd792b804ae2fa4abf89953ee2e3.zip) |
| [2.7.10](https://github.com/Douxiaozhu/partner-app/tree/archive/v2.7.10-source) | [49](https://github.com/Douxiaozhu/partner-app/blob/b943809990eb5718c8aa846cea86310426300904/ios/RELEASE-2.7.10.md) | [53](https://github.com/Douxiaozhu/partner-app/blob/b943809990eb5718c8aa846cea86310426300904/android/RELEASE-2.7.10.md) | 手帐与聊天分别选线，避免重复写入 · Separate routes and safer retries | [b943809](https://github.com/Douxiaozhu/partner-app/tree/b943809990eb5718c8aa846cea86310426300904) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/b943809990eb5718c8aa846cea86310426300904.zip) |
| [2.7.9](https://github.com/Douxiaozhu/partner-app/tree/archive/v2.7.9-source) | [48](https://github.com/Douxiaozhu/partner-app/blob/2bc711f103c9a99e8bcf7b5eda70f16bd820a6df/ios/RELEASE-2.7.9.md) | [52](https://github.com/Douxiaozhu/partner-app/blob/2bc711f103c9a99e8bcf7b5eda70f16bd820a6df/android/RELEASE-2.7.9.md) | 登录前检查连接、手动同步 · Connection checks and manual sync | [2bc711f](https://github.com/Douxiaozhu/partner-app/tree/2bc711f103c9a99e8bcf7b5eda70f16bd820a6df) · [ZIP](https://github.com/Douxiaozhu/partner-app/archive/2bc711f103c9a99e8bcf7b5eda70f16bd820a6df.zip) |

<a name="history"></a>

## 1.0 – 2.7.8 · 公开历史版本 / Earlier releases

点版本号展开 GitHub 原发布页，按附件名称选择所需文件。旧标签自动生成的 Source code 可能对应其他阶段的工程，请优先用具名附件。2.6.7 直接提供标签源码。2.7.6 沿用 Android 2.7.5，Media Lab 是隔离的联调版本。

Open a version to see its GitHub release. Use named attachments for older builds. The automatically generated archive for a tag may have different source files. Version 2.6.7 has source in its tag.


<a name="chat"></a>

### 2.7 · 聊天和连接 / Chat and connectivity

| 版本 / Version | 变化 / Highlights | 资料 / Files |
| --- | --- | --- |
| [2.7.8](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.8-preview) | 在一起的第一天按第 1 天计 · Inclusive day count | Xcode · APK |
| [2.7.7](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.7-preview) | 连接错误提示和待发队列修复 · Diagnostics and outbox | Xcode · APK |
| [2.7.6](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.6-preview) | iPhone 聊天输入栏 · iPhone chat controls | Xcode · APK 2.7.5 |
| [2.7.5 Lab](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.5-media-lab) | 独立附件联调 · Media Lab | Xcode · APK |
| [2.7.5](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.5-preview) | 右滑引用和链接卡片 · Quoted replies and link cards | Xcode · APK |
| [2.7.4](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.4-preview) | 同步、提醒和应用锁 · Sync, reminders and app lock | Xcode · APK |
| [2.7.3](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.3-preview) | 恢复、定位与备份修复 · Recovery, location and backups | Xcode · APK |
| [2.7.2](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.2-preview) | 地点卡片与已读判断 · Place cards and read receipts | Xcode · APK |
| [2.7.1](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.1-preview) | 主动发送选定地点 · Share a chosen place | Xcode · APK |
| [2.7.0](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.0-preview) | 聊天分组、引用与搜索 · Chat groups, replies and search | Xcode · APK |

<a name="sync"></a>

### 2.6 · 两端同步 / Sync and sharing

| 版本 / Version | 变化 / Highlights | 资料 / Files |
| --- | --- | --- |
| [2.6.9](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.6.9-source) | 共享歌单和歌曲链接 · Shared playlist | Xcode · APK · Source |
| [2.6.8](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.6.8-ios-preview) | iPhone 聊天历史和共享相册 · Chat history and albums | Xcode |
| [2.6.7](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.6.7) | 配对后自动双向同步 · Automatic two-way sync | [Source](https://github.com/Douxiaozhu/partner-app/tree/63310e3b2bf5476011d6c95293d1e8bb6ac04a2f) |
| [2.6.6](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.6.6) | 逐条已读和聊天滚动 · Read receipts and scrolling | Xcode · APK · Source |
| [2.6.5](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.6.5) | 断线重试与冲突保护 · Retries and conflicts | Xcode · APK · Source |
| [2.6.4](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.6.4) | 从头接收云端记录 · Reload shared entries | Xcode · APK · Source |
| [2.6.3](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.6.3) | 回忆与足迹切换 · Memories and footprints | Xcode · APK · Source |
| [2.6.2](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.6.2) | 底栏加入计划和聊天 · Plans and chat tabs | Xcode · APK · Source |
| [2.6.1](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.6.1) | 底栏布局试验 · Tab layout trial | Xcode · APK |
| [2.6.0](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.6.0) | 文字聊天与限时碰面定位 · Chat and timed location sharing | Xcode · APK · Source |

<a name="account"></a>

### 2.0 – 2.5 · 账号与配对 / Accounts and pairing

| 版本 / Version | 变化 / Highlights | 资料 / Files |
| --- | --- | --- |
| [2.5.3](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.5.3) | 共享手帐融入日常页面，礼物开销保持私密 · Shared journal and private gifts | Xcode · APK |
| [2.5.2](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.5.2) | 注册流程、首页和独立体验版 · Sign-up, Home and preview app | Xcode · APK · Source |
| [2.5.1](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.5.1) | 调整密码规则 · Password rules | Xcode · APK · Source |
| [2.5.0](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.5.0) | 分步注册与界面过渡 · Guided sign-up and transitions | Xcode · APK · Source |
| [2.4.2](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.4.2) | 伴侣 ID 和密码登录 · Partner ID sign-in | Xcode · APK · Source |
| [2.4.1](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.4.1) | 账号引导与个人资料 · Onboarding and profiles | Xcode · APK · Source · Server |
| [2.4.0](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.4.0) | 整本手帐同步与冲突处理 · Journal sync and conflict handling | Xcode · APK · AAB · Source |
| [2.3.1](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.3.1) | iPhone 配对码分享 · Pairing code sharing | Xcode |
| [2.3.0](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.3.0) | 账号与绑定候选版 · Pairing release candidate | Xcode · APK · AAB |
| [2.2](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.2) | Android 共享手帐试验 · Shared journal pilot | APK · Source |
| [2.1.2](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.1.2) | Android 同步专用入口 · Dedicated sync endpoint | APK |
| [2.1.1](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.1.1) | Android 403 诊断 · Connection diagnostics | APK · Source |
| [2.1](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.1) | Android 同步试验 · Sync pilot | APK · Source |
| [2.0](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.0) | Android 五种语言，含构建 20 和启动修正版 21 · Five languages and a launch fix | APK · Source |

<a name="journal"></a>

### 1.x · 从本机手帐开始 / The first journals

| 版本 / Version | 变化 / Highlights | 资料 / Files |
| --- | --- | --- |
| [1.13](https://github.com/Douxiaozhu/partner-app/releases/tag/v1.13) | iPhone 共享手帐试验 · Shared journal pilot | Xcode |
| [1.12.2](https://github.com/Douxiaozhu/partner-app/releases/tag/v1.12.2) | iPhone 同步专用入口 · Dedicated sync endpoint | Xcode |
| [1.12.1](https://github.com/Douxiaozhu/partner-app/releases/tag/v1.12.1) | iPhone 403 诊断 · Connection diagnostics | Xcode |
| [1.12](https://github.com/Douxiaozhu/partner-app/releases/tag/v1.12) | iPhone 同步试验 · Sync pilot | Xcode |
| [1.11](https://github.com/Douxiaozhu/partner-app/releases/tag/v1.11) | 回顾、收藏与外观 · Recaps, favorites and appearance | Xcode |
| [1.10](https://github.com/Douxiaozhu/partner-app/releases/tag/v1.10) | 备份兼容和提醒优化 · Backup compatibility and reminders | Xcode · APK · Source |
| [1.9](https://github.com/Douxiaozhu/partner-app/releases/tag/v1.9) | 跨天约会、补记开销与备份改进 · Overnight dates, spending and backups | Xcode · APK · Source |
| [1.8](https://github.com/Douxiaozhu/partner-app/releases/tag/v1.8) | iPhone 更名伴侣、Android 待补开支 · Partner name and pending expenses | Xcode · APK · Source |
| [1.7](https://github.com/Douxiaozhu/partner-app/releases/tag/v1.7) | 首页摘要和设置整理 · Summaries and settings | Xcode · APK · Source |
| [1.6](https://github.com/Douxiaozhu/partner-app/releases/tag/v1.6) | 图标更新、Android 跨天约会 · Icons and overnight dates | Xcode · APK · Source |
| [1.5](https://github.com/Douxiaozhu/partner-app/releases/tag/v1.5) | 资料、外观和礼物照片 · Profiles, appearance and gift photos | Xcode · APK · Source |
| [1.4](https://github.com/Douxiaozhu/partner-app/releases/tag/v1.4) | 五语、主题与首页改版 · Languages, themes and Home | Xcode · APK · Source |
| [1.3](https://github.com/Douxiaozhu/partner-app/releases/tag/v1.3) | iPhone 地图选点 · Map search on iPhone | Xcode · APK |
| [1.2](https://github.com/Douxiaozhu/partner-app/releases/tag/v1.2) | 约会开销、待办和配色 · Spending, tasks and colors | Xcode · APK · Source |
| [1.1](https://github.com/Douxiaozhu/partner-app/releases/tag/v1.1) | iPhone 日历与统计卡 · Calendar and recap cards | Xcode · APK |
| [1.0](https://github.com/Douxiaozhu/partner-app/releases/tag/v1.0) | 本地手帐、照片与计划 · Local journal, photos and plans | Xcode · APK |

## 附件与校验 / Files and checksums

[早期历史合辑](https://github.com/Douxiaozhu/partner-app/releases/tag/history-archive-2026-12-14)按平台打包，可能与单版附件重复。[附件清单](assets.csv)覆盖这次整理时 GitHub 上 52 个发布条目的 128 个具名文件，按标签和文件名区分同名附件。每行给出字节数、GitHub 公布的 SHA-256 和下载地址，未计入自动生成的源码压缩包。

下载后可在 macOS 上运行以下命令，并把结果与同标签、同文件名对应的 \`sha256\` 一列比较。清单记录 GitHub 提供的校验值，本次没有重新下载全部旧附件。

~~~sh
shasum -a 256 Partner-iPhone-2.7.12-51-Xcode-QA.zip
~~~

[回到项目 / About Partner](../../README.md) · [历史文件的许可范围 / Licensing](../../LICENSING.md) · [提交问题 / Report an issue](https://github.com/Douxiaozhu/partner-app/issues/new/choose)
