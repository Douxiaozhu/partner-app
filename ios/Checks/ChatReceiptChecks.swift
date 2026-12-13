import Foundation
@main struct ChatReceiptChecks {
    static func main() async throws {
        let scope=try ContactChat.Scope(space:"11111111-1111-4111-8111-111111111111",actor:"22222222-2222-4222-8222-222222222222",
            peer:"33333333-3333-4333-8333-333333333333",circle:String(repeating:"a",count:64))
        let client=ContactChat.Client(scope:scope) { path, data in
            precondition(path=="/v6/contact/chat/receipts")
            let object=try JSONSerialization.jsonObject(with:data) as! [String:Any]
            precondition(Set(object.keys)==["space","seen","watch"] && object["space"] as? String==scope.space)
            precondition(object["seen"] as? [Int64]==[5] && object["watch"] as? [Int64]==[6])
            return (200,Data("{\"space\":\"\(scope.space)\",\"read\":[6]}".utf8))
        }
        let reads=try await client.readReceipts(seen:[5],watch:[6])
        precondition(reads==[6])
        do { _=try await client.readReceipts(seen:[5,5],watch:[6]);preconditionFailure("duplicate accepted") }
        catch ContactChat.Failure.badResponse {}
        let wrong=ContactChat.Client(scope:scope) {_,_ in
            (200,Data("{\"space\":\"\(scope.space)\",\"read\":[7]}".utf8))
        }
        do { _=try await wrong.readReceipts(seen:[],watch:[6]);preconditionFailure("unrequested receipt accepted") }
        catch ContactChat.Failure.badResponse {}
        print("PASS: Swift read receipts validate scope, request and exact sequence")
    }
}
