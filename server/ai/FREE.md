# Partner · 美国与日本开发内测

iPhone 2.7.18（57）与 Android 2.7.18-preview（61）使用独立的 `partner-ai-free-qa`。仅限实际身处美国或日本、年满 18 岁并经管理员逐人核验的开发人员。不可向公众分发此内测或向可能有未成年人访问的服务开放。未通过审核时使用本机模式。请勿通过代理、更改语言或选择城市来代替地区核验。

- 繁體中文　限定在美國或日本的成年開發人員內測。先核對一般話題和語氣。原文留在手機，金鑰只在 Cloudflare 輸入。
- English　Private development testing in the US or Japan for approved adults only. Confirm the generic topic and tone. Journal text stays on device. Enter the key only in Cloudflare.
- 日本語　米国または日本国内の承認済み成人開発者向けです。一般的な話題と口調を確認します。原文は端末内に残し、キーは Cloudflare だけに入力します。
- 한국어　미국 또는 일본 내 승인된 성인 개발자 전용입니다. 주제와 어조를 확인하세요. 일기 원문은 기기에 남으며 키는 Cloudflare에서만 입력합니다.

## 已部署内测的启用步骤

1. 在 [AI Studio 的项目页](https://aistudio.google.com/projects) 选择 **Partner AI JP Free QA**。应显示免费层级及“设置结算信息”。检查该项目没有关联结算账号，避免误用同账号下的其他项目。由项目所有者在 [API 密钥页](https://aistudio.google.com/api-keys) 为此项目创建专用密钥。按 [Google 的密钥指南](https://ai.google.dev/gemini-api/docs/api-key) 限制为 Gemini API。无需关联结算、充值或购买套餐。
2. 用原签名覆盖安装，登录伴侣。打开「首页 → AI 灵感 → AI 聊天 → 右上角选项 → Gemini 免费内测」。选择实际所在地「美国（US）」或「日本（JP）」。选项仅用于生成待审核的授权行，不会改变服务器对网络来源的检查。测试地址已预填。只在确认是自己管理的 Worker 时继续。复制 `PILOT_REVIEW` 下的完整一行。不要把登录令牌、身份证件、位置证据或密钥发给任何人。
3. 管理员独立核实开发用途、年龄、实际位置、未成年访问限制、条款及专用项目的免费状态后，打开 [Cloudflare 控制台](https://dash.cloudflare.com/) 的 Workers 和 Pages，选择 **partner-ai-free-qa** → 设置 → 变量和机密 → 添加，在类型下拉菜单选择 **Secret**。只添加缺少的项。已配置好密钥时，只需添加或更新设备授权。保存并部署到该测试 Worker。不要选择同账号下的正式服务。详情见 [Workers Secrets](https://developers.cloudflare.com/workers/configuration/secrets/)。

| 名称 | 由所有者填写 |
| --- | --- |
| `GEMINI_API_KEY` | 仅填写上一步免费专用项目的密钥。不要放入 App、Git、明文变量、截图、终端参数或聊天。 |
| `PILOT_REVIEW` | 填入已核准设备的整行授权信息。两部设备用英文逗号连接两行内容，中间不加空格或换行。最多两部。 |

两项保存后，核对控制台类型均为 **Secret**。如果密钥曾存为明文，应先撤销旧密钥，在同一专用免费项目生成替代密钥，移除同名明文变量后再以 Secret 保存。请勿打开或复制原明文变量的值。

4. 选择「使用话题模式」。用虚构内容试问“周末下雨怎么约会”，核对预览，选语气，点击「发给 Gemini」。成功的在线回答明确标出 Gemini。未识别的话题只给本机提示。可追问“换一个”“简短一点”“展开说说”。后续轮次只沿用通用话题、版本和选项，模型看不到上一次问答。退出后清空会话，下次从本机模式开始。
5. 授权从所示 UTC 日期算起，共七个 UTC 日。到期、实际所在地区变化、登录会话变更或更换设备时，重新核实后更新 `PILOT_REVIEW`。撤销时立即从该变量移除对应整行。停用全部设备时将 `PILOT_ENABLED` 改为字符串 `false`。更换项目、关联结算或改变测试范围前先停用。仅退出 App 不会在服务器上撤销已签发的独立授权。

## 数据范围与限制

- [Gemini 免费服务条款](https://ai.google.dev/gemini-api/terms)禁止提交个人、机密或敏感信息。输入和输出可能被 Google 保留、人工审核或用于改进产品。实际所在地须符合[可用地区](https://ai.google.dev/gemini-api/docs/available-regions)。本次额外限定美国和日本。每行只授权一个地区。Cloudflare 的国家判断是补充检查，无法取代管理员对实际地区、年龄和用途的核实。
- 手机只在本机识别九种话题。每次确认后发送五个枚举值 `language`、`topic`、`variant`、`mode`、`tone`。Worker 仅使用预定义词汇拼出提示。问题、历史、日记、双方私聊、照片、经期、位置、账号及礼物开销不会作为提示发送。无任意原文接口，无自动保存或代发。手帐辅助限于本机识别话题。
- 应用把登录会话与目标地址通过 HMAC-SHA256 派生为独立测试凭据。仅将该专用凭据放在请求头中发给测试 Worker。显示的授权行只含管理员核准格式、UTC 日期和凭据摘要，格式为 `adult-pro-unbilled:US:YYYY-MM-DD:32位小写十六进制摘要` 或 `adult-pro-unbilled:JP:YYYY-MM-DD:32位小写十六进制摘要`。客户端不能自行签发服务端许可。此机制不查询原账号服务，不验证长期账号状态，也不绑定物理设备硬件。不要分享授权行或凭据。Worker 不把登录信息、授权、国家或客户端请求头复制到模型请求。
- 默认采用 [Gemini 3.1 Flash-Lite](https://ai.google.dev/gemini-api/docs/models/gemini-3.1-flash-lite) 标准免费层，单候选，上限 768 个输出 token、9 秒超时。拒绝被拦截、截断、含链接、工具调用或异常格式的回复。只接受最多 600 个 UTF-16 单元的文本，不重试、不切换付费模型。API 本身无法凭密钥在本 Worker 内验证计费状态，须持续核对[项目结算层级](https://ai.google.dev/gemini-api/docs/billing)。调用次数限制不能替代禁用结算。
- 入口按 IP 摘要每 60 秒限制 12 次。独立 SQLite Durable Object 对所有测试设备合计每个固定分钟 2 次、每个 UTC 日 10 次，失败也计次。只存限流摘要和计数，按日清理，不记录请求正文。实际 Google 配额可能更低。429 时等待后重试。401 检查登录，403 检查授权、地区、密钥和开关，其他错误可返回本机。Google 或 Cloudflare 不可用时，原账号、同步和本机功能不受影响。

## 维护

如果控制台找不到 Secret 选项，管理员可以在本机的交互式终端使用官方 Wrangler。进入仓库的 `server/ai` 目录，先确认登录的是目标测试账号。只执行需要更新的那一条命令。看到 `Enter a secret value` 提示再粘贴对应内容，按一次回车，切勿把值附在命令后面。

```sh
wrangler secret put GEMINI_API_KEY --name partner-ai-free-qa --config wrangler.free.toml
wrangler secret put PILOT_REVIEW --name partner-ai-free-qa --config wrangler.free.toml
```

更新 `PILOT_REVIEW` 会替换整份名单。要保留两台设备时，先在两台手机上核对并重取各自的授权行。配置变更后等约一分钟再试，避免在不同节点仍使用旧授权时反复请求。结束临时登录后执行 `wrangler logout`。若 Google 提示密钥无效，核对项目及密钥状态，从 AI Studio 使用复制按钮获取完整密钥，勿使用遮罩、名称、项目编号或带引号的配置行。

[独立配置](wrangler.free.toml) 默认关闭。测试部署可在隔离副本中把 `PILOT_ENABLED` 设为字符串 `true`，仍须两个 Secret 和匹配的美国或日本网络来源才会调用。仓库中的常规配置和付费原文开关与此入口分离。使用官方 Wrangler，保留 `fetch_redirect_error` 兼容标志，确认新环境的限流命名空间未占用。不要误套用到已有服务。

```sh
node --test server/ai/worker.test.mjs server/ai/free.test.mjs
wrangler deploy --dry-run --config server/ai/wrangler.free.toml
```

匿名健康接口仅返回服务进程状态，不能证明 Gemini 已开通。未授权 POST 聊天返回 401，原文与通用生成路径返回 404。真实成功需在实机上看到标注 Gemini 的回答。请勿将密钥、设备授权行、私人记录或日志提交到仓库。
