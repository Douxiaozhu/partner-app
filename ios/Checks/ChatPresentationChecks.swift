import Foundation
@main struct ChatPresentationChecks {
    static func main() throws {
        let base = "第一条消息\n换一行"
        let reply = ContactChat.QuoteText.compose("我看到了", quoting:base)
        let parsed = ContactChat.QuoteText.split(reply)
        precondition(parsed.quote == "第一条消息 换一行" && parsed.body == "我看到了")
        precondition(ContactChat.QuoteText.split(ContactChat.QuoteText.compose("再回复", quoting: reply)).quote == "我看到了")
        precondition(ContactChat.QuoteText.split("↪ 这不是完整引用").quote == nil)
        precondition(ContactChat.QuoteText.excerpt(String(repeating: "中", count: 90)).count == 80)
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(secondsFromGMT: 0)!
        let beforeMidnight: Int64 = 86_399_000
        precondition(ContactChat.startsTimeGroup(86_405_000, after: beforeMidnight, calendar: calendar))
        precondition(!ContactChat.startsTimeGroup(86_406_000, after: 86_405_000, calendar: calendar))
        precondition(ContactChat.startsTimeGroup(86_705_000, after: 86_405_000, calendar: calendar))
        let scope = try ContactChat.Scope(space: "11111111-1111-4111-8111-111111111111",
            actor: "22222222-2222-4222-8222-222222222222", peer: "33333333-3333-4333-8333-333333333333",
            circle: String(repeating: "a", count: 64))
        let client = ContactChat.Client(scope: scope) { _, _ in fatalError("Unit test must not contact server") }
        _ = try client.prepare(reply)
        print("PASS: quote fallback, nested and long reply parsing, civil time separators, legacy text wire")
    }
}
