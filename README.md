# 伴侣 · Partner 2.7.10

**双端源码归档 · Client source archive**　[全部版本 / All versions](https://github.com/Douxiaozhu/partner-app/blob/codex/reconnect-ai-device-test/docs/versions/README.md) · [License](LICENSING.md)

| 平台 / Platform | 构建 / Build | 工程 / Project | 说明 / Notes |
| --- | ---: | --- | --- |
| iPhone · iOS 26+ | 49 | [Xcode](ios/BetweenUs.xcodeproj) | [iOS 2.7.10](ios/RELEASE-2.7.10.md) |
| Android 8+ · 华为体验版 | 53 | [Android Studio](android) | [Android 2.7.10-preview](android/RELEASE-2.7.10.md) |

## 本版变化 · Highlights

- **简体中文**　账号、配对和手帐共用优先线路，聊天独立选择线路。写入超时且结果不明时，先保留原请求，避免换线后重复提交。
- **繁體中文**　帳號、配對與手帳共用優先連線，聊天另選路徑。寫入逾時且結果不明時，避免切換連線後立即重送。
- **English**　Accounts, pairing and the journal share a preferred route. Chat selects its own route. A timeout with an uncertain result no longer triggers an immediate write on another route.
- **日本語**　アカウント、連携、手帳の優先接続先を統一し、チャットは別に選択します。書き込み結果が不明なときは別の経路への即時再送を控えます。
- **한국어**　계정, 연결, 일기는 같은 경로를 우선 사용하고 채팅은 따로 경로를 선택해요. 저장 여부를 알 수 없으면 다른 경로로 바로 다시 보내지 않아요.

## 在本机核对 · Build locally

本分支收录当时的 iOS 和 Android 客户端、测试与说明。服务端和签名材料单独管理。请使用虚构数据和独立测试设备，保留现有安装和备份。旧版的服务配置不能证明今天仍可连通。

This snapshot contains both clients and their tests. The commands below build without signing. Use synthetic data on a spare device and keep your current installation and backups. Historical endpoints have not been tested for current availability.

~~~sh
git clone --single-branch --branch archive/v2.7.10-source https://github.com/Douxiaozhu/partner-app.git Partner-2.7.10
cd Partner-2.7.10
~~~

**iPhone** · macOS + Xcode 26+ · [构建脚本 / Script](ios/Checks/build-sync-test.sh)

~~~sh
bash ios/Checks/build-sync-test.sh --upgrade ../Partner-2.7.10-iPhone
~~~

**Android** · JDK 17+ · Android SDK 36 · Build Tools 36.0.0 · [构建脚本 / Script](android/build-apk.sh)

~~~sh
BETWEEN_UNSIGNED_PREVIEW=1 BETWEEN_APK_PACKAGE=app.betweenus.diary.polishpreview \
  bash android/build-apk.sh ../Partner-2.7.10-unsigned.apk
~~~

iPhone 工程保留原应用标识 \`app.betweenus.offlinediary\`。Android 输出未签名的测试包。两端覆盖安装都需要原签名，请勿降级。

The iPhone project retains the original app ID. The Android build is unsigned. Keep the original signing identity for any in-place upgrade. Avoid downgrading.
