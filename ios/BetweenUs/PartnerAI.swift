import Foundation

/// Finite vocabularies only. There is no free-text prompt or journal-shaped request.
enum PartnerAI {
    // Build-time trust boundary. Set only to the reviewed, dedicated Partner Worker.
    static let origin = ""

    enum Access {
        case preview, diary
        var localOnly: Bool { self == .preview || origin.isEmpty }
        var canUseDiary: Bool { self == .diary }
    }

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
        case nanjing, wuhan, chongqing, xian, changsha, suzhou, xiamen, qingdao, tianjin, zhengzhou, fuzhou, kunming
        // New cities stay on device. The v1 service still accepts its original ten codes only.
        var wireValue: String {
            switch self {
            case .beijing, .shanghai, .guangzhou, .shenzhen, .hangzhou, .chengdu, .taipei, .tokyo, .seoul: rawValue
            default: "other"
            }
        }
        var route: String {
            switch self {
            case .other, .beijing, .zhengzhou: L("选相邻的两个街区，中间留十分钟步行。")
            case .shanghai, .hangzhou, .seoul, .wuhan, .xiamen, .qingdao, .tianjin: L("可以从滨水步道开始，再到附近街区休息。")
            case .guangzhou, .shenzhen: L("优先找有遮荫的街道，把两个停留点安排在同一片区。")
            case .chengdu, .taipei, .kunming: L("把公园和附近的小街串成一条散步路线。")
            case .changsha, .fuzhou: L("下雨时可改走有遮挡的连廊，挑一个方便会合的入口。")
            case .chongqing: L("先确认台阶和坡度，尽量把停留点选在同一高度。")
            case .nanjing, .xian, .suzhou: L("沿着老街找一处安静的院落，在入口确认能否参观。")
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
            case .nanjing: L("南京")
            case .wuhan: L("武汉")
            case .chongqing: L("重庆")
            case .xian: L("西安")
            case .changsha: L("长沙")
            case .suzhou: L("苏州")
            case .xiamen: L("厦门")
            case .qingdao: L("青岛")
            case .tianjin: L("天津")
            case .zhengzhou: L("郑州")
            case .fuzhou: L("福州")
            case .kunming: L("昆明")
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

        // The v1 API may select only the first three. All six are available offline.
        var keys: [String] {
            switch self {
            case .walk: [
                "各选一种颜色，沿途找三处同色的小细节，最后互相指给对方看。",
                "散步半小时，坐下来用五分钟画出对方眼里的风景，再交换画作。",
                "散步时拍下一个圆、一条线和一对影子，回程选出最喜欢的一张。",
                "各自带一首适合散步的歌，走完一首就换对方领路。",
                "在一条熟悉的路上找出三个以前没留意过的招牌，猜猜哪家最早开门。",
                "挑一段平坦的小路，去程聊童年，回程聊以后想一起学的事。"
            ]
            case .art: [
                "选一个展览，各挑一幅作品，试着猜对方为什么喜欢它。",
                "在书架前给对方挑一本书，各读一页，再分享喜欢的句子。",
                "准备一张纸，每人画一分钟就换手，给合画取个名字。",
                "各自给今天挑一张明信片，在背面写下此刻听见的声音。",
                "轮流说一句话，编一个只有六句话的小故事，再一起取标题。",
                "各画一半想象中的家，拼在一起看看哪件家具最意外。"
            ]
            case .food: [
                "各挑一道没吃过的小菜，一起尝尝，再散步聊聊下一次想吃什么。",
                "一起试两种口味的甜点，给最喜欢的那款起个只有你们懂的名字。",
                "每人准备一种小吃和一首歌，选个允许用餐的地方来场小野餐。",
                "选一种当季水果，各想一种吃法，交换尝一口。",
                "把预算分成两份，一人选主食，一人搭配饮料，见面时揭晓菜单。",
                "各挑一样小时候爱吃的点心，说说第一次吃到它的地方。"
            ]
            case .cafe: [
                "找适合阅读的咖啡馆，先问座位时限，带一本书交换着读。",
                "找有座位的面包店，各选一甜一咸搭配饮品。",
                "找能按壶点单的茶馆，先核实最低消费，再选一款茶慢慢聊。",
                "找能选茶底的饮品店，试两种不同茶香，先确认甜度能否调整。",
                "找有窗边座位的小店，带两张纸，边喝边给对方画一张杯垫。",
                "挑一家有无咖啡因选项的店，点两杯不同的热饮，交换今天听过的趣事。"
            ]
            case .meal: [
                "找菜单标价清楚的面馆，选两种不同汤底，搭配一份小菜。",
                "找有小份菜的家常餐馆，先问分量，再搭配两菜一汤。",
                "找双人套餐，比较单点总价，提前核实忌口和预约要求。",
                "找能点小份主食的店，搭配两种时蔬，先核对两人的总价。",
                "各挑一种家乡味道，找能分享小盘菜的餐馆，聊聊家里的做法。",
                "想安静聊天，先问能否安排靠边的双人座，再点一道一起分享的热菜。"
            ]
            case .photo: [
                "找有拱门或长廊的公共空间，用对称构图拍一组合照。",
                "找有树荫的步道，轮流拍一张远景和一张叶片特写。",
                "找允许拍照的玻璃外墙，用倒影拍一组双人剪影。",
                "选一面纯色墙，轮流拍同一个动作，回去把两张照片并排放。",
                "找一处有层次的台阶，分别从上方和下方取景，留出通行空间。",
                "在允许拍照的地方各拍一张手部特写，用两个小动作讲一个故事。"
            ]
            case .warm: [
                "谢谢你把平凡的一天，过成了我想珍藏的日子。纪念日快乐。",
                "最喜欢的还是那些小事，和你一起吃饭，慢慢走回家。",
                "又到这一天了。接下来的一年，也想听你讲每天的小事。",
                "今天也想把过马路时牵住的那只手，一直牵下去。纪念日快乐。",
                "跟你在一起，连回家路上的那几分钟，我都舍不得省。",
                "又多了一段可以一起回想的日子。谢谢你，下一段也一起走吧。"
            ]
            case .playful: [
                "最佳搭档，合作愉快！下一季也要一起出演。",
                "今天有两个愿望，和你过纪念日，还有分你一半甜点。",
                "纪念日快乐！今年也请继续负责接住我的冷笑话。",
                "本年度最满意的决定，还是把最后一口好吃的留给你。",
                "我们的双人会员今天续期，福利是不限次数的拥抱。",
                "纪念日特别节目，主角是你和我，片尾有甜品。"
            ]
            case .poetic: [
                "四季又走了一圈，最想停留的地方，还是你身旁。",
                "那些一起等过的晚霞，悄悄照亮了今天。",
                "把今天折成一张书签，下一页，仍想和你一起写。",
                "日历翻到今天，连纸张的声音都像一句轻轻的喜欢。",
                "想把今夜的月光夹进信里，等下一个纪念日一起拆。",
                "从前我用季节记时间，后来我记得的是和你走过的路。"
            ]
            }
        }
    }
    struct Options: Equatable {
        let kind: Kind
        var topic: Topic
        var language = AppCopy.current
        var city = City.other
        var budget = Budget.mid
        var duration = 120
        var when: Date

        init(_ kind: Kind) {
            self.kind = kind
            topic = kind.topics[0]
            let today = Date()
            let tomorrow = Calendar.current.date(byAdding: .day, value: 1, to: today) ?? today.addingTimeInterval(86400)
            when = Calendar.current.dateInterval(of: .minute, for: tomorrow)?.start ?? tomorrow
        }

        var title: String { city == .other ? topic.label : city.label + " · " + topic.label }
        var start: Int { Calendar.current.component(.hour, from: when) }
        var late: Bool { start < 6 || start >= 22 }
        var slot: Int { start < 12 ? 0 : start < 18 ? 1 : 2 }
        var weekend: Bool { [1, 7].contains(Calendar.current.component(.weekday, from: when)) }

        func fields(round: Int) -> [String: String] {
            var data = ["kind": kind.rawValue, "topic": topic.rawValue, "language": language.rawValue,
                        "round": String(round % 3)]
            if kind != .note {
                data["city"] = city.wireValue
                data["budget"] = budget.rawValue
                data["slot"] = ["morning", "afternoon", "evening"][slot]
                data["day"] = weekend ? "weekend" : "weekday"
            }
            return data
        }

        /// Three distinct pairs per cycle. This path never constructs a request or reads a session.
        func offline(round: Int) -> Result {
            let offset = kind == .note ? 0 : (City.allCases.firstIndex(of: city) ?? 0)
                + (Budget.allCases.firstIndex(of: budget) ?? 0) + slot + (weekend ? 1 : 0)
            let first = (offset + 2 * ((round % 3 + 3) % 3)) % 6
            return Result(mock: true, indices: [first, (first + 1) % 6])
        }

        func render(_ index: Int) -> String {
            let idea = AppCopy.text(topic.keys[index], in: language)
            guard kind != .note else { return idea }
            let timing = [L("从一顿简单的早餐开始，留出半小时慢慢走。"), L("中途休息一刻钟，交换今天最喜欢的发现。"), L("选照明好的路线，提前安排返程。")][slot]
            let route = duration == 60 ? L("只挑一个停留点，把最后十分钟留给返程。") : city.route
            let pace = late ? L("夜深了，选离家近的安静活动，先确认返程方式。") : timing
            var lines = [idea, route, pace]
            if duration == 180 { lines.append(L("中间留半小时坐下来，轮流说说今天的小惊喜。")) }
            lines.append(budget.tip)
            return lines.joined(separator: "\n")
        }

        func draft(_ index: Int) -> Plan {
            Plan(title: title, when: when, calendarActivity: render(index), durationMinutes: duration)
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
