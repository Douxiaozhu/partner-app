import Foundation

/// Same fixed Partner service origins and bearer credentials as chat. Never use a media-supplied URL.
struct ChatMediaTransport: Sendable {
    enum Route: Sendable {
        case capabilities
        case upload(ChatMediaCodec.SealedObject)
        case download(ChatMediaCodec.Pointer)
    }

    struct Reply: Sendable {
        let status: Int
        let contentType: String?
        let digest: String?
        let body: Data
    }

    struct Problem: Error {
        let status: Int
        let code: String
        var invalidatesScope: Bool { code=="login_required" || code=="pair_required" || code=="space_changed" }
        var gatewayLost: Bool {
            [502,503,504].contains(status) && ["media_unavailable","upstream_unavailable"].contains(code)
        }
    }

    let audience:ChatMediaCodec.Audience
    let request:@Sendable (Route) async throws -> Reply

    static func live(audience:ChatMediaCodec.Audience,token:String) -> Self {
        Self(audience:audience,request:{ route in
            let endpoint:String, method:String, acceptable:String, cap:Int
            let body:Data?
            switch route {
            case .capabilities:
                endpoint="capabilities";method="GET";acceptable="application/json";cap=16_384;body=nil
            case .upload(let object):
                guard object.pointer.valid, object.packet.count==object.pointer.bytes+28 else { throw ChatMediaCodec.Failure.format }
                endpoint=object.pointer.id;method="POST";acceptable="application/json";cap=16_384;body=object.packet
            case .download(let pointer):
                guard pointer.valid else {throw ChatMediaCodec.Failure.format}
                endpoint=pointer.id;method="GET";acceptable="application/octet-stream"
                cap=max(16_384,pointer.bytes+28);body=nil
            }
            guard let url=URL(string:SyncPilotWire.dedicated+"/v6/contact/media/"+endpoint) else {throw ChatMediaCodec.Failure.unavailable}
            var request=URLRequest(url:url,cachePolicy:.reloadIgnoringLocalCacheData,timeoutInterval:20)
            request.httpMethod=method
            request.setValue("Bearer "+(try SyncPilotWire.key(token)),forHTTPHeaderField:"Authorization")
            request.setValue(audience.pair,forHTTPHeaderField:"X-Partner-Space")
            request.setValue("no-store",forHTTPHeaderField:"Cache-Control")
            request.setValue(acceptable,forHTTPHeaderField:"Accept")
            if let body {
                request.setValue("application/octet-stream",forHTTPHeaderField:"Content-Type")
                request.httpBody=body
            }
            let (bytes,http)=try await SyncPilotWire.serviceData(for:request,limit:cap)
            return Reply(status:http.statusCode,contentType:http.mimeType?.lowercased(),
                         digest:http.value(forHTTPHeaderField:"X-Partner-Cipher-SHA256"),body:bytes)
        })
    }

    func capabilities() async throws -> ChatMediaCodec.Capabilities {
        let answer=try await request(.capabilities)
        try checked(answer)
        guard answer.status==200,answer.contentType=="application/json",answer.body.count<=16_384,
              let caps=try? JSONDecoder().decode(ChatMediaCodec.Capabilities.self,from:answer.body),caps.allowed
        else {throw ChatMediaCodec.Failure.unavailable}
        return caps
    }

    func upload(_ object:ChatMediaCodec.SealedObject, now:Int64 = Int64(Date().timeIntervalSince1970*1_000)) async throws {
        let answer=try await request(.upload(object))
        try checked(answer)
        guard [200,201].contains(answer.status),answer.contentType=="application/json",answer.body.count<=16_384,
              let accepted=try? JSONDecoder().decode(ChatMediaCodec.Acknowledgment.self,from:answer.body),
              accepted.accepts(object.pointer,now:now) else {throw ChatMediaCodec.Failure.format}
    }

    func ciphertext(_ pointer:ChatMediaCodec.Pointer) async throws -> Data {
        let answer=try await request(.download(pointer))
        try checked(answer)
        guard answer.status==200,answer.contentType=="application/octet-stream",answer.digest==pointer.sha256,
              answer.body.count==pointer.bytes+28 else {throw ChatMediaCodec.Failure.format}
        return answer.body
    }

    /// An upload acknowledgment may have been lost. Only the exact original
    /// packet confirms delivery, and only a structured "not_found" permits writing.
    func alreadyUploaded(_ object:ChatMediaCodec.SealedObject) async throws -> Bool {
        try Task.checkCancellation()
        do {
            let packet=try await ciphertext(object.pointer)
            try Task.checkCancellation()
            guard packet==object.packet else {throw ChatMediaCodec.Failure.format}
            return true
        } catch let problem as Problem where problem.status==404 && problem.code=="not_found" {
            try Task.checkCancellation()
            return false
        }
    }

    func read(_ pointer:ChatMediaCodec.Pointer,sender:String,cache:ChatMediaCodec.Cache) async throws -> Data {
        guard pointer.valid else {throw ChatMediaCodec.Failure.format}
        let cacheKey=[audience.pair,audience.actor,sender,pointer.id,pointer.sha256].joined(separator:":")
        if let packet=await cache.read(cacheKey) { return try audience.open(packet,pointer:pointer,sender:sender) }
        try Task.checkCancellation()
        let packet=try await ciphertext(pointer)
        try Task.checkCancellation()
        let clear=try audience.open(packet,pointer:pointer,sender:sender)
        await cache.put(packet,key:cacheKey)
        return clear
    }

    private func checked(_ response:Reply) throws {
        guard (200..<300).contains(response.status) else {
            struct Body:Decodable {let error:String}
            let permitted:Set<String>=["login_required","pair_required","space_changed","not_found","slow_down",
                "media_unavailable","upstream_unavailable",
                "media_quota","media_expired","media_conflict","upload_pending","too_large","upload_expired"]
            let reason=(response.contentType=="application/json" && response.body.count<=16_384)
                ? (try? JSONDecoder().decode(Body.self,from:response.body).error) : nil
            throw Problem(status:response.status,code:reason.map{permitted.contains($0) ? $0 : ""} ?? "")
        }
    }
}
