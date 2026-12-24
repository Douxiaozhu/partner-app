# 伴侣·体验 2.7.9-preview（52）

面向 Android 8.0 及以上设备，与 iOS 2.7.9（48）使用相同的账号、绑定和共同手帐服务。保留 2.7.8 体验版的应用标识、私有存储和待发送队列。

- 已打开共同手帐时，首页可点「立即同步」。复用正在执行的请求，保留服务端限频与离线等待机制。
- 在登录页或账号页点「检查同步连接」，可查看网络类型、三个服务各自的结果和耗时。短暂断连会重试一次检查，切换网络后可以手动重测。检查只访问公开健康页，不登录或收发手帐。
- 仅覆盖 `app.betweenus.diary.polishpreview` 且使用原体验版签名。升级前请导出本地备份并妥善保管密钥，保留旧应用。独立的 `app.betweenus.diary.synctest` 使用独立存储。

在已配置 Android SDK 36 与 JDK 17 的构建机上，从仓库根目录生成供原签名 Mac 使用的待签名 APK。

```sh
BETWEEN_APK_PACKAGE=app.betweenus.diary.polishpreview BETWEEN_UNSIGNED_PREVIEW=1 \
  bash android/build-apk.sh "$PWD/android/out/Partner-Android-2.7.9-Preview-unsigned.apk"
```

使用原签名完成后，先运行 `apksigner verify --verbose --print-certs` 核对签名。GitHub 2.7.8 体验版证书的 SHA-256 为 `5b1c2e20d093e2d417622c451a0cfa560516d14a026fee1b10812107cd86e4b6`。待签名 APK 不能直接安装。
