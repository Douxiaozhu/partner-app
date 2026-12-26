# Partner · Gemini 免费开发内测

## 2.7.25 内测包

底栏「共享」集中两人聊天、AI 聊天和经期共享。内测 Gemini 页右滑打开全屏历史，左滑回到聊天。点右上角放大镜搜索本机问题和回复，点结果跳到对应消息。

在私有内测包点「共享 → AI 聊天」或登录页「Gemini 在线聊天」，直接发送一般问题。点加号选择一张非私人测试图，点右上角头像查看数据说明。可从历史列表继续对话或点更多选项删除。手机只请求 Cloudflare，由独立 Worker 调用 Gemini。新版通道不按 IP 地区筛选，无需登录、邀请码、绑定设备或逐条确认。仅供符合[使用条款](https://ai.google.dev/gemini-api/terms)和[地区要求](https://ai.google.dev/gemini-api/docs/available-regions)的成年开发者内测。免费服务可能人工审核，禁止发送个人、机密或敏感内容。

底部「共享」集中兩人聊天、AI 聊天和經期共享。內測 Gemini 頁面向右滑可開啟全螢幕歷程，向左滑返回。點右上角放大鏡，在本機搜尋問題和回覆，點選結果可跳至對應訊息。

私有內測版可從「共享」或登入頁直接開啟 Gemini 聊天。點加號選擇一張非私人測試圖，點右上角頭像查看資料說明。可從歷程繼續或刪除本機對話。手機只連線至 Cloudflare，由 Worker 呼叫 Gemini。新通道不依 IP 地區篩選，無須登入、邀請碼、裝置綁定或逐次確認。僅供符合 Google 條款及地區資格的成年開發者內測。免費服務可能人工審查，請勿傳送個人、機密或敏感內容。

The Shared tab brings together partner chat, AI chat and cycle sharing. In the private Gemini build, swipe right for full-screen history and left to return. Tap the top-right search icon to find questions and replies on this device. Select a result to jump to the matching exchange.

Open Gemini from Shared or sign-in in the private build. Tap + to attach a non-private test image, tap your avatar for privacy details. Resume or delete a local chat from history. The app sends one request to Cloudflare. The Worker calls Gemini without an IP country check on this channel. No sign-in, invitations, device enrollment or per-message confirmations are needed. Only eligible adult developers in [supported regions](https://ai.google.dev/gemini-api/docs/available-regions) may test. Free requests may be reviewed by people. Keep personal, confidential and sensitive content out of chat.

「共有」タブから二人のチャット、AI チャット、周期の共有を開けます。非公開版の Gemini で右にスワイプすると履歴を全画面で表示し、左にスワイプすると戻ります。右上の虫眼鏡で端末内の質問と回答を検索し、結果をタップすると該当のやり取りに移動できます。

非公開テスト版では「共有」またはログイン画面から Gemini を開けます。＋で公開可能なテスト画像を1枚添付し、右上のアイコンで送信内容を確認できます。端末内の履歴からチャットを再開・削除できます。端末から Cloudflare に送信し、Worker が Gemini を呼び出します。この経路で IP の地域判定は行いません。ログイン、招待、端末登録、送信ごとの確認は不要です。利用規約と地域要件を満たす成人開発者のみが対象です。人による確認があり得るため、個人情報や機密・センシティブな内容を送信しないでください。

공유 탭에서 둘만의 채팅, AI 채팅과 생리 주기 공유를 열 수 있어요. 비공개 Gemini 화면에서 오른쪽으로 밀면 전체 화면 기록이 열리고 왼쪽으로 밀면 돌아가요. 오른쪽 위 돋보기로 기기에 저장된 질문과 답변을 검색하고 결과를 눌러 해당 메시지로 이동하세요.

비공개 테스트 버전의 공유 탭이나 로그인 화면에서 Gemini를 여세요. ＋로 공개 가능한 테스트 이미지 한 장을 첨부하고 오른쪽 위 프로필에서 전송 항목을 확인할 수 있어요. 기기의 기록에서 대화를 이어 가거나 삭제할 수 있어요. 휴대폰이 Cloudflare로 보내면 Worker가 Gemini를 호출합니다. 이 경로에서는 IP 지역을 확인하지 않으며 로그인, 초대, 기기 등록, 매번 확인이 필요 없어요. Google 약관과 지역 조건을 충족하는 성인 개발자만 사용할 수 있어요. 사람이 검토할 수 있으므로 개인 정보, 기밀 또는 민감한 내용을 보내지 마세요.

<a id="link-check"></a>

### 检查手机到 Cloudflare 的连接

在聊天页顶部点「Gemini → 检查 AI 连接」。手机只向同一内测 Worker 发送一次匿名 `GET /v1/ai/health`，不带聊天正文、图片、登录会话或内测包标识，不调用模型。仅接受原 HTTPS 地址的 200 响应、`application/json` 和不超过 128 字节的 `{"ok":true}`，拒绝重定向。检查最多等待 10 秒，可以停止或重新检查。正常发送无需先检查。

- 检查失败时按提示区分离线、域名解析失败、连接中断、超时和安全连接错误。先排查手机到这个域名的网络。其他同步服务使用不同地址。
- 检查成功仅代表本次访问到了健康接口。它不验证密钥、可用地区、Google 服务、配额或图片识别能力。Google [可用地区](https://ai.google.dev/gemini-api/docs/available-regions)和[条款](https://ai.google.dev/gemini-api/terms)仍适用。
- 问答仍走一次 `POST /v1/ai/ask`。聊天请求在客户端最多等待 45 秒，读取等待为 28 秒。Android 建连等待为 10 秒。超时不能证明请求未被处理，手动重发可能再次消耗额度。客户端不会在后台自动补发。
- 手机先将单张测试图片重编码为最长边不超过 960 像素的 JPEG，必要时缩到 640 像素，目标上限 160 KiB。含有细小文字的图片可能损失细节。Worker 原有的 384 KiB JPEG 限制、收包时限和模型时限均未改动。

### 从手机到 Gemini

~~~text
iPhone / Android  ── HTTPS POST /v1/ai/ask ──>  partner-ai-free-qa
                                                 │
                                                 └── generateContent ──> Gemini
手机显示回答       <── { kind, source, text, … } ──  Worker 验证响应  <─────┘
~~~

- 用户点发送才提交 `language`、`tone`、`question`、`context`，可选 `image` 为当次选择的单张 JPEG 的标准 Base64。客户端缩至最长 960 像素并重新编码。Worker 限正文 548864 字节、图片 384 KiB、最长 1024 像素，检查 JPEG 结构并去除 APP 和注释段，通过 `inlineData` 调用官方模型。禁止远程 URL 或个人照片。
- 每条提问最多 1200 个 UTF-16 单元，允许换行。Worker 校验正文、字段和历史，拒绝附加身份、链接、额外字段等数据。筛查不能识别所有个人信息，也可能拦截包含敏感词的普通问题。Google 可能保留和人工审核问答。请遵守 [Gemini 服务条款](https://ai.google.dev/gemini-api/terms)与[可用地区](https://ai.google.dev/gemini-api/docs/available-regions)。
- Worker 仅调用固定的 Gemini 3.1 Flash-Lite 官方端点，单候选，最多 2048 个输出 token，返回至多 4096 个 UTF-16 单元的纯文本。模型调用超时 14 秒。拒绝截断、工具调用、非文本或被拦截的回复。错误仅返回简短错误码。网络失败或收到 429 后不自动重发。
- 2.7.22 及更新的内测包共享 `/v1/ai/ask`。这条路径不读取 `request.cf.country`，也不做手机定位、SIM、语言或时区判断。换网无需授权。仅向满足实际使用地、年龄和免费服务条款的成年开发者分发。遵守上游拒绝与配额，不设置替代出口或伪造地区。
- 上下文限本对话最近两条成功提问，历史回复、旧图、头像、账号、私人手帐、私聊和经期数据均不自动上传。历史仅在本机分账号加密保存，最多 20 段，每段 24 轮，不保存图片。清理元数据无法消除画面中的隐私，请仅使用公开的合成素材。

### 管理员配置和撤销

1. 公开仓库默认停用联网。私有打包工作区生成 32 字节随机值，编码为 64 位小写十六进制。使用原资源文件名 `PartnerQAInvite.txt`，写入前缀 `chat-v1:` 与该值，无换行。iOS 放在私有工程的 `BetweenUs`，Android 放在私有构建目录的 `app/src/main/assets`。公开工程中的占位文件保持禁用。切勿将私有工作区、构建标识或打包文件提交到 Git。
2. 请求仅向固定的自有 Worker 添加 `Authorization` 头，类型为 `PartnerBuild`。Worker 的私有配置 `CHAT_BUILD_SHA256` 使用 `provider.mjs` 的 `digest` 函数对 `chat-build-v1:` 与原随机值拼接的字符串计算摘要。该值与 Gemini 密钥、账号、设备及旧版安装邀请无关。服务端不会把该请求头、网络信息或其他客户端身份转发给 Google。
3. 仅在独立且未关联结算的免费项目内测。由所有者通过 [Cloudflare Secret](https://developers.cloudflare.com/workers/configuration/secrets/) 设置 `GEMINI_API_KEY`。测试 Worker 使用 `PILOT_ENABLED=true`、`QUESTIONS_ENABLED=true`、`DIRECT_ENABLED=true`、`GEMINI_SERVICE_TIER=free`、`ORIGINAL_TEXT_ENABLED=false`。旧客户端的开关和 Secret 可保留。直接聊天不需要旧版的安装凭据、审核行或设备数据库。
4. 包内标识可被提取，不能证明某一台设备或某一个人的身份。仅私下交给符合资格的成年开发人员。泄露时将 `DIRECT_ENABLED` 设为 `false`，重新生成共享标识、更新摘要并分发新包。设置 `PILOT_ENABLED=false` 会停用整个测试 Worker 的聊天服务。请勿把这套内测配置用于公开发行。

## 历史兼容 · 2.7.21 及更早版本

以下流程仅适用于旧包和手动授权的话题模式。2.7.22 及更新的私人包无需操作。

iPhone 2.7.21（60）与 Android 2.7.21-preview（64）使用独立的 `partner-ai-free-qa`。仅限实际身处美国或日本、年满 18 岁并经管理员逐人核验的开发人员。不可向公众分发此内测或向可能有未成年人访问的服务开放。未通过审核时可选择本机回复。请勿通过代理、更改语言或选择城市来代替地区核验。

- 繁體中文　美國成年開發人員的私人版可直接向 Gemini 提出各類一般問題。送出時，這次提問與最近兩個成功送出的問題會經測試 Worker 傳給 Google。點「切換話題」即可清除後續提問的上下文。請勿輸入個人、機密或敏感資料。手帳、私聊與本機草稿和一般問答分開。美日手動授權與離線回覆保留原有話題。
- English　Private builds for approved adult developers in the US accept general questions beyond the original topics. Tapping Send passes the question and up to two prior successful questions through the test Worker to Google. Switch topics to reset that context. Never enter personal, sensitive or confidential information. Diary entries, private chats and local drafts stay separate. Offline replies and manual enrollment in the US and Japan retain the topic menu.
- 日本語　米国内の承認済み成人開発者向け限定版では、話題を限定せず一般的な質問ができます。送信時に今回と直近2件までの送信に成功した質問をテスト用 Worker 経由で Google に送ります。話題を切り替えると文脈がリセットされます。個人情報や機密情報を入力しないでください。手帳、個人間の会話、端末内の下書きは質問に含めません。日米の手動承認とオフライン回答では従来の話題を使います。
- 한국어　미국의 승인된 성인 개발자용 비공개 빌드에서 주제에 제한 없이 일반 질문을 할 수 있어요. 보내기를 누르면 현재 질문과 최근 전송에 성공한 질문 최대 2개를 테스트 Worker를 통해 Google로 보내요. 주제를 바꾸면 이전 질문을 제외해요. 개인·민감·기밀 정보는 입력하지 마세요. 일기, 개인 채팅, 기기 내 초안은 별도로 보관해요. 미국과 일본의 수동 승인과 오프라인 답변에는 기존 주제가 유지돼요.

## 2.7.21 美国私人包普通问答

1. 获准的成年开发人员在美国用原签名覆盖安装，保留有效登录或正常登录。打开「首页 → AI 灵感 → AI 聊天」，确认显示「Gemini 私人内测」。可以改用本机回复。打开页面、输入、在本机模式插入手帐文字、离线预览或调整语气都不会触发 AI 请求。
2. 试问“为什么天空是蓝色的？”。点一次发送后即可等待回复，语气可在顶部调整。首次使用时由 Worker 绑定本机，每个平台限一台，邀请自签发起七天内有效。2.7.19 和 2.7.20 的授权与原始期限不变。**请勿转发工程、安装包或邀请。** 只核验设备授权和美国网络来源，不读取账号或登录令牌。不要将授权信息放入 Git 或日志。
3. 绑定属于这台设备的当前安装。在同一安装更换账号不会撤销授权，只限已审核测试者使用。重装、清除数据或更换手机可能丢失授权。撤销时从测试 Worker 移除 `PILOT_INSTALL` 或更换对应平台的邀请摘要。若资格改变或需要交给其他人，先撤销。其它情况无需重复配对。

### 发送范围

- 点击发送、追问、推荐问题或重试后，当前问题原文与本轮最近两条成功发送的普通问题会经自有测试 Worker 发给 Google。模型回复不会作为下一轮输入。点「切换话题」、切换模式或清空、关闭页面会清除后续请求使用的上下文。已发出的请求无法撤回。
- 每个问题最多 600 个 UTF-16 单元，限单行。**只问公开、非敏感的问题。** 不要输入手帐、私聊或任何个人、敏感、机密信息，不用于医疗建议。Google 可能保存并人工审核问答。客户端和 Worker 都检查常见联系方式、凭据、敏感词和隐藏控制符。规则无法识别所有隐私，不能保证自动脱敏。
- 私人问答无手帐导入按钮。切换到本机回复后可用加号选择草稿。切回时本机草稿不会带入联网输入框。手帐和私聊不接入模型。

### 管理员说明

- 仓库内 `PartnerQAInvite.txt` 仅为停用标记。常规源码和自动构建不会自动授权。仅在隔离的私有打包副本中，为 iPhone 与 Android 分别生成 32 个随机字节，以 64 位小写十六进制写入 `ios/BetweenUs/PartnerQAInvite.txt` 和 `android/app/src/main/assets/PartnerQAInvite.txt`，无换行。不要修改或提交工作树中的占位文件。没有 Google 密钥或长期设备凭据随包分发。首次激活前，持有私包的人可能抢先绑定。
- 只在受限的开发测试 Worker 上设 `PILOT_ENABLED` 与 `INSTALL_ENABLED` 为字符串 `true`。启用普通问答还需在同一独立测试 Worker 设置 `QUESTIONS_ENABLED="true"`。该开关在仓库中默认关闭，关闭后旧版通用话题授权仍可使用。保留 `GEMINI_SERVICE_TIER=free` 和 `ORIGINAL_TEXT_ENABLED=false`。审核项目及开发人员后，使用 Workers Secret `PILOT_INSTALL` 保存 `US:签发时的十位Unix秒数:iOS邀请摘要:Android邀请摘要`。摘要为 `digest("invite-v1:" + platform + ":" + invite)`，使用本目录 provider.mjs 的函数，平台为 `ios` 或 `android`。轮换时两个摘要均不能重复使用。保留 `GEMINI_API_KEY`，无需 `PILOT_REVIEW`。
- 手机独立生成安装凭据并保存在 iOS 本机钥匙串或 Android Keystore 加密存储中。新版 `POST /v1/ai/install/ask` 仅接受 `language`、`tone`、`question` 和字符串数组 `context`。旧版 `POST /v1/ai/install/chat` 只带安装凭据及五项选项。两者共用安装授权和 Gemini 项目配额。只有服务在调用模型前明确返回 428 和 `invite_required`，客户端才补交一次邀请。Worker 仅向独立的 SQLite Durable Object 发送摘要，首次登记在一个事务内完成。另一台设备竞争同一张邀请会被拒绝。未激活的邀请到期失效，已激活设备可继续使用，直至撤销。旧用量计数不再参与判断。绑定摘要独立保留以防再用。没有使用手机硬件标识、账号、原数据库或第三方登录服务。首次绑定不会额外消耗推理次数。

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
- 仅对旧包和美日手动授权，手机在本机识别九种话题。匹配后，点发送才会提交五个枚举值 `language`、`topic`、`variant`、`mode`、`tone`。Worker 仅使用预定义词汇拼出提示。这些旧接口不接收问题、历史、日记、双方私聊、照片、经期、位置、账号及礼物开销。手帐辅助限于本机识别话题。
- 传统手动授权模式把登录会话与目标地址通过 HMAC-SHA256 派生为独立测试凭据。仅将该专用凭据放在请求头中发给测试 Worker。显示的授权行只含管理员核准格式、UTC 日期和凭据摘要，格式为 `adult-pro-unbilled:US:YYYY-MM-DD:32位小写十六进制摘要` 或 `adult-pro-unbilled:JP:YYYY-MM-DD:32位小写十六进制摘要`。客户端不能自行签发服务端许可。此机制不查询原账号服务，不验证长期账号状态，也不绑定物理设备硬件。不要分享授权行或凭据。Worker 不把登录信息、授权、国家或客户端请求头复制到模型请求。
- 默认采用 [Gemini 3.1 Flash-Lite](https://ai.google.dev/gemini-api/docs/models/gemini-3.1-flash-lite) 标准免费层，单候选，上限 768 个输出 token、14 秒超时。拒绝被拦截、截断、含链接、工具调用或异常格式的回复。只接受最多 600 个 UTF-16 单元的文本，不重试、不切换付费模型。API 本身无法凭密钥在本 Worker 内验证计费状态，须持续核对[项目结算层级](https://ai.google.dev/gemini-api/docs/billing)。调用次数限制不能替代禁用结算。
### 免费项目额度

- 已授权的普通问答、旧版话题和手动授权共用 Google 项目的[实际模型配额](https://ai.google.dev/gemini-api/docs/rate-limits)。测试 Worker 不再给正常聊天另设每分钟或每天的次数限制。无需更新手机或重新激活。旧安装包内的次数说明已过时。
- 在 [AI Studio 的配额页](https://aistudio.google.com/rate-limit) 选择专用免费项目和当前模型，查看每分钟请求数、每分钟输入 token 数和每日请求数。每日配额按美国太平洋时间午夜重置。同一项目下的设备和其他调用共享配额。
- Gemini 返回 429 时，Worker 向手机返回 429 和通用提示，不转发 Google 的错误正文，不自动重试、换密钥或切换到付费模型。等额度恢复后，再点重试。Worker 只在免费配置下工作，不能从密钥推断 Google 的计费状态。请保持项目未关联结算。
- Cloudflare 仅对鉴权失败和首次设备授权挑战按 IP 摘要做防滥用处理，每 60 秒 12 次。正常授权的聊天不会占用这个计数。手机首次激活时如果收到 429，请稍后重试。401 检查登录，403 检查授权、地区和测试开关。未授权请求不会调用模型。保留原安装绑定和隐私校验，Worker 不记录问题、回答或密钥。

## 维护

如果控制台找不到 Secret 选项，管理员可以在本机的交互式终端使用官方 Wrangler。进入仓库的 `server/ai` 目录，先确认登录的是目标测试账号。只执行需要更新的那一条命令。看到 `Enter a secret value` 提示再粘贴对应内容，按一次回车，切勿把值附在命令后面。

```sh
wrangler secret put GEMINI_API_KEY --name partner-ai-free-qa --config wrangler.free.toml
wrangler secret put PILOT_REVIEW --name partner-ai-free-qa --config wrangler.free.toml
```

更新 `PILOT_REVIEW` 会替换整份名单。要保留两台设备时，先在两台手机上核对并重取各自的授权行。配置变更后等约一分钟再试，避免在不同节点仍使用旧授权时反复请求。结束临时登录后执行 `wrangler logout`。若 Google 提示密钥无效，核对项目及密钥状态，从 AI Studio 使用复制按钮获取完整密钥，勿使用遮罩、名称、项目编号或带引号的配置行。

[独立配置](wrangler.free.toml) 默认关闭。测试部署可在隔离副本中按上方说明开启所需开关，仍须 Google 密钥、相应模式的授权和匹配的网络来源才会调用。仓库中的常规配置和付费原文开关与此入口分离。使用官方 Wrangler，保留 `fetch_redirect_error` 兼容标志，确认新环境的限流命名空间未占用。不要误套用到已有服务。

```sh
node --test server/ai/worker.test.mjs server/ai/free.test.mjs
wrangler deploy --dry-run --config server/ai/wrangler.free.toml
```

匿名健康接口仅返回服务进程状态，不能证明 Gemini 已开通。无凭证的三个 POST 入口正常返回 401，重复失败可触发 429，原文与通用生成路径返回 404。真实成功需在实机上看到标注 Gemini 的回答。请勿将密钥、设备授权行、私人记录或日志提交到仓库。
