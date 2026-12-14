import Foundation

@main struct ChatComposerChecks {
    @MainActor static func main() throws {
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

        // A new presentation (tab, back navigation or unlock) keeps the same handle and content.
        precondition(memory.resume(owner:"account-a",scope:checked)==session)
        precondition(memory.read(session).draft==text && memory.read(session).quote==quote)
        memory.observeBinding(owner:"account-a",space:nil,onlyIfSpace:nextSpace)
        precondition(memory.read(session).draft==text)
        // Expiry hides the compose data. A fresh session for the same account can restore it.
        memory.updateAccount(nil)
        precondition(memory.read(session).draft.isEmpty && memory.read(session).quote==nil)
        precondition(memory.resume(owner:"account-a",scope:checked)==nil)
        memory.edit("forbidden",in:session)
        memory.updateAccount("account-a")
        precondition(memory.resume(owner:"account-a",scope:checked)==session)
        precondition(memory.read(session).draft==text && memory.read(session).quote==quote)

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
        guard let signedBackIn=memory.resume(owner:"account-b",scope:changedSpace) else { preconditionFailure("after sign-out") }
        precondition(signedBackIn != other && memory.read(signedBackIn).draft.isEmpty)
        print("PASS: scoped in-memory chat drafts/quotes survive view re-mounts and temporary auth expiration")
        print("PASS: verified chat send/retry preserves newer edits and rejects stale binding/account callbacks")
    }
}
