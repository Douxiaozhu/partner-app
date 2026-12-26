# Partner 2.7.26 · DeepSeek 内测

**配置范围**　仓库提供独立 Worker、双端客户端和离线测试。示例默认模拟、预算为零、周期接口关闭。私有内测服务的在线开关和限额由维护者在仓库外管理。不要用旧 Gemini 服务地址或密钥替代。公开源码的内测标识为 disabled，普通手帐与本机分析无需 API。

- **繁體中文**　獨立測試服務預設模擬，預算為零。金鑰只放在 Cloudflare Secret。週期日期在本機推算，只有逐次同意後才可傳送分組。
- **English**　This separate test Worker defaults to mock mode and zero budget. Store the key only as a Cloudflare Secret. Dates are calculated locally. Each analysis request requires separate consent to send coarse bands.
- **日本語**　専用テストサービスは初期設定でモック、予算はゼロです。鍵は Cloudflare Secret のみに保存します。日付は端末内で計算し、区分の送信は毎回の同意が必要です。
- **한국어**　전용 테스트 서비스의 기본 설정은 모의 응답이며 예산은 0입니다. 키는 Cloudflare Secret에만 보관하세요. 날짜는 기기에서 계산하며 구간을 보내려면 매번 동의해야 합니다.

## 接口和数据范围

手机只访问独立的 `partner-ai-deepseek-qa.<自有子域>.workers.dev`。客户端私有构建和 Worker 主机名须一致。新客户端不向原 Gemini 接口重试。旧版仍走原服务。服务端只有一个固定的模型出口，不转发来访请求头，不允许重定向，不记录请求正文或上游原始错误。

| 请求 | 输入和限制 | 结果 |
| --- | --- | --- |
| GET /v1/ai/health | 无认证，不调用模型 | 仅返回 `{"ok":true}`。只确认到 Worker 的连通性 |
| POST /v1/ai/ask | 私有包标识、语言、语气、当前公开问题、最近两轮中的 DeepSeek 提问及可选单张 JPEG。拒绝其他字段和远端图像 URL | 文本回复，模拟结果明确标注。图片只随这一轮发送 |
| POST /v1/ai/cycle | 额外要求 CYCLE_ENABLED 和客户端逐次同意。只接受下方四个字段 | 模型只能选择 history、variation 或 trend。客户端显示本地已有的解读文字，忽略模拟或错误响应 |

以下为合成示例。语言仅供 Worker 校验，模型只收到其余三项。具体日期、周期长度、症状、流量、测试结果、身份、伴侣数据都不在载荷中。

```json
{"language":"zh-Hans","history":"short","variation":"narrow","trend":"similar"}
```

- history 为 short（3 至 4 个完整间隔）或 extended（5 至 6 个）。
- variation 为 narrow（最大与最小间隔相差不超过 3 天）或 wide。
- trend 为 shorter、similar 或 longer。最近一次间隔在中位数上下 1 天内计为 similar。
- 分组仍可能属于健康信息。网络不可用、未授权或缺少可靠记录时保留本机功能。禁止将私人资料粘贴到通用聊天。内容过滤无法识别所有敏感信息。见[本机规则](../../docs/testing/cycle-tracking.md)和 [DeepSeek 隐私政策](https://cdn.deepseek.com/policies/zh-CN/deepseek-open-platform-privacy-policy.html)。

## 离线核对

使用 Node 24 在仓库根目录执行 `node --test server/ai/deepseek.test.mjs`。测试用合成标识、替身网络和内存配额，既不向 Cloudflare 发送数据，也不使用真实密钥。全套见 `docs/testing/interop/run.sh`。

## 仅在获准后配置

1. 单独审核[服务协议](https://cdn.deepseek.com/policies/zh-CN/deepseek-open-platform-terms-of-service.html)、使用地、年龄、用途、数据处理范围和[官方计费](https://api-docs.deepseek.com/zh-cn/quick_start/pricing/)。不要在真实预算和使用资格未确认时启用。
2. 以 [wrangler.deepseek.example.toml](wrangler.deepseek.example.toml) 为模板，保留独立的 SQLite Durable Object 和入口限流绑定，不挂载用户 D1、R2 或登录服务。关闭正文日志和跟踪。首次部署应保持 mock。旧的免费 Worker 不需要修改。
3. 用 [Cloudflare Secrets](https://developers.cloudflare.com/workers/configuration/secrets/) 设置 CHAT_BUILD_SHA256。它是对 UTF-8 字符串 `partner-ai-v1:chat-build-v1:` 加本批私有包标识的完整 SHA-256 小写十六进制摘要。客户端标识仅在仓库外的私有构建中注入。任何内置标识都可被提取，仅适合限制分发的内测，不能当作可靠的设备身份或公开应用凭证。可通过删除摘要撤销整批访问。
4. 仅由项目所有者在独立测试 Worker 的设置中添加类型为 **Secret** 的 DEEPSEEK_API_KEY。不可放进明文变量、手机、示例文件、聊天、命令参数或 Git。不要读取或复用 GEMINI_API_KEY。
5. 单独核准后才能改为 AI_PROVIDER=deepseek 和 LIVE_ENABLED=true。模型固定为 [deepseek-flash](https://api-docs.deepseek.com/zh-cn/guides/vision/)，非流式，单次上游超时 18 秒。回答上限 1400 tokens，周期[结构化输出](https://api-docs.deepseek.com/guides/json_mode/)上限 64 tokens。模型或费用变动需重新审核。CYCLE_ENABLED 为单独开关，保持 false 即可只验证普通聊天。
6. MAX_CALL_MICRO_CNY 和 DAILY_MICRO_CNY 使用百万分之一元为单位的正整数。前者需按当期价格、输入上限、图片和输出上限保守估计单次最高费用，后者为每日预留总额。缺失、无效、为零或余额不足均拒绝真实请求。共享账本按 UTC 日累计，在调用之前原子预留，失败和超时不返还。该预留不是官方账单，需另外核对平台余额和费用告警。
7. 入口每 IP 每分钟 12 次，SQLite 账本按内测包每分钟 4 次、每天 20 次，项目每天 500 次。聊天和周期共用额度。只用合成内容验证。停用时先关闭 LIVE_ENABLED 和 CYCLE_ENABLED，切回 mock，预算归零并移除密钥。超时不自动重发。

## 联网验收和排查

1. 在「共享 → AI 聊天」点顶部 DeepSeek 菜单，选择「检查 AI 连接」。成功表示手机能访问 Worker。此步骤不检查密钥、账户余额或模型，不能用它判断推理成功。
2. 检查 Worker 版本和 `wrangler secret list` 列出的名称及类型，两项绑定均应为 `secret_text`。仅由持有人在 Cloudflare 隐藏输入中更新专用密钥。不要读取或展示值，不要将上游响应正文、请求头或提示正文写入日志。
3. 用合成问题检查已知计算结果，再发送不含个人信息的图形，核对左右顺序和颜色。两次都要核对响应来源为 `deepseek`。用四组虚构日期验证本机估算，先取消分析，再单次同意。只有收到受支持的重点代码后才能显示「DeepSeek 选取的重点」。
4. 任何模型请求在发出前预留额度。状态不明时先排查，不要连续重试。内测包不会自动充值或切换其他模型。

只有通过内测标识校验的请求才可能收到以下上游错误分类。手机端只显示本地文案。公开健康页不包含这些内容。

| 内测返回 | 含义与处理 |
| --- | --- |
| `429 provider_quota` | 上游报告 402。由服务维护者检查该密钥对应的 API 账户余额。余额恢复后再手动测试 |
| `429 limited` | 入口、计数器或上游限流。等待相应时间窗口结束 |
| `502 provider_access` | 上游报告 401 或 403。确认专用密钥状态和服务权限。不要索取用户密码 |
| `502 provider_request` | 上游拒绝格式或参数。复核已批准的模型、消息格式和图片限制 |
| `502 unavailable` 或 `504 timeout` | 暂时不可用、响应不符合协议或超时。保留本机功能，检查服务状态 |

参阅 [DeepSeek 错误码](https://api-docs.deepseek.com/zh-cn/quick_start/error_codes/) 和 [Cloudflare Secret 配置](https://developers.cloudflare.com/workers/configuration/secrets/)。

## 回归重点

先验未授权、超额与预算为零，再检查模拟答复、超时、错误响应和撤销。切换账号，确认不同账号或访客的历史分开。打开旧会话，确认旧版提问、标题、头像、回复和图片均未自动发给新模型。用四次合成经期测试周期分析，取消时不得发出请求，修改或关闭页面后不得采用过期结果。只读伴侣页不提供联网分析。
