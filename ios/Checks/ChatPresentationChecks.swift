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
        let beacon = "[partner:location:v1] 31.123456,120.654321\n月光码头"
        let pin = ContactChat.LocationText.parse(beacon)
        precondition(pin?.label == "月光码头" && pin?.latitude == 31.123456)
        precondition(ContactChat.LocationText.compose(latitude: 31.123456, longitude: 120.654321, name: "月光码头") == beacon)
        precondition(ContactChat.LocationText.parse("[partner:location:v1] -90,180") != nil)
        for bad in ["[partner:location:v1] 91,0", "[partner:location:v1] 0,181", "[partner:location:v1] 2E0,0",
                    "[partner:location:v1] 0.1234567,0", "[partner:location:v1] 0,0\n", "[partner:location:v1] 0,0\nA\nB",
                    "[partner:location:v1] 0,0\n\u{202e}A"] {
            precondition(ContactChat.LocationText.parse(bad) == nil)
        }
        let long = ContactChat.LocationText.compose(latitude: 0, longitude: 0, name: String(repeating: "中", count: 90))!
        precondition(ContactChat.LocationText.parse(long)?.label.utf8.count == 120)
        precondition(ContactChat.QuoteText.excerpt(beacon) == "月光码头")
        _ = try client.prepare(beacon)
        let spaces=String(repeating:"你",count:1_320)
        let quoted=ContactChat.QuoteText.compose(spaces,quoting:String(repeating:"好",count:30))
        precondition(ContactChat.messageBytes(spaces)<4_000 && ContactChat.messageBytes(quoted)>4_000)
        let readable=ContactChat.LocationText.parse(ContactChat.LocationText.compose(latitude:31.5,longitude:120.75,name:"湖边")!)!.clipboardText(fallback:"位置")
        precondition(readable=="湖边\n31.500000, 120.750000" && !readable.contains("[partner:"))
        precondition(ContactChat.Failure.rejected(409,"chat_full").terminalSend)
        precondition(!ContactChat.Failure.rejected(429,"slow_down").terminalSend)
        print("PASS: quoted UTF-8 byte budget, readable location copy, and terminal send categories")
        print("PASS: quote fallback, nested and long reply parsing, civil time separators, legacy text wire")
    }
}
