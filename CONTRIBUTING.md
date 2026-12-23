# Contributing to Partner / 参与《伴侣》维护

Start with the [project overview](README.md), [changelog](CHANGELOG.md), and [Releases](https://github.com/Douxiaozhu/partner-app/releases). Use the current main branch unless you are reporting a historical regression. For an old release, use its named source or APK attachments; GitHub's generated snapshots under old archive tags are not that version's source.

先读项目介绍、版本史和发行版。除非在复现旧版问题，否则以 main 为准。旧版请下载对应的具名附件，不要把 GitHub 自动生成的归档快照当成旧源码。

## Report a reproducible issue / 提交可复现的问题

Open a [GitHub issue](https://github.com/Douxiaozhu/partner-app/issues) for non-sensitive bugs. Include platform, OS version, app version and build, steps using synthetic data, expected behavior, and actual behavior. For sync, include both builds, whether the app was in the foreground, and whether a dummy record appeared after reconnecting. State whether the issue reproduces on an emulator, simulator, or physical device.

普通 Bug 请说明平台、系统、版本及构建号、使用测试数据的复现步骤、预期和实际结果。同步问题写清双方版本、是否在前台，以及重连后测试记录是否出现。请标明是模拟器还是真机。**不要**公开手帐备份、真实坐标、私人照片、聊天原文、账号密钥、绑定码或签名文件。涉及隐私或安全的问题不要在公开 Issue 里放敏感细节。

## Validate changes / 验证改动

- **iPhone:** Open [the Xcode project](ios/BetweenUs.xcodeproj) with the iOS 26 SDK or later. From the repository root run `bash ios/Checks/run-domain.sh` for domain tests and `python3 ios/Checks/check-account-flow.py` with Swift installed for account checks. Test native permissions and the actual UI on the target platform; a parser or domain test is not an iPhone build.
- **Android:** Open [the Java project](android/) in Android Studio. The JVM regression suite needs JDK 17 and a JSON-java 20240303 JAR: `ORG_JSON_JAR=/absolute/path/json-20240303.jar bash android/checks/run.sh`. Verify UI changes in an emulator or on a spare device using sample records.
- **Sync/backup:** Use synthetic accounts and an isolated environment. Do not test against someone’s live diary or deploy to production merely to validate a change. Keep the distinction between automatic sync and receiver replay, and cover restoring or changing photos without overwriting existing records.
- **Localization:** Run `python3 ios/Checks/check-localization.py`, `python3 ios/Checks/check-v15.py`, `python3 android/checks/check-copy.py` and `python3 android/checks/check-onboarding.py`. Keep all five dictionaries, placeholder types and user-facing error wrappers aligned. Passing the catalog checks does not certify native-quality wording or on-device layout.

PRs should describe what changed, which test commands actually ran and their results, and which platform checks remain. Keep unrelated changes out. Do not commit private files, generated signing material, or production credentials. See [licensing scope](LICENSING.md) before adding code or artwork from other sources.

## 复现双端检查 / Run both clients locally

在仓库根目录执行。先安装 JDK 17、Node.js 24、Python 3 和带 CryptoKit 的 Swift 工具链。下列互测需要 macOS。将 JSON-java 20240303 的本地路径写入环境变量。互测脚本会核对依赖摘要。完整 iPhone 与 Android 构建分别见 [iPhone](ios/README.md) 和 [Android](android/README.md)。

```bash
export ORG_JSON_JAR="/absolute/path/to/json-20240303.jar"
export PARTNER_TEST_SLOW_ROUTE=1
export TZ=Asia/Shanghai
python3 .github/scripts/check-repository.py
bash android/checks/run.sh
bash ios/Checks/run-domain.sh
bash docs/testing/interop/run.sh
bash docs/testing/contact-interop/run.sh
```

- [手帐测试](docs/testing/interop/README.md)使用临时数据模拟注册、加入、断网、恢复和冲突。
- [聊天测试](docs/testing/contact-interop/README.md)双向检查文字、JPEG 和 AAC/M4A，并模拟丢失回执。
- `PARTNER_TEST_SLOW_ROUTE=1` 让 Swift 与 Java 分别运行一次 12.7 秒延迟模拟。完整覆盖安装和联网验证另见[真机验收](docs/testing/paired-acceptance.md)。

The [client checks workflow](.github/workflows/checks.yml) uses read-only repository permissions. The Java and Swift round trips use isolated fixtures. CI does not use real accounts, sign builds, publish artifacts or deploy services.
