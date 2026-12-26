import Foundation

enum PartnerAIChecks {
    private struct Vector: Decodable {
        let request: [String: String]
    }

    static func run() throws {
        precondition(PartnerAI.origin.isEmpty && PartnerAI.Access.diary.localOnly)
        precondition(PartnerAI.Access.preview.localOnly && !PartnerAI.Access.preview.canUseDiary)
        precondition(PartnerAI.Access.diary.canUseDiary)
        let previous = AppCopy.current
        defer { AppCopy.current = previous }
        let data = try Data(contentsOf: URL(fileURLWithPath: "../server/ai/vectors.json"))
        let requests = try JSONDecoder().decode([Vector].self, from: data)
        let vectors = try JSONSerialization.jsonObject(with: data) as! [[String: Any]]
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .current
        let date = calendar.date(from: DateComponents(year: 2030, month: 1, day: 5, hour: 9, minute: 15))!
        for (n, vector) in requests.enumerated() {
            let fields = vector.request
            var input = PartnerAI.Options(PartnerAI.Kind(rawValue: fields["kind"]!)!)
            input.when = date
            input.language = SupportedLocale(rawValue: fields["language"]!)!
            input.topic = PartnerAI.Topic(rawValue: fields["topic"]!)!
            input.city = PartnerAI.City(rawValue: fields["city"] ?? "other")!
            input.budget = PartnerAI.Budget(rawValue: fields["budget"] ?? "low")!
            let round = Int(fields["round"]!)!
            precondition(input.fields(round: round) == fields)
            var reply = vectors[n]["response"] as! [String: Any]
            let bytes = try JSONSerialization.data(withJSONObject: reply)
            let parsed = try PartnerAI.parse(bytes, status: 200, for: input)
            let expected = (reply["ideas"] as! [String]).map { Int(String($0.suffix(1)))! }
            precondition(parsed.mock && parsed.indices == expected)
            precondition((try? PartnerAI.parse(Data("<html>portal</html>".utf8), status: 200, for: input)) == nil)
            precondition((try? PartnerAI.parse(bytes + Data(repeating: 32, count: 1024), status: 200, for: input)) == nil)
            for status in [302, 401, 403, 429, 500, 503, 504] {
                precondition((try? PartnerAI.parse(bytes, status: status, for: input)) == nil)
            }
            for invalid in [[input.topic.rawValue + ".0", input.topic.rawValue + ".3"], ["place.0", "fake venue"], ["walk.1", "walk.1"], ["walk.9"], []] {
                reply["ideas"] = invalid
                let bad = try JSONSerialization.data(withJSONObject: reply)
                precondition((try? PartnerAI.parse(bad, status: 200, for: input)) == nil)
            }
            if input.kind == .note {
                precondition(input.render(2).contains("기념일"))
            } else {
                let book = Snapshot()
                let plan = input.draft(0)
                precondition(book.plans.isEmpty && plan.when == date && plan.durationMinutes == 120)
                precondition(plan.calendarActivity == input.render(0) && plan.place == nil && plan.details.isEmpty)
            }
        }
        var batches = 0
        let hours = [0, 5, 6, 11, 12, 17, 18, 21, 22, 23]
        for locale in SupportedLocale.allCases {
            AppCopy.current = locale
            for kind in PartnerAI.Kind.allCases {
                var input = PartnerAI.Options(kind)
                for topic in kind.topics {
                    input.topic = topic
                    precondition(topic.keys.count == 6)
                    precondition(Set((0..<6).map { input.render($0) }).count == 6)
                    for (i, city) in PartnerAI.City.allCases.enumerated() {
                        input.city = city
                        for budget in PartnerAI.Budget.allCases {
                            input.budget = budget
                            for (n, hour) in hours.enumerated() {
                                input.when = calendar.date(from: DateComponents(year: 2030, month: 1, day: n.isMultiple(of: 2) ? 5 : 7, hour: hour))!
                                input.duration = [60,120,180][n % 3]
                                precondition(input.late == (hour < 6 || hour >= 22))
                                precondition(input.slot == (hour < 12 ? 0 : hour < 18 ? 1 : 2))
                                let wire = input.fields(round: 0)
                                precondition(wire["duration"] == nil && wire["when"] == nil)
                                if kind == .note {
                                    precondition(wire.count == 4 && wire["city"] == nil)
                                } else {
                                    precondition(wire.count == 8 && wire["city"] == (i < 10 ? city.rawValue : "other"))
                                    let draft = input.draft(input.offline(round: n).indices[0])
                                    precondition(draft.durationMinutes == input.duration && draft.when == input.when)
                                    if input.late { precondition(!draft.calendarActivity!.contains(L("从一顿简单的早餐开始，留出半小时慢慢走。"))) }
                                }
                                let indices = (0..<3).flatMap { input.offline(round: $0).indices }
                                precondition(indices.count == 6 && Set(indices) == Set(0..<6))
                                precondition(input.offline(round: 3) == input.offline(round: 0))
                                precondition(input.offline(round: Int.min).mock && input.offline(round: Int.max).mock)
                                batches += 3
                            }
                        }
                    }
                    for key in topic.keys where locale != .simplified {
                        precondition(AppCopy.text(key, in: locale) != key)
                    }
                }
            }
        }
        precondition(batches == 89100)
        print("PASS: \(batches) offline pairs, 22 city options, time boundaries, no repeats within three rounds")
        let times = [date, date.addingTimeInterval(60), date.addingTimeInterval(86400 * 32)]
        let summary = LocalDateRecap(times, calendar: calendar)
        precondition(summary.count == 3 && summary.days == 2 && summary.months.count == 2)
        precondition(summary.summary { "\($0)/\($1)" } == "2/1")
        precondition(summary == LocalDateRecap(times.reversed(), calendar: calendar))
        precondition(LocalDateRecap([]).months.isEmpty)
        var china = Calendar(identifier: .gregorian)
        china.timeZone = TimeZone(identifier: "Asia/Shanghai")!
        let midnight = china.date(from: DateComponents(year: 2032, month: 3, day: 1))!
        let large = LocalDateRecap(Array(repeating: midnight, count: 10000) + [midnight.addingTimeInterval(-1)], calendar: china)
        precondition(large.count == 10001 && large.days == 2 && large.months.count == 2)
        print("PASS: AI contract, privacy, response validation, five languages, new plan draft and local recap")
    }
}
