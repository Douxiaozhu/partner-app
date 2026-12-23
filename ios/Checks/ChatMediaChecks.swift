import Foundation
import CoreGraphics
import ImageIO
import UniformTypeIdentifiers

@main struct ChatMediaChecks {
    struct Vector: Decodable {
        let circle:String;let pair:String;let sender:String;let id:String;let nonce:String
        let plaintext:String;let packet:String;let sha256:String
    }
    static func main() async throws {
        let vector=try JSONDecoder().decode(Vector.self,from:Data(contentsOf:URL(fileURLWithPath:CommandLine.arguments[1])))
        let peer="11223344-5566-4788-8999-aabbccddeeff"
        let sender=try ChatMediaCodec.Audience(circle:vector.circle,pair:vector.pair,actor:vector.sender,peer:peer)
        let recipient=try ChatMediaCodec.Audience(circle:vector.circle,pair:vector.pair,actor:peer,peer:vector.sender)
        let clear=ChatMediaCodec.hex(vector.plaintext)!
        let object=try sender.seal(clear,id:vector.id,nonce:ChatMediaCodec.hex(vector.nonce))
        precondition(object.packet==ChatMediaCodec.hex(vector.packet) && object.pointer.sha256==vector.sha256)
        let opened=try recipient.open(object.packet,pointer:object.pointer,sender:vector.sender)
        precondition(opened==clear)
        precondition((try? recipient.open(object.packet,pointer:object.pointer,sender:peer))==nil)
        var corrupt=object.packet;corrupt[corrupt.startIndex+14]^=1
        precondition((try? recipient.open(corrupt,pointer:object.pointer,sender:vector.sender))==nil)
        let swapped=ChatMediaCodec.Pointer(id:"a1111111-b222-4333-8444-a55555555556",bytes:clear.count,sha256:vector.sha256)
        precondition((try? recipient.open(object.packet,pointer:swapped,sender:vector.sender))==nil)

        let caps=Data(#"{"protocol":"partner-contact-media-v1","maxPhotos":3,"maxVoiceMs":60000,"maxObjectBytes":8388608}"#.utf8)
        let mock=ChatMediaTransport(audience:recipient,request:{ route in
            switch route {
            case .capabilities:return .init(status:200,contentType:"application/json",digest:nil,body:caps)
            case .upload(let uploaded):
                precondition(uploaded.packet==object.packet)
                let response=Data("""
                {"id":"\(vector.id)","sha256":"\(vector.sha256)","bytes":\(object.packet.count),"expiresAt":4100000000000}
                """.utf8)
                return .init(status:201,contentType:"application/json",digest:nil,body:response)
            case .download(let received):
                precondition(received==object.pointer)
                return .init(status:200,contentType:"application/octet-stream",digest:vector.sha256,body:object.packet)
            }
        })
        let limits=try await mock.capabilities()
        try await mock.upload(object,now:1_000)
        let cache=ChatMediaCodec.Cache()
        let first=try await mock.read(object.pointer,sender:vector.sender,cache:cache)
        let offline=ChatMediaTransport(audience:recipient,request:{ _ in throw ChatMediaCodec.Failure.unavailable })
        let again=try await offline.read(object.pointer,sender:vector.sender,cache:cache)
        precondition(first==clear && again==clear)
        await cache.clear()
        do { _=try await offline.read(object.pointer,sender:vector.sender,cache:cache);preconditionFailure() }
        catch ChatMediaCodec.Failure.unavailable {}
        let disabled=ChatMediaTransport(audience:recipient,request:{ _ in
            .init(status:404,contentType:"application/json",digest:nil,body:Data(#"{"error":"not_found"}"#.utf8))
        })
        do { _=try await disabled.capabilities();preconditionFailure() }
        catch let failure as ChatMediaTransport.Problem {precondition(failure.status==404 && failure.code=="not_found")}
        let forged=ChatMediaTransport(audience:recipient,request:{ _ in
            .init(status:200,contentType:"application/octet-stream",digest:String(repeating:"a",count:64),body:object.packet)
        })
        do { _=try await forged.ciphertext(object.pointer);preconditionFailure() } catch ChatMediaCodec.Failure.format {}
        let found=try await mock.alreadyUploaded(object)
        let missing=try await disabled.alreadyUploaded(object)
        precondition(found && !missing)
        let tampered=ChatMediaTransport(audience:sender,request:{ _ in
            .init(status:200,contentType:"application/octet-stream",digest:vector.sha256,
                  body:Data(repeating:0,count:object.packet.count))
        })
        do { _=try await tampered.alreadyUploaded(object);preconditionFailure() } catch ChatMediaCodec.Failure.format {}
        for status in [404,409,429] {
            let notSafe=ChatMediaTransport(audience:sender,request:{ _ in
                .init(status:status,contentType:"text/html",digest:nil,body:Data())
            })
            do { _=try await notSafe.alreadyUploaded(object);preconditionFailure() }
            catch let issue as ChatMediaTransport.Problem {precondition(issue.status==status)}
        }
        for (status, code, canReconcile) in [(502,"media_unavailable",true),(503,"upstream_unavailable",true),
                                              (503,"setup_required",false),(429,"slow_down",false),(403,"pair_required",false)] {
            let failed=ChatMediaTransport(audience:sender,request:{ _ in
                .init(status:status,contentType:"application/json",digest:nil,body:try JSONEncoder().encode(["error":code]))
            })
            do {try await failed.upload(object);preconditionFailure()}
            catch let issue as ChatMediaTransport.Problem { precondition(issue.gatewayLost == canReconcile) }
        }
        print("PASS: encrypted upload reconciliation checks exact bytes and refuses malformed 404, conflict and rate limit")
        let photos=try sender.prepare([clear,clear,clear],type:.photos,durationMs:nil,limits:limits)
        let photoText=try photos.manifest.text()
        precondition(ChatMediaCodec.Manifest.parse(photoText)==photos.manifest)
        precondition((try? sender.prepare([clear],type:.voice,durationMs:60_001,limits:limits))==nil)
        let audio=try sender.prepare([clear],type:.voice,durationMs:48_000,limits:limits)
        let audioText=try audio.manifest.text()
        precondition(ChatMediaCodec.Manifest.parse(audioText)?.durationMs==48_000)
        precondition(ChatMediaCodec.Manifest.parse(audioText.replacingOccurrences(of:#""items""#,with:#""name":"private.m4a","items""#))==nil)
        let shape=try JSONSerialization.jsonObject(with:ContactChat.encodedMessage(photoText)) as? [String:Any]
        precondition(shape?.count==1 && shape?["text"] as? String==photoText)
        print("PASS: exact cross-platform AES-GCM vector, sender/object binding, disabled capability, bounded pointer/receipt and ciphertext-only cache")

        let folder=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer {try? FileManager.default.removeItem(at:folder)}
        let scope=try ContactChat.Scope(space:vector.pair,actor:vector.sender,peer:peer,circle:vector.circle,cacheOwner:"alice")
        let alice=ContactChat.Client(scope:scope,request:{_,_ in throw CancellationError()})
        let message=try alice.prepare(photoText),voice=try alice.prepare(audioText)
        let disk=ContactChat.HistoryDisk(directory:folder)
        let restarted=ContactChat.HistoryDisk(directory:folder)
        try await disk.storeMedia(photos,wire:message,in:scope,session:"initial")
        let firstLaunch=try await restarted.restoreMedia(in:scope,session:"initial")
        precondition(firstLaunch?.0.timing==nil && firstLaunch?.0.pending==message)
        let folderURL=try await disk.mediaQueue(scope)
        let packetURL=folderURL.appendingPathComponent("0")
        let bytes=try Data(contentsOf:packetURL)
        let meta=try String(contentsOf:folderURL.appendingPathComponent("state"),encoding:.utf8)
        precondition(bytes==photos.objects[0].packet && !meta.contains(message.id) && !meta.contains("initial"))
        let changedSession=try await restarted.restoreMedia(in:scope,session:"next")
        let changedOwner=try ContactChat.Scope(space:vector.pair,actor:vector.sender,peer:peer,circle:vector.circle,cacheOwner:"bravo")
        let another=try await restarted.restoreMedia(in:changedOwner,session:"initial")
        let newCircle=try ContactChat.Scope(space:vector.pair,actor:vector.sender,peer:peer,circle:String(repeating:"a",count:64),cacheOwner:"alice")
        let failed=try? await restarted.restoreMedia(in:newCircle,session:"initial")
        precondition(changedSession==nil && another==nil && failed==nil)
        var retry=ContactChat.DeliveryRetry()
        retry.failed(URLError(.networkConnectionLost))
        try await disk.updateMedia(message,in:scope,session:"initial",timing:retry.timing())
        let restored=try await restarted.restoreMedia(in:scope,session:"initial")
        precondition(restored?.0.timing != nil && restored?.1.manifest==photos.manifest &&
                     restored?.1.objects.map(\.packet)==photos.objects.map(\.packet))
        // Simulate an immediate process exit after the user cancels. Leave
        // both packets and a still-valid timer on disk as if cleanup failed.
        guard let permit=restored?.2,permit.active else {preconditionFailure()}
        try permit.revoke()
        precondition(!permit.active && FileManager.default.fileExists(atPath:packetURL.path))
        let cancelled=try await ContactChat.HistoryDisk(directory:folder).restoreMedia(in:scope,session:"initial")
        precondition(cancelled==nil)
        do {
            try await disk.updateMedia(message,in:scope,session:"initial",timing:retry.timing())
            preconditionFailure("a stale write rearmed a cancelled send")
        } catch ChatMediaCodec.Failure.unavailable {}
        let next=try alice.prepare(photoText)
        // No callback to attach the new permit to UI, e.g. immediately leaving a chat.
        try await disk.storeMedia(photos,wire:next,in:scope,session:"initial")
        do {try permit.revoke();preconditionFailure("a stale cancellation erased another draft")} catch {}
        let preserved=try await restarted.restoreMedia(in:scope,session:"initial")
        precondition(preserved?.0.pending==next && preserved?.0.timing==nil && preserved?.2.active==true)
        print("PASS: durable cancel survives interrupted cleanup, blocks stale retry and isolates the next send on navigation")
        try corrupt.write(to:packetURL,options:.atomic)
        let invalid=try? await restarted.restoreMedia(in:scope,session:"initial")
        precondition(invalid==nil)
        try await disk.storeMedia(audio,wire:voice,in:scope,session:"initial")
        try? await disk.updateMedia(message,in:scope,session:"initial",timing:nil,remove:true)
        let replacement=try await restarted.restoreMedia(in:scope,session:"initial")
        precondition(replacement?.1.manifest==audio.manifest && replacement?.0.pending==voice)
        try await disk.updateMedia(voice,in:scope,session:"initial",timing:nil,remove:true)
        precondition(!FileManager.default.fileExists(atPath:folderURL.path))
        try await disk.storeMedia(audio,wire:voice,in:scope,session:"initial")
        let removed=await disk.removeAccount("alice",knownLegacy:[])
        precondition(removed && !FileManager.default.fileExists(atPath:folderURL.path))
        do {try await disk.storeMedia(photos,wire:message,in:scope,session:"initial");preconditionFailure()} catch {}
        print("PASS: submitted photo/voice restart, exact ciphertext, session/owner/key isolation, tamper, stale cancellation and account erasure")

        let ctx=CGContext(data:nil,width:40,height:20,bitsPerComponent:8,bytesPerRow:0,
          space:CGColorSpaceCreateDeviceRGB(),bitmapInfo:CGImageAlphaInfo.noneSkipLast.rawValue)!
        let jpg=NSMutableData()
        let writer=CGImageDestinationCreateWithData(jpg as CFMutableData,UTType.jpeg.identifier as CFString,1,nil)!
        let input:[CFString:Any]=[
          kCGImagePropertyOrientation:6,
          kCGImagePropertyGPSDictionary:[kCGImagePropertyGPSLatitude:31.0,kCGImagePropertyGPSLatitudeRef:"N",
                                         kCGImagePropertyGPSLongitude:121.0,kCGImagePropertyGPSLongitudeRef:"E"],
          kCGImagePropertyTIFFDictionary:[kCGImagePropertyTIFFMake:"fixture-brand"]
        ]
        CGImageDestinationAddImage(writer,ctx.makeImage()!,input as CFDictionary)
        precondition(CGImageDestinationFinalize(writer))
        let sanitized=try ChatMediaPhoto.fromData(jpg as Data)
        let visual=try ChatMediaPhoto.image(sanitized,pixels:1_600)
        let photoSource=CGImageSourceCreateWithData(sanitized as CFData,nil)!
        let properties=CGImageSourceCopyPropertiesAtIndex(photoSource,0,nil) as! [CFString:Any]
        precondition(visual.width==20 && visual.height==40 && properties[kCGImagePropertyGPSDictionary]==nil)
        precondition((properties[kCGImagePropertyTIFFDictionary] as? [CFString:Any])?[kCGImagePropertyTIFFMake]==nil)
        print("PASS: normalized JPEG orientation, stripped GPS and camera metadata")

        let safe="https://www.apple.com/news/test?q=one&b=two"
        let link=ContactChat.WebLink.first(in:"Read (\(safe)).")!
        precondition(link.raw==safe && link.host=="www.apple.com" && link.path=="/news/test")
        for unsafe in ["http://www.apple.com/test","javascript:https://www.apple.com/","https://name@www.apple.com/","https://www.apple.com\\@evil.example/"] {
            precondition(ContactChat.WebLink.first(in:unsafe)==nil)
        }
        let unrelated=ContactChat.WebLink.first(in:"https://www.apple.com.evil.example/"+String(repeating:"a",count:122))!
        precondition(unrelated.host=="www.apple.com.evil.example" && unrelated.path.count==80 && !ContactChat.LinkCard.mayPreview(unrelated))
        let html=Data("""
        <html><head><meta content="News &amp; updates" property="og:title">
        <meta property='og:description' content='A&nbsp;helpful &#x1F680; summary'>
        </head><body><meta property="og:title" content="ignored"></body></html>
        """.utf8)
        let card=ContactChat.LinkCard.fromHTML(html,link:link)!
        precondition(card.title=="News & updates" && card.summary=="A helpful \u{1F680} summary" && card.link?.raw==safe)
        let cardText=card.payload()!
        precondition(ContactChat.LinkCard.parse(cardText)==card && ContactChat.LinkCard.fromHTML(html,link:unrelated)==nil)
        precondition(ContactChat.LinkCard.parse(cardText.replacingOccurrences(of:"www.apple.com",with:"bad.invalid"))==nil)
        let a=ContactChat.Message(id:vector.id,seq:1,sender:vector.sender,text:"an original reply",sent:1)
        let b=ContactChat.Message(id:peer,seq:2,sender:peer,text:"an original reply",sent:1)
        let quote=ContactChat.QuoteText.excerpt(a.text)
        precondition(ContactChat.QuoteText.target(for:quote,before:2,in:[a,b],presentation:{$0})==1)
        precondition(ContactChat.QuoteText.target(for:quote,before:3,in:[a,b],presentation:{$0})==nil)
        precondition(!ContactChat.QuoteText.acceptsSwipe(horizontal:90,vertical:74,startsAt:65))
        precondition(!ContactChat.QuoteText.acceptsSwipe(horizontal:90,vertical:8,startsAt:14))
        precondition(ContactChat.QuoteText.acceptsSwipe(horizontal:67,vertical:12,startsAt:56))
        print("PASS: local HTTPS preview canonical domain, bounded OG summary, exact single text wire and unique quote/swipe guards")
    }
}
