# 伴侣 · Android 2.7.10（53）

[本版说明 / Release notes](RELEASE-2.7.10.md) · [双端源码与构建 / Both clients and build steps](../README.md)

账号、配对和手帐共用优先线路，聊天独立选择线路。写入超时且结果不明时，先保留原请求，避免换线后重复提交。

Accounts, pairing and the journal share a preferred route. Chat selects its own route. A timeout with an uncertain result no longer triggers an immediate write on another route.

<details>
<summary>早期说明存档 · Earlier documentation (2.5.2 and older)</summary>

# 伴侣 2.5.2 · Android

本次体验包（app.betweenus.diary.polishpreview）在桌面显示为「伴侣·体验」。最低 Android 8.0，目标 API 36，versionCode 32。

账号密码最少 6 个字符，可以只用 6 位数字，也可以使用更长的密码。原密码继续有效。建议两台设备都更新到 2.5.1 后再更改密码。备份加密口令、恢复密钥及伴侣 ID 规则保持不变。

本次体验包与旧版签名不同，以独立应用安装，不读取旧版本地数据。不要卸载旧版。如需在体验版查看旧记录，可先从旧版导出备份，再手动导入体验版。

## 保留旧版记录

上传的 2.4.2 使用 app.betweenus.diary.v4dev。由于缺少其原私钥，新包使用独立标识 app.betweenus.diary.preview 和测试签名。两个应用可并存，本地数据分开保存。请保留原版。

1. 需要迁移时，在旧版「我们 → 打开设置 → 本地存储与备份」选择「导出本地备份」。加密备份需要记住自己设置的口令。
2. 安装预览包。已有账号请从首屏点「已有账号？去登录」。登录仍连接原有账号服务，预览包也会使用真实账号。请勿用正式共同空间做破坏性测试。
3. 在新版的私人手帐中选择「我们 → 打开设置 → 从备份恢复」。恢复会替换新版当前私人手帐，操作前请检查约会、照片数量并备份已有的新记录。账号恢复密钥和共同空间密钥请单独保管。
4. 确认内容完整后，再决定日常使用哪个版本。不要在两份私人手帐中交替新增记录来测试同步。

## 体验要点

- 注册分为资料和密码两步。轻点「上一步」或用系统返回，用户名与 ID 保留。两次密码不一致时可直接修正。提交后敏感输入会清空。
- 首次进入使用双心动画，成功后显示勾选和进入按钮。系统停用动画时直接显示结果。可在「我们」进入头像与账号管理。
- 轻点首页天数卡设置开始日期。常用的记录约会、安排约会都在顶部，点摘要可直接前往相关页面。再次点击当前底部标签可回到顶部。
- 计划、足迹和回忆保留原有数据。新版支持在搜索无结果时清除筛选，调整了大字布局、图标对比度和切换动画。

## 构建

用 Android Studio 打开目录，或配置 JDK 17、Android SDK Platform 36 和 Build Tools 36.0.0。在 macOS 或 Linux 上构建独立预览包可运行以下命令。

```sh
BETWEEN_APK_PACKAGE=app.betweenus.diary.preview bash build-apk.sh
```

脚本会使用本机测试签名。源码包不含任何私钥，另一台电脑生成的测试签名可能无法覆盖现有预览包。若要覆盖 2.4.2，需要同时使用原包名和原签名。可在本机配置 BETWEEN_APK_PACKAGE、BETWEEN_KEYSTORE、BETWEEN_KEY_ALIAS 和 BETWEEN_KEYSTORE_PASSWORD_FILE。构建脚本不会默认使用测试签名发布正式包。

## 验证

```sh
python3 checks/check-design.py
python3 checks/check-onboarding.py
# 以下测试需要将 ORG_JSON_JAR 指向本机 JSON-java 20240303 的 JAR 文件
bash checks/run.sh
# 跨端备份测试另需 Swift 编译器，IOS_SOURCE_ROOT 指向 iPhone 工程根目录
bash checks/interop/roundtrip.sh
```

已通过原生编译、APK 签名与对齐检查、账号输入与密码、备份、统计、提醒队列和存储逻辑测试。离线界面测试使用独立的示例数据和模拟结果，交付包不包含示例账号、数据或测试入口。尚未使用真实账号联调注册、双人同步或实体手机系统授权。注册和首页文案已做五语检查，旧同步与诊断页面仍有部分简体中文回退。

</details>
