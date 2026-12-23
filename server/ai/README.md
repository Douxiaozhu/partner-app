# Partner AI · 独立 Worker

**未发布，默认本机模拟，真实 API、远端地址和预算均未启用。** 不需要密钥即可体验或运行下列测试。iOS 与 Android 的入口都是「首页 → AI 灵感」。Android 只使用标准 Java 与系统 HTTPS，无需 Google Play。

- **繁體中文**　預設使用本機模擬，不需要金鑰。回憶只在本機統計。上線前須核對年齡、實際所在地、服務條款及預算。
- **English**　The default local preview needs no key. Recaps stay on device. Verify age, audience, actual region, terms and budget before considering an online provider.
- **日本語**　初期設定は端末内のプレビューです。鍵は不要です。振り返りは端末内で集計します。外部サービスの検討前に年齢、利用者層、実際の地域、規約、予算を確認してください。
- **한국어**　기본 모드는 키가 필요 없는 기기 내 미리보기예요. 추억은 기기에서만 집계해요. 온라인 모델을 검토하기 전에 연령과 이용자층, 실제 지역, 약관, 예산을 확인하세요.

## 中国大陆与无网络环境

2.7.14 采用随应用打包的本机规则和五语文案。无需访问国外域名、Google Play、AI Worker 或供应商。首次安装在注册或登录页点「离线体验 AI 灵感」即可试用前三项，无法浏览手帐、查看回忆或保存计划。已打开手帐时，首页还可用本机回忆与计划草稿。这个承诺仅涉及本机 AI 功能，登录、绑定和数据同步仍需要自有服务器可达。

[Gemini 支持地区](https://ai.google.dev/gemini-api/docs/available-regions)未列出中国大陆。[服务条款](https://ai.google.dev/gemini-api/terms)要求仅在可用地区使用。真实接口保持关闭。即使误配允许地区，Worker 也拒绝来自 CN 的 Gemini 请求。不可用、来源不明或资格未核准时保留本机模式。不得借代理、城市选项或云端出口代替用户实际所在地。

固定条件下每个主题连续三轮提供六条不同内容。新增的 12 个城市只参与本机选择，旧版 v1 接口统一映射为 other。时长、准确时间和回忆不进入网络请求。线上接口仍只能从原来的三个编号中选两个。旧版应用的协议不变。

## 先在本机验证

从仓库根目录运行。Worker 只用 Node.js 24 内置测试库和内存 SQLite。两端测试的工具链与依赖见[贡献指南](../../CONTRIBUTING.md)。测试用合成会话和注入的 HTTP 响应，既不读取密钥，也不访问线上账号或模型。

```sh
node --test server/ai/worker.test.mjs
bash ios/Checks/run-domain.sh
bash android/checks/run.sh
bash docs/testing/interop/run.sh
bash docs/testing/contact-interop/run.sh
```

[共用样例](vectors.json)由三个实现分别校验。日期样例为本地时间 2030-01-05 09:15。手机保留精确时刻，网络只收到周末、上午等选项。文案请求不含城市和时间。

## 两种运行方式

1. **本机**　[Swift](../../ios/BetweenUs/PartnerAI.swift) 的 `origin` 与 [Java](../../android/app/src/main/java/app/betweenus/diary/PartnerAI.java) 的 `ORIGIN` 留空。手机直接组合五种语言的本机内容，离线也能换一组。约会或打卡建议可预填一至三小时计划，默认两小时。取消编辑不保存，新计划沿用原有保存和同步流程。纪念日文案可选择文本。回忆只按当前手帐的约会日期汇总，摘要函数只接收有记录的月份数及其中至少有两条记录的月份数。它没有联网入口。
2. **独立测试环境**　将 [配置示例](wrangler.example.toml) 复制为此目录下已忽略的 `wrangler.toml`。只使用新 Worker、独立的限流命名空间和独立的 SQLite Durable Object。示例中的 migration 仅创建 AI 计数器。不要绑定原 D1、R2、Pages 或修改同步路由。示例禁用公开预览、workers.dev 和可观测性，不包含部署命令。经单独授权、验证域名所有权和认证边界后，才在隔离测试构建中将上述两个常量设为专用 HTTPS 源，不能有端口、路径或查询。公开分支测试会核对常量仍为空。禁止用户输入服务地址。等待在线结果时可以主动切到本机。失败后显示本机建议，重试需要用户主动操作。

独立 Worker 只向固定的现有账号服务发送一次 `GET /v5/password/status`，仅传会话授权头。该旧接口对登录态校验成功才返回布尔值 `configured`，旧账号返回 false 也能使用。它不是用户资料查询。两端与 Worker 均拒绝重定向。该入口来自仓库历史源码，未实测生产连通性或线上协议。隔离联调必须将 [worker.mjs](worker.mjs) 中的 `accountStatus` 固定为已核验的隔离账号服务，使用测试账号。离线测试通过 `createWorker(send)` 注入替身，无需任何外部服务。

## HTTPS 契约

- `GET /v1/ai/health` 仅返回 `{"ok":true}`。不能据此判断账号服务、额度或 Gemini 可用。
- `POST /v1/ai/generate` 需要现有 Partner 会话的 Bearer 授权头和 JSON 对象。正文最多 512 字节。禁止 URL 参数、额外字段、任意提示词、嵌套对象、精确地点及图片。所有返回均为 `no-store`。

| 字段 | 允许值 |
| --- | --- |
| `kind` 与 `topic` | `date` 选 walk / art / food，`place` 选 cafe / meal / photo，`note` 选 warm / playful / poetic |
| `language` | zh-Hans / zh-Hant / en / ja / ko |
| `round` | 字符串 0 / 1 / 2，用于换一组 |
| `city` | other / beijing / shanghai / guangzhou / shenzhen / hangzhou / chengdu / taipei / tokyo / seoul |
| `budget` | low / mid / high，仅预算档位 |
| `day` 与 `slot` | weekday / weekend，morning / afternoon / evening |

前四个字段（kind、topic、language、round）始终必填。最后四个字段只允许并要求用于约会和餐饮打卡。示例请求与响应如下。

```json
{"kind":"note","topic":"playful","language":"ko","round":"2"}
```

```json
{"version":1,"source":"mock","kind":"note","language":"ko","ideas":["playful.2","playful.0"]}
```

Provider 通过 `generate(input, signal)` 对三条审阅过的建议作选择，只能返回一个 0 到 2 的编号。Worker 再给出一个不同的备选。手机校验主题、语言、数量和编号，按本机词表显示。没有可信地点数据源时，不返回商家、地址、营业状态或价格。任何新增 Provider 都需遵守同样的输入和输出边界，重新核验使用资格。禁止转发登录头、IP、账号、头像、名字、聊天、日记、照片、精确位置、礼物或开销。不要记录请求正文、完整 URL、响应正文或凭据。

| 状态 | 处理 |
| --- | --- |
| 400 / 404 / 405 | 拒绝不合规的输入、路径或方法 |
| 401 | 未登录或会话过期，AI 不清除原账号 |
| 403 | 未满足资格或预算上限，改用本机功能 |
| 429 | 限流，等待额度恢复，不自动重放 |
| 502 / 503 / 504 | 上游格式异常、服务不可用或超时，允许手动重试 |

## 费用与隐私边界

- [入口限流](https://developers.cloudflare.com/workers/runtime-apis/bindings/rate-limit/)按边缘节点及 IP 摘要每分钟 30 次。它不能提供全局硬上限。独立 [Durable Object](https://developers.cloudflare.com/durable-objects/api/sqlite-storage-api/) 用同步事务限制每会话每自然分钟 4 次、每天 20 次、所有会话合计每天 500 次。使用 UTC 时间窗口。新会话有独立额度。对象只存会话摘要、时间窗口和计数，次日由闹钟清理。缺少绑定或存储失败时停止。
- 认证超时 3 秒，资格校验及预算申请各 2 秒，推理 6.5 秒，模型最多 64 个输出 token，上游响应最多 8192 字节，客户端最多接收 1024 字节。按审定的单次费用上界在请求前扣减，失败不退回。预算是保守估算，必须覆盖输入、输出、推理等费用，还需在供应商端独立限制用量。此分支不启用计费。
- `AI_PROVIDER=mock`、`LIVE_ENABLED=false`、空模型和地区、`MAX_CALL_MICRO_USD=0`、`DAILY_BUDGET_MICRO_USD=0` 是交付值。费用变量单位均为百万分之一美元。选择真实模型需要同时具备已核准的模型标识、正数预留和预算、经审核的国家代码清单、真实服务资格及专用 Secret。单独设置密钥无法启用。
- **资格仍未核验。** 参考 [Gemini 条款](https://ai.google.dev/gemini-api/terms)及[官方开放地区](https://ai.google.dev/gemini-api/docs/available-regions)。开发使用者需满 18 岁，还须审查应用是否面向或可能被未满 18 岁者使用、开发用途、实际访问地区和分发范围。欧洲经济区、瑞士、英国的用户场景受付费服务限制。免费服务不得接收个人、机密或敏感资料。不要用代理、语言、手选城市或 Worker 出口推断或伪造资格。
- `ELIGIBILITY.check({subject, country})` 是未来受信的私有服务绑定，**本例不提供任何放行实现**。它需要独立核验本次会话、实际地区、成年及受众、免费层与条款，逐次返回一致的 subject、country 以及为真的 adult、audienceApproved、actualRegionVerified、freeTierAllowed、termsApproved。边缘国家信息只用于补充核对。缺少证明时使用本机功能，不使用客户端自报值或测试替身放行。
- 如果今后经核准，须由所有者在独立 Google Cloud 项目管理[专用 API Key](https://ai.google.dev/gemini-api/docs/api-key)，仅本人在 [Cloudflare Workers Secrets](https://developers.cloudflare.com/workers/configuration/secrets/) 配置 `GEMINI_API_KEY`。不要写入配置、客户端、日志、仓库或工作流。真实 [generateContent](https://ai.google.dev/api/generate-content) 只在上述条件全部成立后由 Worker 调用。这里未做真实请求。
