<a href="../../.github/README.md" title="返回项目首页"><picture><source media="(prefers-color-scheme: dark)" srcset="cover-dark.png"><img src="cover-light.png" width="100%" alt="伴侣 Partner · 双人手帐。画面为 2.7.26 内测版的首页与计划。"></picture></a>

# 伴侣 · 界面图册

<p align="center"><a href="#days">约会</a>&#8239;·&#8239;<a href="#sharing">共享</a>&#8239;·&#8239;<a href="#ideas">AI</a>&#8239;·&#8239;<a href="#cycle">经期</a>&#8239;·&#8239;<a href="#deepseek">聊天</a>&#8239;·&#8239;<a href="#themes">外观</a></p>

**2.7.26 内测版**　iPhone 65 · Android 69

下方截图来自模拟器，日期、昵称和记录均为虚构。展开各组下方的「查看原图」可以放大查看。公开预览版仍为 [2.7.12](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview)。

These simulator screenshots use fictional data. They show the [2.7.26 test source](https://github.com/Douxiaozhu/partner-app/tree/archive/v2.7.26-source) and a separate DeepSeek test build. Open “Full size” below each group for individual images.

<a name="offline"></a>

**图片加载慢？** [下载仓库 ZIP](https://github.com/Douxiaozhu/partner-app/archive/refs/heads/main.zip)，完整解压后用浏览器打开 `docs/showcase/gallery.html`。20 张截图都在同一文件夹，保留在一起即可离线浏览。压缩包中还含有 `main` 的源码。

**Offline viewing**　[Download the repository ZIP](https://github.com/Douxiaozhu/partner-app/archive/refs/heads/main.zip), extract it, then open `docs/showcase/gallery.html` in a browser. Keep the neighboring PNG files in place.

<a name="days"></a>

## 约会与回忆 · Dates

首页看在一起的天数，计划页列出接下来的安排。见面后，约会和地点会留在回忆时间线上。

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="ios-home-dark.png"><img src="ios-home-light.png" width="31%" alt="首页 · 在一起 200 天与约会统计"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="ios-plans-dark.png"><img src="ios-plans-light.png" width="31%" alt="计划 · 去海边看日落等三条待安排约会"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="ios-memories-dark.png"><img src="ios-memories-light.png" width="31%" alt="回忆 · 约会时间线与地点"></picture>
</p>

<details>
<summary>查看原图 · Full size</summary>

浅色 Light　[首页](ios-home-light.png) · [计划](ios-plans-light.png) · [回忆](ios-memories-light.png)

深色 Dark　[首页](ios-home-dark.png) · [计划](ios-plans-dark.png) · [回忆](ios-memories-dark.png)

</details>

<a name="sharing"></a>

## 双端共享 · Sharing

两端都从底部「共享」进入双人聊天、AI 聊天和经期共享。左边是 iPhone，右边是 Android。实际入口会随平台与账号状态变化。共享页不会自动把 AI 问答发给伴侣。

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="ios-shared-dark.png"><img src="ios-shared-light.png" width="39%" alt="iPhone · 共享页"></picture>
  <img src="android-shared.png" width="40%" alt="Android · 共享页">
</p>

<details>
<summary>查看原图 · Full size</summary>

浅色 Light　[iPhone](ios-shared-light.png)

深色 Dark　[iPhone](ios-shared-dark.png)

[Android](android-shared.png)

</details>

<a name="ideas"></a>

## AI 灵感 · Local AI

从首页点「AI 灵感」，选好偏好、时间和预算，就能在本机生成约会方案。点中间的「加入计划」可以继续编辑，确认保存后才会写入手帐。右图是公开源码里的本机问答，以上操作无需联网。

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="ios-ideas-dark.png"><img src="ios-ideas-light.png" width="31%" alt="AI 灵感 · 四种本机助手"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="ios-date-dark.png"><img src="ios-date-light.png" width="31%" alt="约会助手 · 本机生成的散步方案和加入计划按钮"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="ios-local-chat-dark.png"><img src="ios-local-chat-light.png" width="31%" alt="公开源码 · 本机问答与建议问题"></picture>
</p>

<details>
<summary>查看原图 · Full size</summary>

浅色 Light　[灵感](ios-ideas-light.png) · [方案](ios-date-light.png) · [问答](ios-local-chat-light.png)

深色 Dark　[灵感](ios-ideas-dark.png) · [方案](ios-date-dark.png) · [问答](ios-local-chat-dark.png)

</details>

<a name="cycle"></a>

## 经期 · Cycle tracking

轻扫切换日期，在月历里多选补记，点「完成」后保存。默认仅本人可见。选择「共享我的全部经期记录」并确认后，当前绑定的伴侣才能查看。示例中的日期均为虚构数据。

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="ios-cycle-dark.png"><img src="ios-cycle-light.png" width="39%" alt="经期追踪 · 本机记录界面"></picture>
  <img src="ios-calendar.png" width="39%" alt="月历补记 · 虚构日期的多选示例">
</p>

<details>
<summary>查看原图 · Full size</summary>

浅色 Light　[经期追踪](ios-cycle-light.png)

深色 Dark　[经期追踪](ios-cycle-dark.png)

[月历补记](ios-calendar.png)

</details>

[记录、估算与共享说明](https://github.com/Douxiaozhu/partner-app/blob/189f5750a73600605d9ab41391ec10fffa6fcca1/docs/testing/cycle-tracking.md) · 日期估算不能确认排卵，不能用于诊断或避孕。

<a name="deepseek"></a>

## DeepSeek · 内测

以下两张图来自单独配置的 DeepSeek 内测包。点加号选择测试图片，右滑查看本机历史，点放大镜搜索对话。图中的历史记录来自合成测试，未使用真实手帐或私人消息。

<p align="center">
  <img src="ios-deepseek.png" width="39%" alt="独立内测包 · DeepSeek 对话入口">
  <img src="ios-history.png" width="39%" alt="独立内测包 · 测试对话历史">
</p>

<details>
<summary>查看原图 · Full size</summary>

[聊天](ios-deepseek.png) · [搜索与历史](ios-history.png)

</details>

公开源码不提供内测访问凭据。联网需要维护者按[配置指南](https://github.com/Douxiaozhu/partner-app/blob/189f5750a73600605d9ab41391ec10fffa6fcca1/server/ai/DEEPSEEK.md)单独启用服务。演示截图不能证明接口当前可用。

<a name="themes"></a>

## 外观 · Themes

同一份虚构手帐在浅色和深色模式下的首页。

<p align="center">
  <img src="ios-home-light.png" width="39%" alt="浅色模式 · 首页">
  <img src="ios-home-dark.png" width="39%" alt="深色模式 · 首页">
</p>

<details>
<summary>查看原图 · Full size</summary>

[浅色](ios-home-light.png) · [深色](ios-home-dark.png)

</details>

[首页](../../.github/README.md) · [版本](../catalog/README.md) · [源码](https://github.com/Douxiaozhu/partner-app/commit/189f5750a73600605d9ab41391ec10fffa6fcca1) · [旧版](../screenshots/ios-2.6.8/README.md) · [许可](../../LICENSING.md)
