<picture><source media="(prefers-color-scheme: dark)" srcset="cover-dark.png"><img src="cover-light.png" width="100%" alt="伴侣 Partner · 双人手帐。画面为 2.7.26 内测版的首页与计划。"></picture>

# 伴侣 2.7.26 · 界面图册

[项目首页](../../.github/README.md) · [约会与回忆](#days) · [双端共享](#sharing) · [AI 灵感](#ideas) · [经期追踪](#cycle) · [联网聊天](#deepseek) · [深浅主题](#themes)

**iPhone 65　/　Android 69**　下方截图来自模拟器，展示虚构日期、昵称和测试记录。打开单张图可以查看细节。公开预览版仍为 [2.7.12](https://github.com/Douxiaozhu/partner-app/releases/tag/v2.7.12-preview)。

These examples use synthetic data on simulators. They show the [2.7.26 test source](https://github.com/Douxiaozhu/partner-app/tree/archive/v2.7.26-source) and a separately marked private chat configuration. The public preview has a different feature set.

<a name="days"></a>

## 从计划到回忆 · A date together

首页看在一起的天数，计划页列出接下来的安排。见面后，约会和地点会留在回忆时间线上。

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="ios-home-dark.png"><img src="ios-home-light.png" width="31%" alt="首页 · 在一起 200 天与约会统计"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="ios-plans-dark.png"><img src="ios-plans-light.png" width="31%" alt="计划 · 去海边看日落等三条待安排约会"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="ios-memories-dark.png"><img src="ios-memories-light.png" width="31%" alt="回忆 · 约会时间线与地点"></picture>
</p>

<a name="sharing"></a>

## 共享 · iPhone 与 Android

两端都从底部「共享」进入双人聊天、AI 聊天和经期共享。左边是 iPhone，右边是 Android。实际入口会随平台与账号状态变化。共享页不会自动把 AI 问答发给伴侣。

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="ios-shared-dark.png"><img src="ios-shared-light.png" width="39%" alt="iPhone · 共享页"></picture>
  <img src="android-shared.png" width="40%" alt="Android · 共享页">
</p>

<a name="ideas"></a>

## AI 灵感与本机问答 · Local assistants

从首页点「AI 灵感」，选好偏好、时间和预算，就能在本机生成约会方案。中间的散步计划可以继续编辑，确认保存后才会加入计划。右图是公开源码里的本机问答，以上操作无需联网。

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="ios-ideas-dark.png"><img src="ios-ideas-light.png" width="31%" alt="AI 灵感 · 四种本机助手"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="ios-date-dark.png"><img src="ios-date-light.png" width="31%" alt="约会助手 · 本机生成的散步方案和加入计划按钮"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="ios-local-chat-dark.png"><img src="ios-local-chat-light.png" width="31%" alt="公开源码 · 本机问答与建议问题"></picture>
</p>

<a name="cycle"></a>

## 经期追踪 · Cycle tracking

轻扫切换日期，在月历里多选补记，点「完成」后保存。默认仅本人可见。选择「共享我的全部经期记录」并确认后，当前绑定的伴侣才能查看。示例中的日期均为虚构数据。

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="ios-cycle-dark.png"><img src="ios-cycle-light.png" width="39%" alt="经期追踪 · 本机记录界面"></picture>
  <img src="ios-calendar.png" width="39%" alt="月历补记 · 虚构日期的多选示例">
</p>

[记录、估算与共享说明](https://github.com/Douxiaozhu/partner-app/blob/189f5750a73600605d9ab41391ec10fffa6fcca1/docs/testing/cycle-tracking.md) · 日期估算不能确认排卵，不能用于诊断或避孕。

<a name="deepseek"></a>

## DeepSeek 聊天 · Private QA

以下两张是单独配置的内测界面。点加号选择测试图片，右滑查看本机历史，点放大镜搜索对话。图中的历史记录来自合成测试，未使用真实手帐或私人消息。

<p align="center">
  <img src="ios-deepseek.png" width="39%" alt="独立内测包 · DeepSeek 对话入口">
  <img src="ios-history.png" width="39%" alt="独立内测包 · 测试对话历史">
</p>

公开源码不提供内测访问凭据。联网需要维护者按[配置指南](https://github.com/Douxiaozhu/partner-app/blob/189f5750a73600605d9ab41391ec10fffa6fcca1/server/ai/DEEPSEEK.md)单独启用服务。演示截图不能证明接口当前可用。

<a name="themes"></a>

## 两种外观 · Light and dark

同一份虚构手帐在浅色和深色模式下的首页。

<p align="center">
  <img src="ios-home-light.png" width="39%" alt="浅色模式 · 首页">
  <img src="ios-home-dark.png" width="39%" alt="深色模式 · 首页">
</p>

[返回首页](../../.github/README.md) · [版本总表](../catalog/README.md) · [原始提交](https://github.com/Douxiaozhu/partner-app/commit/189f5750a73600605d9ab41391ec10fffa6fcca1) · [旧版相册截图](../screenshots/ios-2.6.8/README.md) · [许可范围](../../LICENSING.md)
