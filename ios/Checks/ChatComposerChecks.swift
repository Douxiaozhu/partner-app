import Foundation

@main struct ChatComposerChecks {
    @MainActor static func main() async throws {
        let space = "11111111-1111-4111-8111-111111111111"
        let nextSpace = "55555555-5555-4555-8555-555555555555"
        let alice = "22222222-2222-4222-8222-222222222222"
        let bob = "33333333-3333-4333-8333-333333333333"
        let charlie = "44444444-4444-4444-8444-444444444444"
        let circle = String(repeating: "a", count: 64)
        let checked = try ContactChat.Scope(space:space,actor:alice,peer:bob,circle:circle)
        let changedPeer = try ContactChat.Scope(space:space,actor:alice,peer:charlie,circle:circle)
        let changedActor = try ContactChat.Scope(space:space,actor:charlie,peer:bob,circle:circle)
        let changedSpace = try ContactChat.Scope(space:nextSpace,actor:alice,peer:bob,circle:circle)
        let client = ContactChat.Client(scope:checked,request:{ _,_ in throw CancellationError() })
        let text = "Synthetic memory-only draft"
        let quote = ContactChat.Message(id:UUID().uuidString.lowercased(),seq:12,sender:bob,text:"Synthetic parent",sent:999)
        let memory = ContactChat.ComposerMemory()
        precondition(memory.resume(owner:"account-a",scope:checked)==nil)
        memory.updateAccount("account-a")
        memory.observeBinding(owner:"account-a",space:space)
        guard let session=memory.resume(owner:"account-a",scope:checked) else { preconditionFailure("missing initial scope") }
        memory.edit(text,in:session)
        memory.quote(quote,in:session)

        let history=(1...225).map { ContactChat.Message(id:UUID().uuidString.lowercased(),seq:Int64($0),sender:bob,text:"Fixture \($0)",sent:Int64($0)) }
        guard let older=ContactChat.ConversationViewport.capture(messages:history,visible:[7,8,9],revealedCount:100) else {
            preconditionFailure("old viewport")
        }
        precondition(older.anchor==7 && older.fitting(history).revealedCount==219)
        precondition(older.fitting(Array(history.suffix(100))).anchor==nil)
        let latest=ContactChat.ConversationViewport.capture(messages:history,visible:[224,225],revealedCount:200)
        precondition(latest?.anchor==nil && latest?.revealedCount==200)
        precondition(ContactChat.ConversationViewport.capture(messages:history,visible:[],revealedCount:100)==nil)
        memory.rememberSearch("test search",in:session)
        memory.rememberViewport(older,in:session)

        // A new presentation (tab, back navigation or unlock) keeps the same handle and content.
        precondition(memory.resume(owner:"account-a",scope:checked)==session)
        precondition(memory.read(session).draft==text && memory.read(session).quote==quote)
        precondition(memory.presentation(for:session).search=="test search" && memory.presentation(for:session).viewport==older)
        memory.observeBinding(owner:"account-a",space:nil,onlyIfSpace:nextSpace)
        precondition(memory.read(session).draft==text)
        // Expiry hides the compose data. A fresh session for the same account can restore it.
        memory.updateAccount(nil)
        precondition(memory.read(session).draft.isEmpty && memory.read(session).quote==nil)
        precondition(memory.presentation(for:session).search.isEmpty && memory.presentation(for:session).viewport==nil)
        precondition(memory.resume(owner:"account-a",scope:checked)==nil)
        memory.edit("forbidden",in:session)
        memory.updateAccount("account-a")
        precondition(memory.resume(owner:"account-a",scope:checked)==session)
        precondition(memory.read(session).draft==text && memory.read(session).quote==quote)
        precondition(memory.presentation(for:session).search=="test search" && memory.presentation(for:session).viewport==older)

        let payload=ContactChat.QuoteText.compose(text,quoting:quote.text)
        let wire=try client.prepare(payload)
        guard let operation=memory.enqueue(wire,text:payload,clearsDraft:true,in:session) else { preconditionFailure("enqueue") }
        precondition(memory.begin(operation,in:session) && !memory.begin(operation,in:session))
        precondition(memory.resume(owner:"account-a",scope:checked)==session)
        precondition(memory.read(session).busy && memory.read(session).pending?.wire==wire)
        precondition(memory.failed(operation,terminal:false,in:session))
        precondition(memory.read(session).pending?.wire==wire && memory.read(session).draft==text)
        precondition(memory.begin(operation,in:session))
        precondition(memory.accepted(operation,in:session))
        precondition(memory.read(session).draft.isEmpty && memory.read(session).quote==nil)

        memory.edit(text,in:session)
        memory.quote(quote,in:session)
        guard let earlier=memory.enqueue(try client.prepare(payload),text:payload,clearsDraft:true,in:session) else {
            preconditionFailure("enqueue earlier draft")
        }
        memory.edit("New edit",in:session)
        precondition(memory.accepted(earlier,in:session))
        precondition(memory.read(session).draft=="New edit" && memory.read(session).quote==quote)
        let location="Synthetic attached location"
        guard let attachment=memory.enqueue(try client.prepare(location),text:location,clearsDraft:false,in:session) else {
            preconditionFailure("enqueue attachment")
        }
        precondition(memory.accepted(attachment,in:session))
        precondition(memory.read(session).draft=="New edit" && memory.read(session).quote==quote)
        guard let terminal=memory.enqueue(try client.prepare(payload),text:payload,clearsDraft:true,in:session) else {
            preconditionFailure("enqueue terminal")
        }
        precondition(memory.failed(terminal,terminal:true,in:session))
        precondition(memory.read(session).pending==nil && memory.read(session).draft=="New edit")
        memory.quote(nil,in:session)
        precondition(memory.read(session).quote==nil)
        memory.edit("",in:session)
        precondition(memory.read(session).draft.isEmpty)

        memory.edit(text,in:session)
        memory.quote(quote,in:session)
        guard let late=memory.enqueue(try client.prepare(payload),text:payload,clearsDraft:true,in:session) else {
            preconditionFailure("enqueue before unbind")
        }
        memory.observeBinding(owner:"account-a",space:nil,onlyIfSpace:space)
        precondition(memory.resume(owner:"account-a",scope:checked)==nil)
        precondition(memory.read(session).draft.isEmpty && memory.read(session).pending==nil)
        memory.observeBinding(owner:"account-a",space:space)
        guard let rebound=memory.resume(owner:"account-a",scope:checked) else { preconditionFailure("missing rebound scope") }
        precondition(rebound != session && memory.read(rebound).draft.isEmpty)
        precondition(memory.presentation(for:rebound).search.isEmpty && memory.presentation(for:rebound).viewport==nil)
        memory.rememberSearch("stale scope",in:session)
        memory.rememberViewport(older,in:session)
        precondition(memory.presentation(for:rebound).search.isEmpty && memory.presentation(for:rebound).viewport==nil)
        memory.edit("Rebound draft",in:rebound)
        precondition(!memory.accepted(late,in:session) && !memory.failed(late,terminal:true,in:session))
        precondition(memory.read(rebound).draft=="Rebound draft")
        guard let newPeer=memory.resume(owner:"account-a",scope:changedPeer) else { preconditionFailure("changed peer") }
        precondition(newPeer != rebound && memory.read(newPeer).draft.isEmpty)
        memory.edit("Draft to changed peer",in:newPeer)
        guard let newActor=memory.resume(owner:"account-a",scope:changedActor) else { preconditionFailure("changed actor") }
        precondition(newActor != newPeer && memory.read(newActor).draft.isEmpty)
        memory.edit("Draft by changed actor",in:newActor)
        memory.observeBinding(owner:"account-a",space:nextSpace)
        precondition(memory.resume(owner:"account-a",scope:changedActor)==nil)
        guard let newSpace=memory.resume(owner:"account-a",scope:changedSpace) else { preconditionFailure("changed space") }
        precondition(newSpace != newActor && memory.read(newSpace).draft.isEmpty)
        memory.edit("Draft in changed space",in:newSpace)
        memory.updateAccount("account-b")
        precondition(memory.resume(owner:"account-a",scope:changedSpace)==nil)
        guard let other=memory.resume(owner:"account-b",scope:changedSpace) else { preconditionFailure("changed account") }
        precondition(memory.read(other).draft.isEmpty)
        memory.edit(text,in:other)
        memory.discardAccount("account-b")
        memory.updateAccount("account-b")
        guard let renewed=memory.resume(owner:"account-b",scope:changedSpace) else { preconditionFailure("after sign-out") }
        precondition(renewed != other && memory.read(renewed).draft.isEmpty)
        guard let signedBackIn=memory.resume(owner:"account-b",scope:checked) else {preconditionFailure("new space")}
        let now=ContinuousClock.now
        let trial=memory.enqueue(wire,text:payload,clearsDraft:true,in:signedBackIn)!
        precondition(memory.begin(trial,in:signedBackIn))
        precondition(memory.failed(trial,terminal:false,in:signedBackIn,error:URLError(.networkConnectionLost),now:now))
        precondition(!memory.begin(trial,in:signedBackIn,automatic:true,now:now))
        let peerCollision=ContactChat.Message(id:wire.id,seq:1,sender:bob,text:payload,sent:1)
        precondition(!memory.reconcile([peerCollision],in:signedBackIn))
        precondition(memory.begin(trial,in:signedBackIn,automatic:true,now:now.advanced(by:.seconds(3))))
        precondition(memory.read(signedBackIn).pending?.wire==wire)
        precondition(!memory.begin(trial,in:signedBackIn,automatic:true,now:now.advanced(by:.seconds(4))))
        precondition(memory.failed(trial,terminal:false,in:signedBackIn,error:URLError(.timedOut),now:now))
        let conflict=ContactChat.Message(id:wire.id,seq:2,sender:alice,text:"different message",sent:2)
        precondition(!memory.reconcile([conflict],in:signedBackIn))
        precondition(!memory.begin(trial,in:signedBackIn,automatic:true,now:now.advanced(by:.seconds(600))))
        memory.edit("unsent, newer draft",in:signedBackIn)
        let verified=ContactChat.Message(id:wire.id,seq:2,sender:alice,text:payload,sent:2)
        precondition(memory.reconcile([verified],in:signedBackIn))
        precondition(memory.read(signedBackIn).pending==nil && memory.read(signedBackIn).draft=="unsent, newer draft")
        for error:Error in [URLError(.secureConnectionFailed),URLError(.serverCertificateUntrusted),
                            CancellationError(),ContactChat.Failure.rejected(429,"slow_down"),ContactChat.Failure.badResponse] {
            var retry=ContactChat.DeliveryRetry()
            retry.failed(error,now:now)
            precondition(!retry.take(now:now.advanced(by:.seconds(600))))
        }
        var retry=ContactChat.DeliveryRetry()
        for i in 0...4 {
            retry.failed(URLError(.cannotFindHost),now:now)
            precondition(retry.take(now:now.advanced(by:.seconds(60))) == (i<3))
        }
        var expired=ContactChat.DeliveryRetry()
        expired.failed(URLError(.timedOut),now:now)
        precondition(!expired.take(now:now.advanced(by:.seconds(901))))
        let oldLogin=memory.enqueue(wire,text:payload,clearsDraft:false,in:signedBackIn)!
        precondition(memory.begin(oldLogin,in:signedBackIn))
        memory.updateAccount(nil)
        memory.updateAccount("account-b")
        precondition(memory.failed(oldLogin,terminal:false,in:signedBackIn,error:URLError(.timedOut),now:now))
        precondition(!memory.begin(oldLogin,in:signedBackIn,automatic:true,now:now.advanced(by:.seconds(5))))
        let rotated=try ContactChat.Scope(space:space,actor:alice,peer:bob,circle:String(repeating:"b",count:64))
        precondition(memory.resume(owner:"account-b",scope:rotated) != signedBackIn)
        precondition(!memory.isCurrent(signedBackIn))
        try checkRelaunch(scope:checked, changed:[rotated,changedPeer,changedActor,changedSpace], client:client)
        let foregroundScope = try ContactChat.Scope(space:space,actor:alice,peer:bob,circle:circle,cacheOwner:"alice")
        try await checkForeground(scope:foregroundScope)
        print("PASS: reconnect backoff, same-wire catch-up, sender/content conflict, key rotation and no TLS or policy replay")
        print("PASS: scoped chat drafts, quotes, search and chronological position survive remount and temporary auth expiry without crossing accounts")
        print("PASS: verified chat send/retry preserves newer edits and rejects stale binding/account callbacks")
    }

    private actor Relay {
        let original: ContactChat.Pending
        let loseAck: Bool
        var calls: [String] = []
        init(_ original: ContactChat.Pending, loseAck: Bool) { self.original=original;self.loseAck=loseAck }
        func request(_ path:String, _ body:Data) throws -> (Int,Data) {
            calls.append(path)
            let payload = try JSONSerialization.jsonObject(with:body) as! [String:Any]
            precondition(payload["space"] as? String == original.space)
            if path == "/v6/contact/chat/poll" {
                precondition(payload["after"] as? Int == 0)
                let delivered = calls.contains("/v6/contact/chat/send")
                let row: [String:Any] = ["seq":9,"sender":original.sender,"id":original.id,"cipher":original.cipher,"sent":1]
                return try (200,JSONSerialization.data(withJSONObject:[
                    "space":original.space,"cursor":delivered ? 9 : 0,"rows":delivered ? [row] : [],"more":false]))
            }
            precondition(path == "/v6/contact/chat/send")
            precondition(payload["cipher"] as? String == original.cipher && payload["id"] as? String == original.id)
            if loseAck { throw ContactChat.Failure.rejected(502,"contact_unavailable") }
            return try (200,JSONSerialization.data(withJSONObject:[
                "space":original.space,"id":original.id,"seq":9,"sent":1]))
        }
    }

    @MainActor private static func checkForeground(scope:ContactChat.Scope) async throws {
        let temp = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer {try? FileManager.default.removeItem(at:temp)}
        for lost in [false,true] {
            let disk = ContactChat.HistoryDisk(directory:temp.appendingPathComponent(UUID().uuidString))
            let memory=ContactChat.ComposerMemory()
            memory.updateAccount("alice")
            memory.observeBinding(owner:"alice",space:scope.space)
            let lease=memory.resume(owner:"alice",scope:scope)!
            let body="Synthetic foreground chat"
            let original=try ContactChat.Client(scope:scope,request:{_,_ in throw CancellationError()}).prepare(body)
            let message=memory.enqueue(original,text:body,clearsDraft:true,in:lease)!
            let relay=Relay(original,loseAck:lost)
            let client=ContactChat.Client(scope:scope,request:{try await relay.request($0,$1)})
            let initial=ContinuousClock.now
            precondition(memory.begin(message,in:lease))
            precondition(memory.failed(message,terminal:false,in:lease,error:URLError(.timedOut),now:initial))
            precondition(memory.pendingForForeground(in:lease,now:initial)==nil)
            let due=initial.advanced(by:.seconds(5))
            let view=UUID()
            memory.opened(view,in:lease)
            try await memory.catchUpAndDeliver(message,in:lease,client:client,disk:disk,now:{due},authorized:{true})
            memory.closed(view)
            try await memory.catchUpAndDeliver(message,in:lease,client:client,disk:disk,now:{due},authorized:{false})
            let before=await relay.calls
            precondition(before.isEmpty)
            do {
                try await memory.catchUpAndDeliver(message,in:lease,client:client,disk:disk,now:{due},authorized:{true})
                precondition(!lost)
            } catch ContactChat.Failure.rejected(502,_) {
                precondition(lost)
                let later=initial.advanced(by:.seconds(20))
                precondition(memory.pendingForForeground(in:lease,now:later)?.wire == original)
                try await memory.catchUpAndDeliver(message,in:lease,client:client,disk:disk,now:{later},authorized:{true})
            }
            let requests=await relay.calls
            precondition(requests == ["/v6/contact/chat/poll","/v6/contact/chat/send"] + (lost ? ["/v6/contact/chat/poll"] : []))
            precondition(memory.read(lease).pending==nil && !memory.read(lease).busy)
        }
        print("PASS: verified foreground catch-up, no hidden receipts, lost gateway response, visible UI and revoked authorization")
    }

    @MainActor private static func checkRelaunch(scope:ContactChat.Scope, changed:[ContactChat.Scope],
                                                 client:ContactChat.Client) throws {
        typealias Composer = ContactChat.ComposerMemory
        let owner = "alice", slot = ContactChat.DeliveryStore.slot(owner)
        var keys: [String:String] = [:], failWrites = false
        func reopened(_ identity:String = owner, _ audience:ContactChat.Scope = scope,
                      session:String = "session-test") -> (Composer, Composer.Lease) {
            let mock = ContactChat.DeliveryStore(sessionHash:session, get:{ keys[$0] }, put:{ name,value in
                if failWrites { throw CancellationError() }
                keys[name] = value
            })
            let fresh = Composer()
            fresh.updateAccount(identity)
            return (fresh, fresh.resume(owner:identity, scope:audience, store:mock)!)
        }
        let (first, initial) = reopened()
        first.edit("unfinished draft",in:initial)
        precondition(keys.isEmpty)
        let text = "synthetic queued payload", wire = try client.prepare(text)
        let queued = first.enqueue(wire,text:text,clearsDraft:true,in:initial)!
        precondition(first.begin(queued,in:initial))
        let (interrupted, early) = reopened()
        precondition(interrupted.read(early).pending?.wire == wire)
        precondition(!interrupted.begin(interrupted.read(early).pending!,in:early,automatic:true,now:.now.advanced(by:.seconds(60))))
        precondition(first.failed(queued,terminal:false,in:initial,error:URLError(.notConnectedToInternet)))
        let sealed = keys[slot]!
        for value in [text, wire.cipher, wire.id, "session-test", "unfinished draft"] {
            precondition(!sealed.contains(value) && Data(base64Encoded:sealed)!.range(of:Data(value.utf8)) == nil)
        }
        for subject in changed {
            let (other, lease) = reopened(owner,subject)
            precondition(other.read(lease).pending == nil)
        }
        keys[ContactChat.DeliveryStore.slot("bobby")] = sealed
        let (other, lease) = reopened("bobby")
        precondition(other.read(lease).pending == nil)
        keys[slot] = "broken"
        let (broken, none) = reopened()
        precondition(broken.read(none).pending == nil)
        keys[slot] = sealed
        let (newLogin, newLease) = reopened(session:"other-session")
        precondition(!newLogin.begin(newLogin.read(newLease).pending!,in:newLease,automatic:true,now:.now.advanced(by:.seconds(30))))
        let (reloaded, current) = reopened()
        let restored = reloaded.read(current).pending!
        precondition(restored.wire == wire && restored.text == text && reloaded.read(current).draft.isEmpty)
        precondition(!reloaded.begin(restored,in:current,automatic:true))
        precondition(reloaded.begin(restored,in:current,automatic:true,now:.now.advanced(by:.seconds(3))))
        precondition(reloaded.failed(restored,terminal:false,in:current,error:URLError(.serverCertificateUntrusted)))
        let (untrusted, untrustedLease) = reopened()
        precondition(!untrusted.begin(untrusted.read(untrustedLease).pending!,in:untrustedLease,automatic:true,now:.now.advanced(by:.seconds(120))))
        failWrites=true
        untrusted.abandonPending(in:untrustedLease)
        precondition(untrusted.read(untrustedLease).storageFailed && untrusted.read(untrustedLease).pending != nil)
        failWrites=false
        untrusted.abandonPending(in:untrustedLease)
        precondition(keys[slot] == nil && untrusted.read(untrustedLease).pending == nil)
        keys[slot] = sealed
        let (catchUp, valid) = reopened()
        let received = ContactChat.Message(id:wire.id,seq:42,sender:scope.actor,text:text,sent:100)
        precondition(catchUp.reconcile([received], in:valid) && keys[slot] == nil)
        let location = ContactChat.LocationText.compose(latitude:1,longitude:2,name:"fixture")!
        for body in [location,ContactChat.QuoteText.compose(location,quoting:"fixture")] {
            let local = catchUp.enqueue(try client.prepare(body),text:body,clearsDraft:false,in:valid)!
            let view=UUID(), start=ContinuousClock.now
            let due=start.advanced(by:.seconds(15))
            catchUp.opened(view,in:valid)
            precondition(local.manualOnly && catchUp.begin(local,in:valid))
            precondition(catchUp.failed(local,terminal:false,in:valid,error:URLError(.timedOut),now:start))
            precondition(keys[slot] == nil && !catchUp.begin(local,in:valid,automatic:true,now:due))
            catchUp.closed(view)
            precondition(catchUp.pendingForForeground(in:valid,now:due)==nil)
            catchUp.opened(view,in:valid)
            precondition(!catchUp.begin(local,in:valid,automatic:true,now:due))
            let (restarted,lease)=reopened()
            precondition(restarted.read(lease).pending==nil)
            precondition(catchUp.begin(local,in:valid,automatic:false,now:due))
            precondition(catchUp.accepted(local,in:valid) && keys[slot]==nil)
            catchUp.closed(view)

            // Even a previously sealed queue with a valid retry deadline
            // must not restore a fixed location on launch.
            let store=ContactChat.DeliveryStore(sessionHash:"session-test",get:{keys[$0]},put:{keys[$0]=$1})
            var oldPlan=ContactChat.DeliveryRetry()
            oldPlan.failed(URLError(.networkConnectionLost),now:start)
            try store.write(local.wire,timing:oldPlan.timing(now:start),owner:owner,scope:scope)
            let (legacy,oldLease)=reopened()
            precondition(legacy.read(oldLease).pending==nil)
            keys[slot]=nil
        }
        print("PASS: fixed locations require an explicit tap for send/retry, never automatic after reconnect, navigation or restart")
        let wall = Date(), instant = ContinuousClock.now
        var retry = ContactChat.DeliveryRetry()
        retry.failed(URLError(.timedOut),now:instant)
        let saved = retry.timing(now:instant,wall:wall)!
        for elapsed in [-60,901] {
            var old = ContactChat.DeliveryRetry()
            old.restore(saved,now:instant,wall:wall.addingTimeInterval(Double(elapsed)))
            precondition(!old.take(now:instant.advanced(by:.seconds(120))))
        }
        print("PASS: encrypted pending relaunch, wire reuse, catch-up, session/owner/pair isolation, clock and storage failure")
    }
}
