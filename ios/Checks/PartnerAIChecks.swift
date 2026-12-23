import Foundation

enum PartnerAIChecks {
    private struct Vector: Decodable {
        let request: [String: String]
    }

    static func run() throws {
        precondition(PartnerAI.origin.isEmpty)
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
            precondition(parsed == input.mock(round: round))
            for status in [401, 429, 503] {
                precondition((try? PartnerAI.parse(bytes, status: status, for: input)) == nil)
            }
            for invalid in [["place.0", "fake venue"], ["walk.1", "walk.1"], ["walk.9"], []] {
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
        for locale in SupportedLocale.allCases {
            AppCopy.current = locale
            for kind in PartnerAI.Kind.allCases {
                var input = PartnerAI.Options(kind)
                for topic in kind.topics {
                    input.topic = topic
                    precondition(Set((0...2).map { input.render($0) }).count == 3)
                    for key in topic.keys where locale != .simplified {
                        precondition(AppCopy.text(key, in: locale) != key)
                    }
                }
            }
        }
        let times = [date, date.addingTimeInterval(60), date.addingTimeInterval(86400 * 32)]
        let summary = LocalDateRecap(times, calendar: calendar)
        precondition(summary.count == 3 && summary.days == 2 && summary.months.count == 2)
        precondition(summary.summary { "\($0)/\($1)" } == "2/1")
        precondition(summary == LocalDateRecap(times.reversed(), calendar: calendar))
        precondition(LocalDateRecap([]).months.isEmpty)
        print("PASS: AI contract, privacy, response validation, five languages, new plan draft and local recap")
    }
}
