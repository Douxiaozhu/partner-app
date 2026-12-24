# 伴侣 · Partner 2.7.9

**双端源码归档 · Client source archive**　[全部版本 / All versions](https://github.com/Douxiaozhu/partner-app/blob/codex/reconnect-ai-device-test/docs/versions/README.md) · [License](LICENSING.md)

| 平台 / Platform | 构建 / Build | 工程 / Project | 说明 / Notes |
| --- | ---: | --- | --- |
| iPhone · iOS 26+ | 48 | [Xcode](ios/BetweenUs.xcodeproj) | [iOS 2.7.9](ios/RELEASE-2.7.9.md) |
| Android 8+ · 华为体验版 | 52 | [Android Studio](android) | [Android 2.7.9-preview](android/RELEASE-2.7.9.md) |

## 本版变化 · Highlights

- **简体中文**　登录前可以检查连接，回到首页可手动同步。切换网络后重试待发手帐，日历和照片加载更顺畅。
- **繁體中文**　登入前可檢查連線，回到首頁可手動同步。切換網路後會重試傳送手帳，並改善月曆和照片載入。
- **English**　Check connectivity before signing in or sync from Home. Pending journal edits retry after a network change. The calendar and photos load more smoothly.
- **日本語**　ログイン前の接続確認とホームからの手動同期に対応しました。回線を切り替えると未送信の記録を再送します。カレンダーと写真の読み込みも改善しました。
- **한국어**　로그인 전에 연결을 확인하고 홈에서 직접 동기화할 수 있어요. 네트워크가 바뀌면 보내지 못한 일기를 다시 전송해요. 달력과 사진도 더 부드럽게 열려요.

## 在本机核对 · Build locally

本分支收录当时的 iOS 和 Android 客户端、测试与说明。服务端和签名材料单独管理。请使用虚构数据和独立测试设备，保留现有安装和备份。旧版的服务配置不能证明今天仍可连通。

This snapshot contains both clients and their tests. The commands below build without signing. Use synthetic data on a spare device and keep your current installation and backups. Historical endpoints have not been tested for current availability.

~~~sh
git clone --single-branch --branch archive/v2.7.9-source https://github.com/Douxiaozhu/partner-app.git Partner-2.7.9
cd Partner-2.7.9
~~~

**iPhone** · macOS + Xcode 26+ · [构建脚本 / Script](ios/Checks/build-sync-test.sh)

~~~sh
bash ios/Checks/build-sync-test.sh --upgrade ../Partner-2.7.9-iPhone
~~~

**Android** · JDK 17+ · Android SDK 36 · Build Tools 36.0.0 · [构建脚本 / Script](android/build-apk.sh)

~~~sh
BETWEEN_UNSIGNED_PREVIEW=1 BETWEEN_APK_PACKAGE=app.betweenus.diary.polishpreview \
  bash android/build-apk.sh ../Partner-2.7.9-unsigned.apk
~~~

iPhone 工程保留原应用标识 \`app.betweenus.offlinediary\`。Android 输出未签名的测试包。两端覆盖安装都需要原签名，请勿降级。

The iPhone project retains the original app ID. The Android build is unsigned. Keep the original signing identity for any in-place upgrade. Avoid downgrading.
