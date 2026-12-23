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
        let messages: [ContactChat.Message] = (1...10_000).map { i in
            ContactChat.Message(id:String(i),seq:Int64(i * 2),sender:i.isMultiple(of:2) ? scope.actor : scope.peer,
                                text:"fixture",sent:Int64(i))
        }
        let visible: Set<Int64> = [0,1,2,4,8,16,20_000,20_001]
        precondition(ContactChat.visible(visible,in:messages).map(\.seq)==[20_000,16,8,4,2])
        let watch=ContactChat.receiptWatch(in:messages,actor:scope.actor,read:[8,20_000],visible:visible)
        precondition(watch.count==32 && Set(watch).count==32 && Array(watch.prefix(3))==[16,4,19_996])
        precondition(!watch.contains(2) && !watch.contains(8) && !watch.contains(20_000))
        precondition(ContactChat.visible([1],in:[]).isEmpty)
        print("PASS: ordered visible/read receipt selection over 10,000 messages")
        let wrong=ContactChat.Client(scope:scope) {_,_ in
            (200,Data("{\"space\":\"\(scope.space)\",\"read\":[7]}".utf8))
        }
        do { _=try await wrong.readReceipts(seen:[],watch:[6]);preconditionFailure("unrequested receipt accepted") }
        catch ContactChat.Failure.badResponse {}
        print("PASS: Swift read receipts validate scope, request and exact sequence")
    }
}
