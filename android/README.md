# 伴侣 · Android

**2.7.27-preview（70）内部真机测试版，未发布** · 原生 Java · 最低 Android 8.0（API 26）· 目标 API 36

[本版改动](RELEASE-2.7.27.md) · [历代版本和构建号](../docs/versions/README.md) · [配套 iPhone 工程](../ios/README.md) · [应用配置](app/build.gradle)

华为设备需要支持 Android APK。先确认手机上已有应用的包名和签名，再选择构建方式。以下命令均从仓库根目录运行。

底栏采用圆角分组和整格选中反馈，保留系统导航区。主页、共享卡片、表单和经期记录会随可用宽度与字号调整。[界面验收](../docs/testing/interface-2.7.27.md)

2.7.26 新增[本机周期分析](../docs/testing/cycle-tracking.md)与[独立 DeepSeek 测试接口](../server/ai/DEEPSEEK.md)。正式调用默认关闭。

## 从源码构建

使用 Android Studio 打开 `android/`，或在 macOS、Linux 上使用 [APK 构建脚本](build-apk.sh)。命令行需要 JDK 17、Android SDK Platform 36、Build Tools 36.0.0、Bash、zip 和 unzip。将 `ANDROID_HOME` 设为本机 SDK 目录。

| 用途 | 安装包名 |
| --- | --- |
| Gradle 默认应用 | `app.betweenus.diary` |
| 独立开发预览 | `app.betweenus.diary.preview` |
| 「伴侣·体验」 | `app.betweenus.diary.polishpreview` |

**在测试设备上试用**时，可以构建带本机测试签名的独立预览。此应用有单独的数据目录，登录后会访问实际服务，请使用测试账号。

```bash
BETWEEN_APK_PACKAGE=app.betweenus.diary.preview \
  bash android/build-apk.sh "$PWD/android/build/Partner-preview.apk"
```

**准备「伴侣·体验」覆盖升级**时，下面的命令生成待签 APK。未签名文件无法安装。

```bash
BETWEEN_APK_PACKAGE=app.betweenus.diary.polishpreview \
  BETWEEN_UNSIGNED_PREVIEW=1 \
  bash android/build-apk.sh "$PWD/android/build/Partner-2.7.27-unsigned.apk"
```

## 保留旧版数据

1. 在旧版「我们」的设置中导出本地备份，另存备份口令和恢复密钥。保留原应用、数据和绑定。
2. 在持有原签名密钥的环境中使用 SDK 的 `apksigner` 签名。用 `apksigner verify --print-certs` 比对新包与原 APK 的签名证书，同时确认包名一致、版本号可升级。请勿提交密钥或密码文件。
3. 确认系统提示更新已有应用。遇到签名冲突、要求卸载或出现第二个应用时立即停止。安装后先核对旧数据，再用虚构记录测试双向同步。

## 验证

JVM 测试使用 JDK 17、Python 3 和本地 JSON-java 20240303。请把第一行换成本机 JAR 的绝对路径。

```bash
export ORG_JSON_JAR="/absolute/path/to/json-20240303.jar"
bash android/checks/run.sh
python3 android/checks/check-onboarding.py
python3 android/checks/check-design.py
```

在第一条测试命令前设置 `PARTNER_TEST_SLOW_ROUTE=1`，可增加一次约 13 秒的离线慢连接测试。跨端联调见[手帐互测](../docs/testing/interop/README.md)与[聊天互测](../docs/testing/contact-interop/README.md)。签名覆盖和实际网络仍需真机验证。

<details>
<summary>旧版本迁移参考</summary>

早期 2.4.2 使用过 `app.betweenus.diary.v4dev`。不同包名的应用各自存储记录，旧版迁移前请分别导出备份。恢复可能替换目标应用的私人手帐，先在隔离环境核对格式、照片和记录数量，避免在两个副本中交替修改。

[2.4.2 说明](RELEASE-2.4.2.md) · [2.5.2 说明](RELEASE-2.5.2.md) · [早期跨端备份格式](BACKUP-CONTRACT.md) · [版本史](../CHANGELOG.md)

</details>
