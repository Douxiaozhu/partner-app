# 伴侣 · iPhone

**2.7.27（66）内部真机测试版，未发布** · iOS 26.0 及以上 · Swift、SwiftUI、SwiftData

[本版改动](RELEASE-2.7.27.md) · [历代版本和构建号](../docs/versions/README.md) · [配套 Android 工程](../android/README.md) · [图标来源与许可](ICON-CREDITS.md)

首页主按钮适应大字号，计划和回忆采用日期标记。「共享」将两人聊天和 AI 入口分开，表单沿用系统的取消和确认动作。[界面验收](../docs/testing/interface-2.7.27.md)

2.7.26 新增[本机周期分析](../docs/testing/cycle-tracking.md)与[独立 DeepSeek 测试接口](../server/ai/DEEPSEEK.md)。正式调用默认关闭。

## 从源码运行

1. 在 Mac 上使用完整 Xcode，安装 iOS 26 或更高版本 SDK。连接真机时，请确认 Xcode 支持手机当前系统。
2. 打开 [BetweenUs.xcodeproj](BetweenUs.xcodeproj)，选择 `BetweenUs` 方案。首次试用可选 iPhone 模拟器，按 ⌘R 运行。
3. 真机调试时，在目标的 **Signing & Capabilities** 中选择自己的 Team，核对 Bundle Identifier，选择设备后运行。登录会连接实际服务，联调请使用测试账号。

## 在原 iPhone 上覆盖升级

- 在旧应用中选择「我们 → 应用设置 → 导出本地备份 → iPhone 完整备份」。本地导出文件未加密，请安全保存，另行保管恢复密钥。
- 保留旧应用和旧工程。核对 Debug、Release 两套配置，沿用上次安装时的 Team 与 Bundle Identifier。工程默认标识为 `app.betweenus.offlinediary`，若旧版做过自定义，请以旧工程为准。`.synctest` 属于独立测试应用，不能用于覆盖原版。
- 在原设备上运行。若系统要求删除旧应用、出现签名冲突或第二个图标，请停止操作并检查配置。更新后先核对原记录、照片和绑定，再验证同步。

## 验证

从仓库根目录运行。前两项使用 Mac 上的 Swift 工具链与 Python 3，最后一项使用完整 Xcode 编译模拟器目标。

```bash
bash ios/Checks/run-domain.sh
python3 ios/Checks/check-account-flow.py
bash ios/Checks/check-xcode.sh
```

运行第一项时可设置 `PARTNER_TEST_SLOW_ROUTE=1`，额外模拟首选线路在 12.7 秒后才返回、备用线路连接重置的情况。跨端测试见[手帐互测](../docs/testing/interop/README.md)与[聊天互测](../docs/testing/contact-interop/README.md)。真机覆盖、系统权限和蜂窝网络连通性需分别验证。

<details>
<summary>早期版本与本地数据</summary>

1.x 的本机手帐与后续账号、共享手帐功能分属不同阶段。升级前请保留原设备的完整备份。跨平台迁移时另选对应的兼容导出格式，先在隔离环境中核对记录与照片。恢复前应保存目标设备当前手帐，避免覆盖未备份的内容。

[1.x 功能沿革与各版说明](../CHANGELOG.md) · [2.5.2 账号与迁移说明](RELEASE-2.5.2.md) · [早期跨端备份格式](../android/BACKUP-CONTRACT.md)

</details>
