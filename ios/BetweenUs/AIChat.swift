import Foundation
import CryptoKit

/// Conversation state lives on the chat screen. Public questions and the disabled personal-text route use distinct types.
enum AIChat {
    // Opt in separately in reviewed builds. No destination can be set from the UI.
    static let guidedEnabled = false
    static let originalEnabled = false
    // Search only the already decrypted turns of the current account. Treat punctuation as text.
    enum History {
        static func snippet(in text: String, matching query: String) -> String? {
            let term=query.trimmingCharacters(in:.whitespacesAndNewlines)
            guard !term.isEmpty,let match=text.range(of:term,options:[.caseInsensitive,.widthInsensitive],
                                                      locale:Locale(identifier:"en_US_POSIX")) else { return nil }
            let start=text.index(match.lowerBound,offsetBy:-14,limitedBy:text.startIndex) ?? text.startIndex
            let end=text.index(match.upperBound,offsetBy:44,limitedBy:text.endIndex) ?? text.endIndex
            return (start==text.startIndex ? "" : "…") +
                text[start..<end].replacingOccurrences(of:"\n",with:" ") + (end==text.endIndex ? "" : "…")
        }
        static func shouldSwitch(showingHistory: Bool, x: Double, y: Double, width: Double) -> Bool {
            let distance=showingHistory ? -x : x
            return distance >= min(92,max(52,width*0.17)) && distance > 1.6*abs(y)
        }
    }

    enum Channel: String, CaseIterable {
        case local, guided, original
        var available: Bool {
            switch self {
            case .local: true
            case .guided: guidedEnabled && !PartnerAI.origin.isEmpty
            case .original: originalEnabled && !PartnerAI.origin.isEmpty
            }
        }
        var title: String {
            switch self {
            case .local: L("本机回复")
            case .guided: L("话题模式")
            case .original: L("原文模式")
            }
        }
    }

    enum Tone: String, CaseIterable {
        case warm, playful, practical
        var title: String {
            switch self {
            case .warm: L("温柔真诚")
            case .playful: L("轻松俏皮")
            case .practical: L("具体实用")
            }
        }
    }

    enum PilotCountry: String, CaseIterable {
        case usa = "US", japan = "JP"
        var title: String { self == .usa ? L("美国（US）") : L("日本（JP）") }
    }

    /// New internal packages use one revocable build marker. Older packages may
    /// still use their own device ticket or manually reviewed session.
    struct Pilot {
        let origin, reviewID: String
        private let device, ticket, build: String?
        var direct: Bool { build != nil }
        var automatic: Bool { direct || device != nil }

        // A versioned format keeps legacy one-time invitations out of direct chat.
        static let bundled: Pilot? = {
            guard let url = Bundle.main.url(forResource:"PartnerQAInvite",withExtension:"txt"),
                  let value = try? String(contentsOf:url,encoding:.utf8) else { return nil }
            return Pilot(internalBuild:value)
        }()
        init?(internalBuild value:String) {
            guard value.range(of:#"\Achat-v1:[0-9a-f]{64}\z"#,options:.regularExpression) != nil else { return nil }
            build = String(value.dropFirst(8))
            origin = "https://partner-ai-deepseek-qa." + Self.qaSubdomain + ".workers.dev"
            device = nil
            ticket = nil
            reviewID = ""
        }
        func cycleRequest(_ summary: Insight) throws -> URLRequest {
            guard let build, let url = URL(string:origin + "/v1/ai/cycle") else { throw Failure(status:403) }
            var request = URLRequest(url:url,cachePolicy:.reloadIgnoringLocalCacheData,timeoutInterval:28)
            request.httpMethod = "POST"
            request.httpShouldHandleCookies = false
            request.setValue("application/json",forHTTPHeaderField:"Content-Type")
            request.setValue("PartnerBuild " + build,forHTTPHeaderField:"Authorization")
            request.httpBody = try JSONEncoder().encode(summary)
            return request
        }
        func healthRequest() throws -> URLRequest {
            guard direct,let url=URL(string:origin+"/v1/ai/health") else { throw LinkIssue.forbidden }
            var request=URLRequest(url:url,cachePolicy:.reloadIgnoringLocalCacheData,timeoutInterval:8)
            request.httpMethod="GET"
            request.httpShouldHandleCookies=false
            request.setValue("application/json",forHTTPHeaderField:"Accept")
            return request
        }
        func directRequest(_ input:Request, tone:Tone) throws -> URLRequest {
            guard let build, case let .question(item) = input, item.tone == tone.rawValue,
                  let url = URL(string:origin + "/v1/ai/ask") else { throw Failure(status:403) }
            var request = URLRequest(url:url,cachePolicy:.reloadIgnoringLocalCacheData,timeoutInterval:28)
            request.httpMethod = "POST"
            request.httpShouldHandleCookies = false
            request.setValue("application/json",forHTTPHeaderField:"Content-Type")
            request.setValue("PartnerBuild " + build,forHTTPHeaderField:"Authorization")
            let encoder = JSONEncoder()
            encoder.outputFormatting = [.withoutEscapingSlashes]
            request.httpBody = try encoder.encode(item)
            return request
        }

        static func installed(token:String?, device:String, invitation:String) -> Pilot? {
            guard device.range(of:#"\A[0-9a-f]{64}\z"#,options:.regularExpression) != nil,
                  invitation.range(of:#"\A[0-9a-f]{64}\z"#,options:.regularExpression) != nil,
                  device != token, invitation != token, invitation != device else { return nil }
            return Pilot(slug:qaSubdomain,token:token,device:device,ticket:invitation)
        }
        static let qaSubdomain = "douxiaozhudehao"
        func approvalLine(for country:PilotCountry, on now:Date = Date()) -> String {
            let utc = ISO8601DateFormatter().string(from:now).prefix(10)
            return "adult-pro-unbilled:" + country.rawValue + ":" + String(utc) + ":" + reviewID
        }
        init?(slug:String, token:String?) {
            self.init(slug:slug,token:token,device:nil,ticket:nil)
        }
        private init?(slug:String, token:String?, device:String?, ticket:String?) {
            guard device == nil || slug == Self.qaSubdomain else { return nil }
            build = nil
            self.device = device
            self.ticket = ticket
            guard slug.range(of:#"\A[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\z"#,options:.regularExpression) != nil,
                  let token, token.range(of:#"\A[0-9a-f]{64}\z"#,options:.regularExpression) != nil else { return nil }
            origin = "https://partner-ai-free-qa." + slug + ".workers.dev"
            reviewID = Self.fingerprint(Self.header(origin,token))
        }
        private static func fingerprint(_ authorization:String) -> String {
            SHA256.hash(data:Data(("partner-ai-v1:" + authorization).utf8))
                .prefix(16).map { String(format:"%02x",$0) }.joined()
        }
        private static func header(_ origin:String,_ token:String) -> String {
            let key = SymmetricKey(data:Data(token.utf8))
            let tag = HMAC<SHA256>.authenticationCode(for:Data(("partner-free-qa-v1:" + origin).utf8),using:key)
            return "PartnerQA " + tag.map { String(format:"%02x",$0) }.joined()
        }
        func prepare(_ input:Request, token:String, tone:Tone, claim:Bool = false) throws -> URLRequest {
            guard !direct else { throw Failure(status:403) }
            let path: String, body: Data
            switch input {
            case let .guided(choice,language):
                path = automatic ? "/v1/ai/install/chat" : "/v1/ai/chat"
                var fields = choice.fields(language)
                fields["tone"] = tone.rawValue
                body = try JSONEncoder().encode(fields)
            case let .question(item):
                guard automatic, item.image == nil, item.tone == tone.rawValue else { throw Failure(status:403) }
                path = "/v1/ai/install/ask"
                body = try JSONEncoder().encode(item)
            case .original: throw Failure(status:403)
            }
            guard let url = URL(string:origin + path) else { throw Failure(status:403) }
            let authorization = Self.header(origin,token)
            guard Self.fingerprint(authorization) == reviewID else { throw Failure(status:401) }
            var request = URLRequest(url:url,cachePolicy:.reloadIgnoringLocalCacheData,timeoutInterval:18)
            request.httpMethod = "POST"
            request.httpShouldHandleCookies = false
            request.setValue("application/json",forHTTPHeaderField:"Content-Type")
            if let device, let ticket {
                request.setValue("PartnerDevice ios." + device + (claim ? "." + ticket : ""),forHTTPHeaderField:"Authorization")
            } else {
                guard !claim else { throw Failure(status:403) }
                request.setValue(authorization,forHTTPHeaderField:"Authorization")
            }
            request.httpBody = body
            return request
        }
    }

    struct Topic {
        let id, question, matches: String
        let replies: [String]
        let extra: String
    }
    static let topics = [
        Topic(id: "apology", question: "吵架后怎么道歉？",
              matches: "道歉 对不起 對不起 吵架 和好 冷战 冷戰 矛盾 sorry apology apologize argument fight make_up 仲直り 喧嘩 謝り 사과 화해 다퉜 싸웠",
              replies: ["刚才我说话太急了，对不起。你愿意的话，我想重新听你说一遍。", "刚才没听完就打断了你，对不起。我会先听你说完，再说我的想法。", "我想为刚才的事认真道歉。我们可以约个都方便的时间，把接下来能改变的一件事说清楚吗？"],
              extra: "把第一句换成真实发生的事，给对方时间回应，不催着对方原谅。"),
        Topic(id: "cheer", question: "怎样安慰对方？",
              matches: "安慰 难过 難過 心情 不开心 不開心 低落 鼓励 鼓勵 累了 哄哄 怎么哄 sad comfort cheer tired upset support 落ち込 慰め 励ま 힘들 위로 속상",
              replies: ["我在这里，想说什么都可以慢慢说。你希望我先听一听，还是一起想办法？", "今天有什么小事我可以替你做吗？比如收拾一下桌子，让你先歇一会儿。", "现在不想说话也没关系。要不要一起安静地坐一会儿？"],
              extra: "问完就停一下，让对方自己选择需要什么。"),
        Topic(id: "note", question: "写一句纪念日祝福",
              matches: "纪念 紀念 文案 情话 情話 情书 情書 祝福 表白 告白 生日 anniversary love_note greeting romantic_message 記念日 メッセージ 기념일 편지 축하",
              replies: ["和你一起，普通的一天也值得纪念。谢谢你把那么多平凡的时刻变成了我喜欢的日子。", "纪念日快乐，我最喜欢的搭档！下一年的最后一口甜点也留给你。", "明年的今天，我还想牵着你的手散步。希望路长一点，我们可以多聊一会儿。"],
              extra: "想让它更像你写的，可以在开头加上你们惯用的昵称，结尾写一个共同的小约定。"),
        Topic(id: "far", question: "异地怎么一起过周末？",
              matches: "异地 異地 远距离 遠距 想念 想他 想她 想你 long_distance long-distance apart miss_you 遠距離 離れて 장거리 멀리 보고싶",
              replies: ["约好同一分钟各拍一张照片。交换时只说一句你希望对方也看到的细节。", "在两座城市同时散步。结束后说说一路上听到的三种声音。", "一起定下次见面的第一件小事。比如见面后，先买一份想吃很久的点心分着吃。"],
              extra: "先确认彼此方便的时间。如果时差太大，就各自留一条语音。"),
        Topic(id: "budget", question: "不花钱怎么约会？",
              matches: "省钱 省錢 省点 省點 不花钱 不花錢 免费 免費 便宜 低预算 低預算 free cheap budget affordable 節約 お金をかけ 無料 저렴 공짜 무료 아끼",
              replies: ["玩一次免费的拍照接龙。你拍一个圆形，让对方从画面里找线索接着拍。", "重走一段熟悉的路。到转角时，各说一件上次经过这里还没发生的好事。", "用一张纸轮流写故事。每人写一句，最后一起读出来。"],
              extra: "只用手头已有的东西，结束时互相颁一个有趣的小奖。"),
        Topic(id: "home", question: "下雨天在家做什么？",
              matches: "下雨 雨天 在家 居家 室内 室內 不想出门 不想出門 宅家 rainy rain indoors at_home stay_in おうち 家で 雨の日 집에서 실내 비가",
              replies: ["把客厅变成野餐地。铺条毯子，一人准备一种小食，再找一张风景照当窗景。", "闭上眼睛画对方的脸。睁眼后交换画作，再给彼此的作品起名字。", "今晚开一家两人电影院。一个人选短片，另一个人画两张手写电影票。"],
              extra: "约好这段时间把手机调成静音，最后一起拍张纪念照。"),
        Topic(id: "meal", question: "今晚吃什么？",
              matches: "吃饭 吃飯 吃啥 吃什么 吃什麼 晚餐 早餐 午餐 美食 做饭 做飯 甜品 food eat cook dinner meal breakfast dessert ご飯 料理 食べ 저녁 식사 요리 먹을",
              replies: ["把早餐搬到晚餐时间吧。一个人烤面包，另一个人准备水果和喜欢的饮品。", "一起做两碗拌饭。每人选两种配菜，把调味汁放在旁边自己搭配。", "饭后做两杯水果酸奶。用不同的摆盘，猜猜哪杯是专门为你做的。"],
              extra: "先看看家里有什么，再各选一种喜欢的食材，避开彼此不能吃的东西。"),
        Topic(id: "talk", question: "找个聊天话题",
              matches: "话题 話題 聊天 聊点 聊點 开场 開場 尴尬 尷尬 沟通 溝通 topic conversation chat talk icebreaker 話題 会話 대화 이야기 주제",
              replies: ["今天有没有一件小事让你偷偷笑了？我想听听那些没来得及发消息告诉我的瞬间。", "小时候最喜欢玩什么？有机会的话，我想跟你一起再玩一次。", "如果明天突然放一天假，你最想怎么过？我们各说一个答案，看看能不能拼成一天。"],
              extra: "你可以先讲自己的答案，再问对方最喜欢其中哪一部分。"),
        Topic(id: "date", question: "周末怎么约会？",
              matches: "约会 约个会 約會 周末 週末 浪漫 出去 见面 見面 约哪里 去哪 玩什么 玩什麼 date weekend romantic デート 週末 데이트 주말",
              replies: ["挑一种颜色，一起散步找它。各拍三张，看看谁发现的细节最意外。", "去书店互相挑一本书。先别看书名，读一句话让对方猜。", "画一张想象中的旅行地图。轮流加一站，再给这趟旅行起个名字。"],
              extra: "先留出半小时，结束后各自选出今天最想记住的一刻。"),
    ]
    static let followups = ["换一个","展开说说","简短一点"]
    static let starters = ["date","talk","note","home","budget","meal","far","apology","cheer"]
    enum Mode: String { case normal, detail, brief }
    struct Selection: Equatable {
        let index, variant: Int
        let mode: Mode
        var topic: Topic { topics[index] }
        func fields(_ language: SupportedLocale) -> [String:String] {
            ["topic": topic.id, "variant": String(variant), "mode": mode.rawValue, "language": language.rawValue]
        }
        var reply: String {
            let normal = L(topic.replies[variant])
            if mode == .detail { return normal + "\n\n" + L(topic.extra) }
            if mode == .brief, let end = normal.firstIndex(where: { "。.!?！？".contains($0) }) {
                return String(normal[...end])
            }
            return normal
        }
    }

    static func starter(_ id: String) -> String {
        topics.first(where: { $0.id == id }).map { L($0.question) } ?? ""
    }
    static func select(_ text: String, after prior: Selection?) -> Selection? {
        let lower = text.lowercased()
        let words = " " + lower.split(whereSeparator: { !$0.isLetter && !$0.isNumber && $0 != "-" }).joined(separator:" ") + " "
        func contains(_ terms: String) -> Bool {
            terms.split(separator:" ").contains { token in
                if token.first?.isASCII == true {
                    return words.contains(" " + token.replacingOccurrences(of:"_",with:" ") + " ")
                }
                return lower.contains(token)
            }
        }
        let next = text == L(followups[0]) || contains("换一个 换个 再来 还有吗 換一個 換個 再來 還有嗎 another more_ideas next different 別の案 ほかの 다른 또")
        let detail = text == L(followups[1]) || contains("展开 詳細 展開 详细 具体 具體 多说 多說 detail details elaborate more_detail 詳しく 자세히 구체")
        let brief = text == L(followups[2]) || contains("简短 简洁 短点 短一 簡短 簡潔 短點 short shorter brief 短く 短め 짧게 간단")
        let direct = topics.firstIndex { L($0.question) == text } ?? topics.firstIndex { contains($0.matches) }
        guard let index = direct ?? ((next || detail || brief) ? prior?.index : nil) else { return nil }
        let same = prior?.index == index
        let old = same ? prior?.variant ?? 0 : 0
        let rotate = same && (next || (!detail && !brief && direct != nil))
        return Selection(index: index, variant: rotate ? (old + 1) % 3 : old,
                         mode: detail ? .detail : brief ? .brief : next && same ? prior?.mode ?? .normal : .normal)
    }
    static func fallback(_ input: String) -> String {
        let simple = input.lowercased().filter { $0.isLetter }
        if ["你好","您好","嗨","哈喽","哈囉","hi","hello","hey","こんにちは","안녕","안녕하세요"].contains(simple) {
            return L("你好！想一起想个约会点子，还是写几句想说的话？")
        }
        if ["谢谢","謝謝","谢谢你","謝謝你","thanks","thankyou","ありがとう","고마워","감사합니다"].contains(simple) {
            return L("不客气。还想换个说法，随时告诉我。")
        }
        return L("请选择一个话题。我可以帮你想约会、写祝福或找个聊天的开场。")
    }
    struct Pair: Encodable, Equatable {
        let question, answer: String
    }
    struct TextRequest: Encodable, Equatable {
        let language: String
        let message: String
        let history: [Pair]
        init(language: SupportedLocale, message: String, history: [Pair]) {
            self.language = language.rawValue
            self.message = message
            self.history = Array(history.suffix(3))
        }
        var preview: String {
            (history.map { L("问") + " · " + $0.question + "\n" + L("答") + " · " + $0.answer } + [message])
                .joined(separator:"\n\n")
        }
        var valid: Bool {
            safe(message, max:1200) && history.allSatisfy { safe($0.question,max:1200) && safe($0.answer,max:600) }
        }
    }
    private static func safe(_ text: String, max: Int) -> Bool {
        text.utf16.count <= max && !text.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty &&
        text.range(of:#"(?i)[\x00-\x08\x0b-\x1f\x7f-\x9f\u202a-\u202e\u2066-\u2069]|\bBearer\s+\S+|\b[a-f0-9]{64}\b|AIza[0-9a-z_-]{20,}|-----BEGIN [A-Z ]*PRIVATE KEY-----|(?:api[_ -]?key|password|密码|密碼|パスワード|비밀번호|token)\s*[:=：]\s*\S+"#,options:.regularExpression) == nil
    }
    // An explicit draft for public QA. App records and replies never enter this type.
    struct Question: Encodable, Equatable {
        let language, tone, question: String
        let context: [String]
        let image: String?
        static let starters = ["为什么天空是蓝色的？","写一首关于星空的短诗","如何开始学摄影？"]
        private static let markers = [
            #"[\x00-\x1f\x7f-\x9f\u200b-\u200f\u2028-\u202e\u2060-\u206f\ufeff@]"#,
            #"(?:https?|ftp|mailto|tel|data|javascript):|www\.|(?:[0-9][ ()+.\-]*){7}|(?:[0-9]{1,3}\.){3}[0-9]{1,3}|[0-9]+\.[0-9]{4,} *[, ] *-?[0-9]+\."#,
            #"[a-z0-9_-]{32}|(?:api[ _-]?key|password|access[ _-]?token|secret[ _-]?key|private[ _-]?key|bearer +|passcode|otp\b|token *[:=]|sk-[a-z0-9-]{8}|confidential|synthetic[ _-]?(?:private|diary))"#,
            #"\b(?:my (?:name|address|location|phone|email|number|partner|boyfriend|girlfriend|husband|wife|patient|diagnosis|period|symptoms?|account|birthday|bank|card)|i (?:live|reside|work) (?:at|in)|i am called|private (?:chat|message)|chat (?:history|log)|diary|journal entry|ssn|social security|credit card|diagnos(?:e|is)|prescription|dosage|medical advice)\b"#,
            #"私聊|聊天记录|聊天記錄|聊天紀錄|聊天原文|手帐|手帳|手账|日记|日記|隐私|隱私|保密|密码|密碼|口令|验证码|驗證碼|金鑰|密钥|密鑰|身份证|身分證|身份證|银行卡|銀行卡|账号|賬號|帳號|手机号|手機號|电话|電話|微信|邮箱|郵箱|電郵|住址|家庭地址|定位坐标|我(?:叫|姓|家住|住在|的名字|的地址|的爱人|的愛人|的男友|的女友|男朋友|女朋友)|经期|經期|月经|月經|病历|病歷|诊断|診斷|用药|用藥|吃什么药|吃什麼藥"#,
            #"チャット履歴|個人情報|私の(?:名前|住所|症状)|パスワード|暗証番号|メールアドレス|診断|処方|生理周期|일기|대화 (?:내용|기록)|개인정보|비밀번호|전화번호|계좌번호|이메일|내 주소|제 이름|내 이름|진단|생리 주기|처방"#,
        ].map { try? NSRegularExpression(pattern:$0,options:.caseInsensitive) }
        static func allowed(_ value:String, direct:Bool = false) -> Bool {
            if direct {
                guard AIChat.safe(value,max:1200), value == value.trimmingCharacters(in:.whitespacesAndNewlines) else { return false }
                let normalized = value.precomposedStringWithCompatibilityMapping
                return [" ",""].allSatisfy { separator in
                    let line = normalized.replacingOccurrences(of:#"[\t\n]+"#,with:separator,options:.regularExpression)
                    let range = NSRange(line.startIndex...,in:line)
                    return AIChat.safe(line,max:1200) && markers.allSatisfy { marker in
                        guard let marker else { return false }
                        return marker.firstMatch(in:line,range:range) == nil
                    }
                }
            }
            guard value.utf16.count <= 600, value == value.trimmingCharacters(in:.whitespacesAndNewlines),
                  AIChat.safe(value,max:600) else { return false }
            let line = value.precomposedStringWithCompatibilityMapping
            let range = NSRange(line.startIndex...,in:line)
            return AIChat.safe(line,max:600) && markers.allSatisfy { marker in
                guard let marker else { return false }
                return marker.firstMatch(in:line,range:range) == nil
            }
        }
        init?(_ value:String, context:[String], language:SupportedLocale, tone:Tone, direct:Bool = false, image:Data? = nil) {
            if let image, !direct || !(4...393216).contains(image.count) || !image.starts(with:[0xff,0xd8]) || !image.suffix(2).elementsEqual([0xff,0xd9]) { return nil }
            self.image = image?.base64EncodedString()
            guard Self.allowed(value,direct:direct), context.count <= 2,
                  context.allSatisfy({ Self.allowed($0,direct:direct) }) else { return nil }
            self.language = language.rawValue
            self.tone = tone.rawValue
            self.question = value
            self.context = context
        }
    }

    enum Request: Equatable {
        case question(Question)
        case guided(Selection, SupportedLocale)
        case original(TextRequest)
        var channel: Channel {
            switch self { case .guided, .question: .guided; case .original: .original }
        }
        var language: String {
            switch self { case let .question(item): item.language; case let .guided(_, lang): lang.rawValue; case let .original(body): body.language }
        }
        func payload() throws -> Data {
            switch self {
            case .question: throw Failure(status:403) // Only an installed pilot may prepare this.
            case let .guided(choice, language): return try JSONEncoder().encode(choice.fields(language))
            case let .original(data):
                guard data.valid else { throw Failure(status: 400) }
                return try JSONEncoder().encode(data)
            }
        }
    }
    /// Only locally defined categories are displayed. Never surface HTTP bodies or OS error descriptions.
    enum LinkIssue: Error, Equatable {
        case offline, dns, unreachable, interrupted, tls, timedOut, unexpected, forbidden
        case invalidInput, unavailable, limited, serverTimeout, noAnswer
        init(_ error: Error) {
            if let issue=error as? LinkIssue { self=issue;return }
            if let failure=error as? Failure { self.init(status:failure.status);return }
            if let why=error as? URLError {
                switch why.code {
                case .notConnectedToInternet,.dataNotAllowed,.internationalRoamingOff: self = .offline
                case .cannotFindHost,.dnsLookupFailed: self = .dns
                case .cannotConnectToHost: self = .unreachable
                case .networkConnectionLost: self = .interrupted
                case .timedOut: self = .timedOut
                case .secureConnectionFailed,.serverCertificateHasBadDate,.serverCertificateUntrusted,
                     .serverCertificateHasUnknownRoot,.serverCertificateNotYetValid,.clientCertificateRejected,
                     .clientCertificateRequired,.appTransportSecurityRequiresSecureConnection: self = .tls
                default: self = .unexpected
                }
            } else { self = .unexpected }
        }
        init(status:Int) {
            switch status {
            case 400,413,422: self = .invalidInput
            case 401,403: self = .forbidden
            case 408,504,524: self = .serverTimeout
            case 429: self = .limited
            case 502: self = .noAnswer
            case 500...599: self = .unavailable
            default: self = .unexpected
            }
        }
        var retry:Bool {
            switch self {
            case .tls,.invalidInput,.forbidden,.limited: false
            default: true
            }
        }
        var message:String {
            switch self {
            case .offline: L("当前没有可用网络。")
            case .dns: L("无法解析 AI 服务器域名。")
            case .unreachable: L("无法连接 AI 服务器。")
            case .interrupted: L("网络连接中断，未收到完整回复。")
            case .tls: L("无法验证 AI 服务器的安全连接。")
            case .timedOut: L("手机等待 AI 服务器响应超时。")
            case .unexpected: L("未收到 AI 服务器的有效响应。")
            case .forbidden: L("AI 服务器拒绝了请求，请检查内测版本和服务资格。")
            case .invalidInput: L("请缩短问题或检查图片和隐私信息。")
            case .limited: L("已达到使用上限，请稍后再试。")
            case .unavailable: L("AI 服务器暂时不可用。")
            case .serverTimeout: L("AI 服务器处理请求超时。")
            case .noAnswer: L("AI 服务未返回可用回答。")
            }
        }
    }

    static func validateHealth(_ bytes:Data, _ response:URLResponse, request:URLRequest) throws {
        guard let http=response as? HTTPURLResponse,http.url==request.url else {throw LinkIssue.unexpected}
        guard http.statusCode==200 else {
            switch http.statusCode {
            case 408,504,524: throw LinkIssue.serverTimeout
            case 429: throw LinkIssue.limited
            case 500...599: throw LinkIssue.unavailable
            default: throw LinkIssue.unexpected
            }
        }
        guard http.mimeType?.lowercased()=="application/json",bytes.count<=128,
              bytes == Data(#"{"ok":true}"#.utf8) else {throw LinkIssue.unexpected}
    }
    /// A manual check cannot read drafts, send an authorization header, or invoke a model.
    static func checkConnection(_ pilot:Pilot) async throws -> Int {
        let request=try pilot.healthRequest()
        let start=ProcessInfo.processInfo.systemUptime
        try Task.checkCancellation()
        let (data,response)=try await SyncPilotWire.aiData(for:request,limit:128)
        try Task.checkCancellation()
        try validateHealth(data,response,request:request)
        return max(1,Int((ProcessInfo.processInfo.systemUptime-start)*1000))
    }

    struct Failure: Error {
        let status: Int
        var message: String {
            switch status {
            case 400: L("请检查消息长度并移除密码、密钥或登录凭证。")
            case 401: L("请登录后重试，或使用本机模拟。")
            case 403: L("当前无法使用 DeepSeek，可切换到本机回复。")
            case 429: L("已达到使用上限，请稍后再试。")
            default: L("在线回复暂不可用，请稍后重试。")
            }
        }
    }
    struct Answer {
        let text: String
        let live: Bool
    }
    private struct Version: Decodable { let version: Int }
    static func parse(_ data: Data, status: Int, for request: Request, pilotTone: Tone? = nil, direct: Bool = false) throws -> Answer {
        guard status == 200 else { throw Failure(status:status) }
        let bad = Failure(status:502)
        guard data.count <= (direct ? 24576 : 4096), let json = try? JSONSerialization.jsonObject(with:data) as? [String:Any],
              (try? JSONDecoder().decode(Version.self,from:data).version) == 1,
              json["language"] as? String == request.language else { throw bad }
        switch request {
        case let .question(item):
            guard let pilotTone, pilotTone.rawValue == item.tone, json.count == 6,
                  json["kind"] as? String == "answer", json["tone"] as? String == item.tone else { throw bad }
            if direct {
                guard let source = json["source"] as? String, ["deepseek","mock"].contains(source), let value = json["text"] as? String,
                      safe(value,max:4096), value.range(of:#"(?i)@|(?:https?|tel|mailto|data|javascript):|www\."#,
                                                      options:.regularExpression) == nil else { throw bad }
                return Answer(text:value,live:source == "deepseek")
            }
        case let .guided(choice, lang):
            if let pilotTone {
                guard json["tone"] as? String == pilotTone.rawValue, json["source"] as? String == "gemini" else { throw bad }
            }
            guard json.count == (pilotTone == nil ? 8 : 9), json["kind"] as? String == "chat",
                  choice.fields(lang).allSatisfy({json[$0.key] as? String == $0.value}) else { throw bad }
            if json["source"] as? String == "mock", json["text"] is NSNull {
                return Answer(text:choice.reply,live:false)
            }
        case .original:
            guard pilotTone == nil, json.count == 5, json["kind"] as? String == "conversation" else { throw bad }
        }
        guard json["source"] as? String == "gemini", let value = json["text"] as? String,
              safe(value,max:600), value.range(of:#"(?i)[<>@]|(?:https?|tel|mailto|data|javascript):|www\.|(?:\d[\s.-]*){7}"#, options:.regularExpression) == nil
        else { throw bad }
        return Answer(text:value,live:true)
    }
    struct Insight: Encodable, Equatable {
        enum History: String, Encodable { case short, extended }
        enum Variation: String, Encodable { case narrow, wide }
        enum Trend: String, Encodable { case shorter, similar, longer }
        let history: History
        let variation: Variation
        let trend: Trend
        let language: String
        init(extended:Bool,wide:Bool,difference:Int,locale:SupportedLocale) {
            history = extended ? .extended : .short
            variation = wide ? .wide : .narrow
            trend = difference < -1 ? .shorter : difference > 1 ? .longer : .similar
            language = locale.rawValue
        }
        enum Focus: String { case history, variation, trend }
        func decode(_ bytes:Data) throws -> Focus {
            guard bytes.count <= 512, let obj = try? JSONSerialization.jsonObject(with:bytes) as? [String:Any],
                  obj.count == 5, (try? JSONDecoder().decode(Version.self,from:bytes).version) == 1,
                  obj["source"] as? String == "deepseek", obj["kind"] as? String == "cycle",
                  obj["language"] as? String == language,let name = obj["focus"] as? String,
                  let focus = Focus(rawValue:name) else {throw Failure(status:502)}
            return focus
        }
        func prioritize(using pilot:Pilot) async throws -> Focus {
            let request = try pilot.cycleRequest(self)
            try Task.checkCancellation()
            let (bytes,response) = try await SyncPilotWire.aiData(for:request,limit:512)
            try Task.checkCancellation()
            guard let http = response as? HTTPURLResponse, http.url == request.url,
                  http.mimeType?.lowercased()=="application/json",http.statusCode == 200
            else {throw LinkIssue.unexpected}
            return try decode(bytes)
        }
    }
    static func remote(_ input: Request, token: String?, pilot: Pilot? = nil, tone: Tone = .warm) async throws -> Answer {
        if let pilot {
            if pilot.direct {
                let request = try pilot.directRequest(input,tone:tone)
                try Task.checkCancellation()
                let (bytes,response) = try await SyncPilotWire.aiData(for:request,limit:24576)
                try Task.checkCancellation()
                guard let http = response as? HTTPURLResponse, http.url == request.url,
                      http.mimeType?.lowercased()=="application/json" else { throw LinkIssue.unexpected }
                return try parse(bytes,status:http.statusCode,for:input,pilotTone:tone,direct:true)
            }
            guard let token else { throw Failure(status:401) }
            for claim in [false,true] {
                let request = try pilot.prepare(input,token:token,tone:tone,claim:claim)
                try Task.checkCancellation()
                let (bytes,response) = try await SyncPilotWire.boundedData(for:request,limit:4096)
                guard let http = response as? HTTPURLResponse, http.url == request.url else { throw Failure(status:503) }
                // One first-use challenge, explicitly before quota or model work.
                if pilot.automatic && !claim && http.statusCode == 428 &&
                    bytes == Data(#"{"error":"invite_required"}"#.utf8) { continue }
                return try parse(bytes,status:http.statusCode,for:input,pilotTone:tone)
            }
            throw Failure(status:403)
        }
        guard input.channel.available else { throw Failure(status:403) }
        guard let token, (try? SyncPilotWire.key(token)) == token else { throw Failure(status:401) }
        let path = input.channel == .original ? "/v1/ai/conversation" : "/v1/ai/chat"
        guard PartnerAI.origin.range(of:#"\Ahttps://(?:[a-z0-9-]+\.)+[a-z]{2,63}\z"#, options:.regularExpression) != nil,
              let url = URL(string:PartnerAI.origin + path) else { throw Failure(status:503) }
        var request = URLRequest(url:url,cachePolicy:.reloadIgnoringLocalCacheData,timeoutInterval:22)
        request.httpMethod = "POST"
        request.setValue("application/json",forHTTPHeaderField:"Content-Type")
        request.setValue("Bearer " + token,forHTTPHeaderField:"Authorization")
        request.httpBody = try input.payload()
        try Task.checkCancellation()
        let (bytes, response) = try await SyncPilotWire.boundedData(for:request,limit:4096)
        guard let http = response as? HTTPURLResponse, http.url == url else { throw Failure(status:503) }
        return try parse(bytes,status:http.statusCode,for:input)
    }
}
