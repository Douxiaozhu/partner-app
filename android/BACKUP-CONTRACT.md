# 伴侣 2.0 · Android / iOS 1.10 本地备份

## 支持范围

- Android 读 Android 原生 JSON v1–v3，以及 iPhone 完整备份 v1–v5。Android 统一写原生 v3。iPhone 1.10 可读这份 Android v3 JSON。
- 若要倒回 Android 1.10 或更早的预览版，请在 iPhone 导出时选「安卓兼容备份」，不要将 Apple v4/v5 直接交给旧预览版。
- Android 原有的口令加密文件仍可在安卓版恢复。与 iPhone 互传请选普通 JSON；备份包含私人文字和照片，除非自己想同步，不要保存到云盘。
- 备份恢复会替换手帐，不是双向自动同步、不合并；恢复前校验并由用户确认。只读封存状态会在兼容端保留。设备上的应用锁不从备份覆盖，Apple 日历链接不会被迁移或触发。

## 文件

UTF-8 JSON，根对象使用 `format`、`version`、`snapshot`、`media`，可选 `created`。媒体字典为大写连字符 UUID → 标准 Base64 JPEG，快照只引用 UUID。导入拒绝同 UUID 的重复定义、缺少关联、孤立媒体及过大附件。

- Apple：`between-us-local-backup` v1–v5，Date 为 2001-01-01 00:00 UTC 起的秒数（可带小数）。
- Android：`between-us-android-backup` v1–v3，Date 为 Unix 整数毫秒；金额写 ASCII 十进制字符串，同时接受符合精度上限的 JSON 数值。
- `unixMs = round(appleSeconds × 1000 + 978307200000)`，转换仅一次。Apple v4/v5 在读取源版本后转成 Android v3，与原生版本写入规则一致。不把 v2/v3 降回 v1。

| 记录 | Apple | Android |
|---|---|---|
| 封存时间 | `snapshot.profile.archivedAt` | `snapshot.archivedAt` |
| 约会起止 | `when` / `endsAt` | `when` / `dateEnd` |
| 约会支出状态 | `expenseReminder`、`noExpense` | 同名 |
| 纪念日提醒 | `remind` | 写 `notify`；同含两者且值不同即拒绝 |
| 礼物照片 | `expensesV2[].photos`，最多 12 张 | 同名 |
| 照片添加日期 | `dates[].photoAdded`，Swift `[UUID:Date]` 序列 | 保持序列结构，日期换成整数毫秒 |

其余已知时间字段包括 `profile.start`、`plans[].when`、`goals[].deadline` / `completedAt`、`special[].date`、`journals[].when` / `unlock`、`expensesV2[].date`、`todosV2[].created` / `due`。礼物、照片、愿望、地点等 ID 和关联不会重新分配。两端独有偏好不承诺对方 UI 可编辑。

## 本地持久化与限制

照片保存在应用私有 `filesDir/media/<UUID>.jpg`，新摄取照片最大边 2200 像素，JPEG 质量 82，旋转校正和重新编码移除 EXIF。导入既有 JPEG 时保留原始字节和 UUID，不擅自压缩历史照片。应用关闭系统备份，并排除文件、数据库和偏好在云备份及系统设备迁移中的收录。

照片逐张写入私有暂存区，检查 JPEG 头尾、尺寸及不超过约 64px 的抽样解码；同 UUID 内容一致才复用，发现不同内容则拒绝恢复。元数据先写临时文件并同步，然后原子替换。旧同应用标识的照片目录可在满足校验时自动迁移；若原来是另一个 Android 包名，请在旧 App 手工导出，再到新 App 导入。

Android 普通档上限 4 GiB、元数据上限 24 MiB、单张 JPEG 上限 9 MiB；导入图最大边 8192px、最多 4000 万像素。也受设备剩余空间和 Files 提供商限制。iOS 1.10 普通导入上限为 256 MiB，Android 允许更大的文件并不代表 iPhone 可以读取。

参考：[Android 图片采样解码](https://developer.android.com/topic/performance/graphics/load-bitmap.html)、[Android 自动备份和设备迁移规则](https://developer.android.com/identity/data/autobackup)。

## 复测

```sh
ORG_JSON_JAR=/absolute/json-20240303.jar bash checks/run.sh
IOS_SOURCE_ROOT=/absolute/ios-1.10/BetweenUs ORG_JSON_JAR=/absolute/json-20240303.jar bash checks/interop/roundtrip.sh
```

第二个命令用 iOS 1.10 的真正 Swift v5 导出器生成一份合成手帐，经 Android Java 读入并写回 v3，再由 Swift 导入，核对金额、开始/结束时间、照片添加日期、封存、目标和纪念日。普通 JVM 测试含迁移和冲突用例，但其中的 Android 图片解码是测试桩；需用真机验收图片损坏检测、相册选择器、低磁盘和强制关停等系统情形。
