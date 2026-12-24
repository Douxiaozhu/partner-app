# 伴侣 · Partner 2.7.11

**双端源码归档 · Client source archive**　[全部版本 / All versions](https://github.com/Douxiaozhu/partner-app/blob/codex/reconnect-ai-device-test/docs/versions/README.md) · [License](LICENSING.md)

| 平台 / Platform | 构建 / Build | 工程 / Project | 说明 / Notes |
| --- | ---: | --- | --- |
| iPhone · iOS 26+ | 50 | [Xcode](ios/BetweenUs.xcodeproj) | [iOS 2.7.11](ios/RELEASE-2.7.11.md) |
| Android 8+ · 华为体验版 | 54 | [Android Studio](android) | [Android 2.7.11-preview](android/RELEASE-2.7.11.md) |

## 本版变化 · Highlights

- **简体中文**　恢复网络时重新检查聊天，按原消息标识续传。新增可选的个人加密云备份，需要单独配置备份服务。
- **繁體中文**　網路恢復後重新檢查聊天，沿用原訊息識別碼續傳。新增可選的個人加密雲端備份，須另行設定備份服務。
- **English**　Chat reconnects and resumes pending sends with their original message IDs. Optional encrypted personal backups require a separately configured service.
- **日本語**　再接続時にチャットを確認し、元のメッセージ ID で送信を再開します。個人用の暗号化クラウドバックアップには別途サービスの設定が必要です。
- **한국어**　다시 연결되면 채팅을 확인하고 기존 메시지 ID로 전송을 재개해요. 선택 사항인 개인 암호화 클라우드 백업은 별도 서비스 설정이 필요해요.

## 在本机核对 · Build locally

本分支收录当时的 iOS 和 Android 客户端、测试与说明。服务端和签名材料单独管理。请使用虚构数据和独立测试设备，保留现有安装和备份。旧版的服务配置不能证明今天仍可连通。

This snapshot contains both clients and their tests. The commands below build without signing. Use synthetic data on a spare device and keep your current installation and backups. Historical endpoints have not been tested for current availability.

~~~sh
git clone --single-branch --branch archive/v2.7.11-source https://github.com/Douxiaozhu/partner-app.git Partner-2.7.11
cd Partner-2.7.11
~~~

**iPhone** · macOS + Xcode 26+ · [构建脚本 / Script](ios/Checks/build-sync-test.sh)

~~~sh
bash ios/Checks/build-sync-test.sh --upgrade ../Partner-2.7.11-iPhone
~~~

**Android** · JDK 17+ · Android SDK 36 · Build Tools 36.0.0 · [构建脚本 / Script](android/build-apk.sh)

~~~sh
BETWEEN_UNSIGNED_PREVIEW=1 BETWEEN_APK_PACKAGE=app.betweenus.diary.polishpreview \
  bash android/build-apk.sh ../Partner-2.7.11-unsigned.apk
~~~

iPhone 工程保留原应用标识 \`app.betweenus.offlinediary\`。Android 输出未签名的测试包。两端覆盖安装都需要原签名，请勿降级。

The iPhone project retains the original app ID. The Android build is unsigned. Keep the original signing identity for any in-place upgrade. Avoid downgrading.
