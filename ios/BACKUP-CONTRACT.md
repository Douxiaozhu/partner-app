# 「伴侣」iPhone / Android 本地备份契约

## 双向互传

- Android 1.7–1.9 的普通 JSON 备份 → iPhone：在「我们 → 设置 → 从备份恢复」选择文件。
- iPhone → 已安装的 Android 1.7–1.9：在「导出本地备份」中选「安卓兼容备份」。它生成 Android 原生 JSON v3，不要求 Android 更新导入器。
- iPhone 之间：选「iPhone 完整备份」。本版继续写 Apple 格式 v5，并读取 Apple v1–v5。不要把 Apple 格式 v4/v5 直接交给旧 Android 导入器。
- 两种导出均未加密。Android 1.9 可选的口令加密备份不是本协议，iPhone 不读取。跨端传文件不等于同步，恢复前会显示校验摘要并要求确认，确认后替换现有手帐，不做合并。仅想保存在 iPhone 时请选「我的 iPhone」，不要选 iCloud Drive。

## 文件外层

UTF-8 单份 JSON 对象。字段顺序无关，不接受重复的根字段或重复媒体 UUID。

| 字段 | Apple 完整格式 | Android 互传格式 |
|---|---|---|
| `format` | `between-us-local-backup` | `between-us-android-backup` |
| `version` | 本版写 5，读 1–5 | 本版写 3，读 1–3 |
| `created` | Apple 2001-01-01 00:00 UTC 起的秒数，可带小数 | Unix 1970-01-01 00:00 UTC 起的整数毫秒；既有 Android 文件可能省略 |
| `snapshot` | 记录和关联，不内嵌照片正文 | 同左；兼容缺少 iPhone 专属的可选字段 |
| `media` | `{"UUID":"Base64 JPEG"}` 字典 | 同左；标准带填充 Base64，无需压缩或拆文件 |

附件 UUID 用标准带连字符语法，写出统一为大写。恢复时按 UUID 比对附件与所有有效引用；同一照片可以被不同类型记录使用。仅在同一 UUID 的本机文件与备份内容完全相同时复用，内容不同则拒绝覆盖现有照片。备份不保留可识别的 Apple 日历事件链接，恢复不会修改系统日历；应用锁沿用当前设备设置，不从备份覆盖。

## 记录和转换

`snapshot.profile` 是对象；集合字段为 `places`、`dates`、`plans`、`wishes`、`goals`、`special`、`journals`、`expensesV2`、`todosV2`。空集合写为数组或对早期可选集合省略。记录 ID 及 `place`、`dateID`、`dateLink` 和照片关联使用本来 UUID；恢复前校验关系是否完整。未识别的新字段可忽略，已知字段损坏不静默当默认值。对正常 Android 文件缺少的 iPhone 专属默认项（例如地点类别、日记/约会照片数组、主题、约会评分、特殊日提醒值），由导入器补本地默认。未知 iOS 专属功能并不承诺 Android 端可编辑。

| 语义 | Apple 字段 | Android 字段 |
|---|---|---|
| 封存时点 | `snapshot.profile.archivedAt` | `snapshot.archivedAt` |
| 约会起止 | `dates[].when` / `endsAt` | `dates[].when` / `dateEnd` |
| 开支提醒 / 当次无开支 | `dates[].expenseReminder` / `noExpense`（可选） | 同名（较早 Android 版不展示后一字段） |
| 特殊日提醒 | `special[].remind` | 写 `special[].notify`，兼容读取 `notify` 或 `remind` |
| 礼物照片 | `expensesV2[].photos` | 同名，版本 2 起支持，最多 12 张 |
| 旧约会金额／支出金额 | `dates[].cost` / `expensesV2[].amount`，十进制 JSON 数值 | 写 ASCII 十进制字符串（不使用千分位或科学计数法），兼容数值和字符串 |
| 金额币种 | `currency`，大写三字母 | 同名；金额保留原币 |

时间还包括 `profile.start`、`plans[].when`、`goals[].deadline` / `completedAt`、`special[].date`、`journals[].when` / `unlock`、`expensesV2[].date`、`todosV2[].created` / `due`。标准转换为 `unixMs = round(appleSeconds*1000 + 978307200000)`，反向为 `appleSeconds = (unixMs - 978307200000)/1000`。跨端按毫秒精度保留；不对同个时间转换两次。结束时间必须严格晚于开始时间。封存状态、礼物照片、已识别的费用相关字段会保留。

若 Android 后续还要直读 Apple v4/v5：应扩大 `between-us-local-backup` 兼容范围，但**不要把原版本统一重写为 1，也不要盲目放行**。先按原版本识别，再显式转换 Apple 日期和端内字段（包含 `profile.archivedAt` → `snapshot.archivedAt`、`endsAt` → `dateEnd`、`dateEnd` 旧兼容别名），在 Android 内部按目标原生版本重新验证照片与关联。未实现的 iOS 特有字段应标明，不把它们误作 Unix 毫秒。v4/v5 文件在 Android 发布支持之前仍应通过上面的 v3 互传选项。

## 资源与验收

- iPhone 普通导入及 Apple 完整导出不超过 256 MiB；Android 兼容导出不超过 72 MiB，单张不超过 9 MiB，以便 Android 1.7 可以导入。记录元数据不超过 24 MiB。照片逐张流式读写，后台校验类型、尺寸和 64 像素缩略图；读取一张图不解出整张位图，也不把全部照片图像同时放在内存。过大或损坏的文件会报错，不恢复一半。
- 由本地系统文件选择器选择目的地；导入先存放在应用私有临时目录。恢复前先校验完整记录和照片，确认后只把新照片放入媒体目录，SwiftData 提交失败则清理新文件。系统相册原件不被改动。
- 测试样本为合成数据，见 `Checks/Fixtures`。应在测试手帐上运行「Android 备份 → iOS 恢复 → iOS 安卓兼容备份 → Android 恢复」并复核礼物照片、开始/结束时间、待办、金额和封存。真机文件选择器、磁盘空间不足、杀进程和大图 UI 流程仍须另验。

开发者可用 Checks/Interop/run-against-android.sh 将 Swift 生成的互传文件交给未改动的 Android 校验器。指定 ANDROID_DIARY_MODEL 为 Android 源码中的 DiaryModel.java、ORG_JSON_JAR 为 JSON-java JAR，运行脚本；如没有 javac，可额外指定 ECJ_JAR。
