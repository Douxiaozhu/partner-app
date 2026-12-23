import Foundation

@main struct ApplePeer {
    static let prefix = "/v6/contact/"
    struct Envelope: Encodable {
        let method: String
        let path: String
        let body: Data?
    }
    struct Reply: Decodable {
        let status: Int
        let body: Data
        let type: String
        let digest: String?
    }
    struct Setup: Decodable { let space: String; let circle: String }
    struct Identity: Decodable { let space: String; let actor: String; let peer: String }

    // Requests are sent down a private pipe. The test driver discards the first
    // text receipt and each media upload receipt only after Worker acceptance.
    static func rpc(_ method:String,_ path:String,_ body:Data?=nil) throws -> Reply {
        let bytes=try JSONEncoder().encode(Envelope(method:method,path:path,body:body))
        FileHandle.standardOutput.write(bytes + Data([10]))
        guard let line=readLine() else { throw ContactChat.Failure.badResponse }
        let reply=try JSONDecoder().decode(Reply.self,from:Data(line.utf8))
        if reply.status==0 { throw URLError(.networkConnectionLost) }
        return reply
    }

    static func main() async throws {
        let initData=try JSONDecoder().decode(Setup.self,from:Data((readLine() ?? "").utf8))
        let response=try rpc("POST",prefix+"status",JSONEncoder().encode(["space":initData.space]))
        let id=try JSONDecoder().decode(Identity.self,from:response.body)
        precondition(response.status==200 && id.space==initData.space)
        let scope=try ContactChat.Scope(space:id.space,actor:id.actor,peer:id.peer,circle:initData.circle)
        let contact=ContactChat.Client(scope:scope) { path,body in
            let response=try rpc("POST",path,body)
            return (response.status,response.body)
        }
        let audience=try ChatMediaCodec.Audience(circle:initData.circle,pair:id.space,actor:id.actor,peer:id.peer)
        let media=ChatMediaTransport(audience:audience,request:{ route in
            let answer:Reply
            switch route {
            case .capabilities:answer=try rpc("GET",prefix+"media/capabilities")
            case .upload(let object):answer=try rpc("POST",prefix+"media/"+object.pointer.id,object.packet)
            case .download(let item):answer=try rpc("GET",prefix+"media/"+item.id)
            }
            return .init(status:answer.status,contentType:answer.type,digest:answer.digest,body:answer.body)
        })
        let caps=try await media.capabilities()
        if CommandLine.arguments[1]=="send" {
            let pending=try contact.prepare("iPhone → 华为\n到公园见 🌿")
            do { _=try await contact.send(pending);preconditionFailure() }
            catch let e as URLError where e.code == .networkConnectionLost {}
            let saved=try JSONEncoder().encode(pending)
            let restored=try JSONDecoder().decode(ContactChat.Pending.self,from:saved)
            let receipt=try await contact.send(restored)
            precondition(receipt.id==pending.id)
            for voice in [false,true] {
                let clear=try Data(contentsOf:URL(fileURLWithPath:voice ? "ios.m4a" : "ios.jpg"))
                let batch=try audience.prepare([clear],type:voice ? .voice : .photos,durationMs:voice ? 1000 : nil,limits:caps)
                let object=batch.objects[0]
                do { try await media.upload(object);preconditionFailure() }
                catch let e as URLError where e.code == .networkConnectionLost {}
                let verified=try await media.alreadyUploaded(object)
                precondition(verified)
                _=try await contact.send(contact.prepare(batch.manifest.text()))
            }
        } else {
            let page=try await contact.poll(after:0)
            let more=try await contact.poll(after:page.cursor)
            precondition(!page.more && page.messages.count==6 && more.messages.isEmpty)
            let theirs=page.messages.filter { $0.sender==id.peer }
            let mine=page.messages.filter { $0.sender==id.actor }.map(\.seq)
            precondition(theirs.count==3 && mine.count==3 && theirs[0].text=="华为 → iPhone\n照片和语音已收到 ✅")
            let cache=ChatMediaCodec.Cache()
            for i in 1...2 {
                let voice=i==2
                guard let msg=ChatMediaCodec.Manifest.parse(theirs[i].text) else { throw ChatMediaCodec.Failure.format }
                precondition(msg.items.count==1 && msg.type==(voice ? .voice : .photos) && msg.durationMs==(voice ? 1000 : nil))
                let clear=try await media.read(msg.items[0],sender:id.peer,cache:cache)
                let expected=try Data(contentsOf:URL(fileURLWithPath:voice ? "android.m4a" : "android.jpg"))
                precondition(clear==expected)
            }
            let read=try await contact.readReceipts(seen:theirs.map(\.seq),watch:mine)
            precondition(read==Set(mine))
        }
    }
}
