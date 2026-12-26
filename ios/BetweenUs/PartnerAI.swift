import Foundation

/// Finite vocabularies only. There is no free-text prompt or journal-shaped request.
enum PartnerAI {
    // Build-time trust boundary. Set only to the reviewed, dedicated Partner Worker.
    static let origin = ""

    enum Kind: String, CaseIterable {
        case date, place, note
        var title: String {
            switch self {
            case .date: L("约会助手")
            case .place: L("吃饭与打卡")
            case .note: L("纪念日文案")
            }
        }
        var topics: [Topic] {
            switch self {
            case .date: [.walk, .art, .food]
            case .place: [.cafe, .meal, .photo]
            case .note: [.warm, .playful, .poetic]
            }
        }
    }

    enum City: String, CaseIterable {
        case other, beijing, shanghai, guangzhou, shenzhen, hangzhou, chengdu, taipei, tokyo, seoul
        var route: String {
            switch self {
            case .other, .beijing: L("选相邻的两个街区，中间留十分钟步行。")
            case .shanghai, .hangzhou, .seoul: L("可以从滨水步道开始，再到附近街区休息。")
            case .guangzhou, .shenzhen: L("优先找有遮荫的街道，把两个停留点安排在同一片区。")
            case .chengdu, .taipei: L("把公园和附近的小街串成一条散步路线。")
            case .tokyo: L("从同一座车站出发和返回，沿途选两个停留点。")
            }
        }
        var label: String {
            switch self {
            case .other: L("其他城市")
            case .beijing: L("北京")
            case .shanghai: L("上海")
            case .guangzhou: L("广州")
            case .shenzhen: L("深圳")
            case .hangzhou: L("杭州")
            case .chengdu: L("成都")
            case .taipei: L("台北")
            case .tokyo: L("东京")
            case .seoul: L("首尔")
            }
        }
    }
    enum Budget: String, CaseIterable {
        case low, mid, high
        var label: String {
            switch self {
            case .low: L("尽量省钱")
            case .mid: L("适中消费")
            case .high: L("多留些预算")
            }
        }
        var tip: String {
            switch self {
            case .low: L("先看免费选项，把花费留给交通和小吃。")
            case .mid: L("一半预算留给餐饮，另一半用于活动和交通。")
            case .high: L("挑一项特别体验，先问清两人的总价。")
            }
        }
    }

    enum Topic: String {
        case walk, art, food, cafe, meal, photo, warm, playful, poetic
        var label: String {
            switch self {
            case .walk: L("散步探索")
            case .art: L("艺术与阅读")
            case .food: L("一起尝鲜")
            case .cafe: L("咖啡与茶")
            case .meal: L("两人正餐")
            case .photo: L("拍照散步")
            case .warm: L("温柔真挚")
            case .playful: L("轻松俏皮")
            case .poetic: L("诗意浪漫")
            }
        }

        // Reviewed local copy indexed by the v1 response. No server text becomes UI.
        var keys: [String] {
            switch self {
            case .walk: [
                "各选一种颜色，沿途找三处同色的小细节，最后互相指给对方看。",
                "散步半小时，坐下来用五分钟画出对方眼里的风景，再交换画作。",
                "散步时拍下一个圆、一条线和一对影子，回程选出最喜欢的一张。"
            ]
            case .art: [
                "选一个展览，各挑一幅作品，试着猜对方为什么喜欢它。",
                "在书架前给对方挑一本书，各读一页，再分享喜欢的句子。",
                "准备一张纸，每人画一分钟就换手，给合画取个名字。"
            ]
            case .food: [
                "各挑一道没吃过的小菜，一起尝尝，再散步聊聊下一次想吃什么。",
                "一起试两种口味的甜点，给最喜欢的那款起个只有你们懂的名字。",
                "每人准备一种小吃和一首歌，选个允许用餐的地方来场小野餐。"
            ]
            case .cafe: [
                "找适合阅读的咖啡馆，先问座位时限，带一本书交换着读。",
                "找有座位的面包店，各选一甜一咸搭配饮品。",
                "找能按壶点单的茶馆，先核实最低消费，再选一款茶慢慢聊。"
            ]
            case .meal: [
                "找菜单标价清楚的面馆，选两种不同汤底，搭配一份小菜。",
                "找有小份菜的家常餐馆，先问分量，再搭配两菜一汤。",
                "找双人套餐，比较单点总价，提前核实忌口和预约要求。"
            ]
            case .photo: [
                "找有拱门或长廊的公共空间，用对称构图拍一组合照。",
                "找有树荫的步道，轮流拍一张远景和一张叶片特写。",
                "找允许拍照的玻璃外墙，用倒影拍一组双人剪影。"
            ]
            case .warm: [
                "谢谢你把平凡的一天，过成了我想珍藏的日子。纪念日快乐。",
                "最喜欢的还是那些小事，和你一起吃饭，慢慢走回家。",
                "又到这一天了。接下来的一年，也想听你讲每天的小事。"
            ]
            case .playful: [
                "最佳搭档，合作愉快！下一季也要一起出演。",
                "今天有两个愿望，和你过纪念日，还有分你一半甜点。",
                "纪念日快乐！今年也请继续负责接住我的冷笑话。"
            ]
            case .poetic: [
                "四季又走了一圈，最想停留的地方，还是你身旁。",
                "那些一起等过的晚霞，悄悄照亮了今天。",
                "把今天折成一张书签，下一页，仍想和你一起写。"
            ]
            }
        }
    }
    struct Options: Equatable {
        var kind: Kind
        var topic: Topic
        var language = AppCopy.current
        var city = City.other
        var budget = Budget.mid
        var when = Calendar.current.date(byAdding: .day, value: 1, to: Date()) ?? Date().addingTimeInterval(86400)

        init(_ kind: Kind) {
            self.kind = kind
            topic = kind.topics[0]
        }

        var title: String { city == .other ? topic.label : city.label + " · " + topic.label }
        var start: Int { Calendar.current.component(.hour, from: when) }
        var slot: Int { start < 12 ? 0 : start < 18 ? 1 : 2 }
        var weekend: Bool { [1, 7].contains(Calendar.current.component(.weekday, from: when)) }

        func fields(round: Int) -> [String: String] {
            var data = ["kind": kind.rawValue, "topic": topic.rawValue, "language": language.rawValue,
                        "round": String(round % 3)]
            if kind != .note {
                data["city"] = city.rawValue
                data["budget"] = budget.rawValue
                data["slot"] = ["morning", "afternoon", "evening"][slot]
                data["day"] = weekend ? "weekend" : "weekday"
            }
            return data
        }

        func mock(round: Int) -> Result {
            let offset = kind == .note ? 0 : (City.allCases.firstIndex(of: city) ?? 0)
                + (Budget.allCases.firstIndex(of: budget) ?? 0) + slot + (weekend ? 1 : 0)
            let first = (round + offset) % 3
            return Result(mock: true, indices: [first, (first + 1) % 3])
        }

        func render(_ index: Int) -> String {
            let idea = AppCopy.text(topic.keys[index], in: language)
            guard kind != .note else { return idea }
            let timing = [L("从一顿简单的早餐开始，留出半小时慢慢走。"), L("中途休息一刻钟，交换今天最喜欢的发现。"), L("选照明好的路线，提前安排返程。")][slot]
            return [idea, city.route, timing, budget.tip].joined(separator: "\n")
        }

        func draft(_ index: Int) -> Plan {
            Plan(title: title, when: when, calendarActivity: render(index), durationMinutes: 120)
        }
    }

    struct Result: Equatable {
        let mock: Bool
        let indices: [Int]
    }
    enum Problem: Error {
        case login, limit, offline, unavailable
        var message: String {
            switch self {
            case .login: L("请登录后重试，或使用本机模拟。")
            case .limit: L("已达到使用上限，请稍后再试。")
            case .offline: L("暂时无法联网。可在本机生成。")
            case .unavailable: L("在线灵感暂不可用。")
            }
        }
    }
    private struct Reply: Decodable {
        let version: Int
        let source, kind, language: String
        let ideas: [String]
    }
    static func parse(_ data: Data, status: Int, for options: Options) throws -> Result {
        if status == 401 { throw Problem.login }
        if status == 429 { throw Problem.limit }
        guard status == 200, data.count <= 1024, let reply = try? JSONDecoder().decode(Reply.self, from: data),
              reply.version == 1, ["mock", "gemini"].contains(reply.source), reply.kind == options.kind.rawValue,
              reply.language == options.language.rawValue, reply.ideas.count == 2,
              Set(reply.ideas).count == 2 else { throw Problem.unavailable }
        let allowed = (0..<3).map { options.topic.rawValue + "." + String($0) }
        let indices = reply.ideas.compactMap { allowed.firstIndex(of: $0) }
        guard indices.count == 2 else { throw Problem.unavailable }
        return Result(mock: reply.source == "mock", indices: indices)
    }

    static func online(_ options: Options, round: Int, token: String?) async throws -> Result {
        guard let token, (try? SyncPilotWire.key(token)) == token else { throw Problem.login }
        guard origin.range(of: #"\Ahttps://(?:[a-z0-9-]+\.)+[a-z]{2,63}\z"#, options: .regularExpression) != nil,
              let url = URL(string: origin + "/v1/ai/generate") else { throw Problem.unavailable }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 18)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("Bearer " + token, forHTTPHeaderField: "Authorization")
        request.httpBody = try JSONEncoder().encode(options.fields(round: round))
        do {
            // Bounded ephemeral transport rejects redirects. No account route failover.
            let (data, response) = try await SyncPilotWire.boundedData(for: request, limit: 1024)
            guard let http = response as? HTTPURLResponse, http.url == url else { throw Problem.unavailable }
            return try parse(data, status: http.statusCode, for: options)
        } catch let error as URLError where [.notConnectedToInternet, .cannotFindHost, .networkConnectionLost,
                                              .timedOut, .cannotConnectToHost].contains(error.code) {
            throw Problem.offline
        }
    }
}

/// Intentionally separate from PartnerAI.Options and not encodable. Only timestamps enter this boundary.
struct LocalDateRecap: Equatable {
    let count: Int
    let days: Int
    let months: [Date: Int]

    // Any future narrator can receive only these counts, never calendar keys or records.
    func summary(using narrator: (Int, Int) -> String) -> String {
        narrator(months.count, months.values.filter { $0 >= 2 }.count)
    }

    init(_ dates: [Date], calendar: Calendar = .current) {
        count = dates.count
        days = Set(dates.map { calendar.startOfDay(for: $0) }).count
        var totals: [Date: Int] = [:]
        for date in dates {
            if let month = calendar.dateInterval(of: .month, for: date)?.start { totals[month, default: 0] += 1 }
        }
        months = totals
    }
}
