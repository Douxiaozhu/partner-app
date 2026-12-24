# Partner · 美国与日本开发内测

iPhone 2.7.20（59）与 Android 2.7.20-preview（63）使用独立的 `partner-ai-free-qa`。仅限实际身处美国或日本、年满 18 岁并经管理员逐人核验的开发人员。不可向公众分发此内测或向可能有未成年人访问的服务开放。未通过审核时可选择本机回复。请勿通过代理、更改语言或选择城市来代替地区核验。

- 繁體中文　限定在美國或日本的成年開發人員內測。符合的話題點一下就能傳送，可在頂端調整語氣。原文留在手機，金鑰只在 Cloudflare 輸入。
- English　Private development testing in the US or Japan for approved adults only. Send a matched topic in one tap. Choose the tone in the header. Journal text stays on device. Enter the key only in Cloudflare.
- 日本語　米国または日本国内の承認済み成人開発者向けです。対応する話題はワンタップで送信でき、口調は上部で変更できます。原文は端末内に残し、キーは Cloudflare だけに入力します。
- 한국어　미국 또는 일본 내 승인된 성인 개발자 전용입니다. 인식된 주제를 한 번에 전송하고 상단에서 말투를 바꿀 수 있어요. 일기 원문은 기기에 남으며 키는 Cloudflare에서만 입력합니다.

## 2.7.20 美国私人包自动绑定

1. 获准的成年开发人员在美国用原签名覆盖安装，保留有效登录或正常登录。打开「首页 → AI 灵感 → AI 聊天」，确认显示「Gemini 私人内测」。可以改用本机回复。打开页面、输入、插入手帐文字、离线预览或调整语气都不会触发 AI 请求。
2. 用“下雨天去哪约会”试问。输入框上方显示匹配的话题。如果想换语气，点顶部「温柔真诚」选择。点发送箭头即可请求回复，首次联网发送会自动激活当前安装。点推荐话题、追问或重试也会直接发送，不再弹窗。2.7.19 的授权和原始邀请期限保持不变。每个平台仅一台设备，邀请从签发起七天内可首次使用。**请勿转发工程、安装包或邀请。** 邀请与本机凭据都不应上传 Git 或进入日志。服务只核验安装授权和美国网络来源，不读取账号资料或登录令牌。
3. 绑定属于这台设备的当前安装。在同一安装更换账号不会撤销授权，只限已审核测试者使用。重装、清除数据或更换手机可能丢失授权。撤销时从测试 Worker 移除 `PILOT_INSTALL` 或更换对应平台的邀请摘要。若资格改变或需要交给其他人，先撤销。其它情况无需重复配对。

### 管理员说明

- 仓库内 `PartnerQAInvite.txt` 仅为停用标记。常规源码和自动构建不会自动授权。仅在隔离的私有打包副本中，为 iPhone 与 Android 分别生成 32 个随机字节，以 64 位小写十六进制写入 `ios/BetweenUs/PartnerQAInvite.txt` 和 `android/app/src/main/assets/PartnerQAInvite.txt`，无换行。不要修改或提交工作树中的占位文件。没有 Google 密钥或长期设备凭据随包分发。首次激活前，持有私包的人可能抢先绑定。
- 只在受限的开发测试 Worker 上设 `PILOT_ENABLED` 与 `INSTALL_ENABLED` 为字符串 `true`。保留 `GEMINI_SERVICE_TIER=free` 和 `ORIGINAL_TEXT_ENABLED=false`。审核项目及开发人员后，使用 Workers Secret `PILOT_INSTALL` 保存 `US:签发时的十位Unix秒数:iOS邀请摘要:Android邀请摘要`。摘要为 `digest("invite-v1:" + platform + ":" + invite)`，使用本目录 provider.mjs 的函数，平台为 `ios` 或 `android`。轮换时两个摘要均不能重复使用。保留 `GEMINI_API_KEY`，无需 `PILOT_REVIEW`。
- 手机独立生成安装凭据并保存在 iOS 本机钥匙串或 Android Keystore 加密存储中。普通 `POST /v1/ai/install/chat` 只带安装凭据及五项选项。只有服务在调用模型前明确返回 428 和 `invite_required`，客户端才补交一次邀请。Worker 仅向独立的 SQLite Durable Object 发送摘要，首次登记与额度预留在一个事务完成。另一台设备竞争同一张邀请会被拒绝。未激活的邀请到期失效，已激活设备可继续使用，直至撤销。按日清理的是用量计数，绑定摘要独立保留以防再用。没有使用手机硬件标识、账号、原数据库或第三方登录服务。首次绑定不会额外消耗推理次数。

## 传统设备授权与免费项目设置

已有私人自动授权包的测试者无需逐台操作。下文的授权行仅用于手动配对。

1. 在 [AI Studio 的项目页](https://aistudio.google.com/projects) 选择 **Partner AI JP Free QA**。应显示免费层级及“设置结算信息”。检查该项目没有关联结算账号，避免误用同账号下的其他项目。由项目所有者在 [API 密钥页](https://aistudio.google.com/api-keys) 为此项目创建专用密钥。按 [Google 的密钥指南](https://ai.google.dev/gemini-api/docs/api-key) 限制为 Gemini API。无需关联结算、充值或购买套餐。
2. 用原签名覆盖安装，登录伴侣。打开「首页 → AI 灵感 → AI 聊天 → 右上角选项 → 按设备授权（美国或日本）」。选择实际所在地「美国（US）」或「日本（JP）」。选项仅用于生成待审核的授权行，不会改变服务器对网络来源的检查。测试地址已预填。只在确认是自己管理的 Worker 时继续。复制 `PILOT_REVIEW` 下的完整一行。不要把登录令牌、身份证件、位置证据或密钥发给任何人。
3. 管理员独立核实开发用途、年龄、实际位置、未成年访问限制、条款及专用项目的免费状态后，打开 [Cloudflare 控制台](https://dash.cloudflare.com/) 的 Workers 和 Pages，选择 **partner-ai-free-qa** → 设置 → 变量和机密 → 添加，在类型下拉菜单选择 **Secret**。只添加缺少的项。已配置好密钥时，只需添加或更新设备授权。保存并部署到该测试 Worker。不要选择同账号下的正式服务。详情见 [Workers Secrets](https://developers.cloudflare.com/workers/configuration/secrets/)。

| 名称 | 由所有者填写 |
| --- | --- |
| `GEMINI_API_KEY` | 仅填写上一步免费专用项目的密钥。不要放入 App、Git、明文变量、截图、终端参数或聊天。 |
| `PILOT_REVIEW` | 填入已核准设备的整行授权信息。两部设备用英文逗号连接两行内容，中间不加空格或换行。最多两部。 |

两项保存后，核对控制台类型均为 **Secret**。如果密钥曾存为明文，应先撤销旧密钥，在同一专用免费项目生成替代密钥，移除同名明文变量后再以 Secret 保存。请勿打开或复制原明文变量的值。

4. 选择「使用话题模式」。用虚构内容试问“周末下雨怎么约会”，在输入框上方查看匹配的话题，点发送箭头。成功的在线回答明确标出 Gemini。未识别的话题只给本机提示。可追问“换一个”“简短一点”“展开说说”。后续轮次只沿用通用话题、版本和选项，模型看不到上一次问答。退出后清空会话，下次根据是否有私人邀请进入对应模式。
5. 授权从所示 UTC 日期算起，共七个 UTC 日。到期、实际所在地区变化、登录会话变更或更换设备时，重新核实后更新 `PILOT_REVIEW`。撤销时立即从该变量移除对应整行。停用全部设备时将 `PILOT_ENABLED` 改为字符串 `false`。更换项目、关联结算或改变测试范围前先停用。仅退出 App 不会在服务器上撤销已签发的独立授权。

## 数据范围与限制

- [Gemini 免费服务条款](https://ai.google.dev/gemini-api/terms)禁止提交个人、机密或敏感信息。输入和输出可能被 Google 保留、人工审核或用于改进产品。实际所在地须符合[可用地区](https://ai.google.dev/gemini-api/docs/available-regions)。本次额外限定美国和日本。每行只授权一个地区。Cloudflare 的国家判断是补充检查，无法取代管理员对实际地区、年龄和用途的核实。
- 手机只在本机识别九种话题。匹配后，点发送才会提交五个枚举值 `language`、`topic`、`variant`、`mode`、`tone`。Worker 仅使用预定义词汇拼出提示。问题、历史、日记、双方私聊、照片、经期、位置、账号及礼物开销不会作为提示发送。无任意原文接口，无自动保存或代发。手帐辅助限于本机识别话题。
- 传统手动授权模式把登录会话与目标地址通过 HMAC-SHA256 派生为独立测试凭据。仅将该专用凭据放在请求头中发给测试 Worker。显示的授权行只含管理员核准格式、UTC 日期和凭据摘要，格式为 `adult-pro-unbilled:US:YYYY-MM-DD:32位小写十六进制摘要` 或 `adult-pro-unbilled:JP:YYYY-MM-DD:32位小写十六进制摘要`。客户端不能自行签发服务端许可。此机制不查询原账号服务，不验证长期账号状态，也不绑定物理设备硬件。不要分享授权行或凭据。Worker 不把登录信息、授权、国家或客户端请求头复制到模型请求。
- 默认采用 [Gemini 3.1 Flash-Lite](https://ai.google.dev/gemini-api/docs/models/gemini-3.1-flash-lite) 标准免费层，单候选，上限 768 个输出 token、14 秒超时。拒绝被拦截、截断、含链接、工具调用或异常格式的回复。只接受最多 600 个 UTF-16 单元的文本，不重试、不切换付费模型。API 本身无法凭密钥在本 Worker 内验证计费状态，须持续核对[项目结算层级](https://ai.google.dev/gemini-api/docs/billing)。调用次数限制不能替代禁用结算。
- 入口按 IP 摘要每 60 秒限制 12 次。独立 SQLite Durable Object 对所有测试设备合计每个固定分钟 2 次、每个 UTC 日 10 次，失败也计次。只存限流摘要和计数，按日清理，不记录请求正文。实际 Google 配额可能更低。429 时等待后重试。401 检查登录，403 检查授权、地区、密钥和开关，其他错误可返回本机。Google 或 Cloudflare 不可用时，原账号、同步和本机功能不受影响。

## 维护

如果控制台找不到 Secret 选项，管理员可以在本机的交互式终端使用官方 Wrangler。进入仓库的 `server/ai` 目录，先确认登录的是目标测试账号。只执行需要更新的那一条命令。看到 `Enter a secret value` 提示再粘贴对应内容，按一次回车，切勿把值附在命令后面。

```sh
wrangler secret put GEMINI_API_KEY --name partner-ai-free-qa --config wrangler.free.toml
wrangler secret put PILOT_REVIEW --name partner-ai-free-qa --config wrangler.free.toml
```

更新 `PILOT_REVIEW` 会替换整份名单。要保留两台设备时，先在两台手机上核对并重取各自的授权行。配置变更后等约一分钟再试，避免在不同节点仍使用旧授权时反复请求。结束临时登录后执行 `wrangler logout`。若 Google 提示密钥无效，核对项目及密钥状态，从 AI Studio 使用复制按钮获取完整密钥，勿使用遮罩、名称、项目编号或带引号的配置行。

[独立配置](wrangler.free.toml) 默认关闭。测试部署可在隔离副本中把 `PILOT_ENABLED` 设为字符串 `true`，仍须 Google 密钥、相应模式的授权和匹配的网络来源才会调用。仓库中的常规配置和付费原文开关与此入口分离。使用官方 Wrangler，保留 `fetch_redirect_error` 兼容标志，确认新环境的限流命名空间未占用。不要误套用到已有服务。

```sh
node --test server/ai/worker.test.mjs server/ai/free.test.mjs
wrangler deploy --dry-run --config server/ai/wrangler.free.toml
```

匿名健康接口仅返回服务进程状态，不能证明 Gemini 已开通。无凭证的两种 POST 聊天都返回 401，原文与通用生成路径返回 404。真实成功需在实机上看到标注 Gemini 的回答。请勿将密钥、设备授权行、私人记录或日志提交到仓库。
