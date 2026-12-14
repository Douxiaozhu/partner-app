"""Run the actual account state machine offline with a disposable keychain and fixture transport."""
import os
import subprocess
import tempfile
from pathlib import Path

root = Path(__file__).resolve().parents[1] / "BetweenUs"
account = (root / 'AccountCenter.swift').read_text()
account = account[account.index('@MainActor'):account.index('private struct AvatarImport')]
wire = (root / 'SyncPilotWire.swift').read_text()
# Test-only seams applied to a temporary copy. The app sources are never rewritten.
start = wire.index('\n', wire.index('private static func transport('))
end = wire.index('\n    }', start)
wire = wire[:start] + '\n        try Fixture.transport(path, body)' + wire[end:]
start = wire.index('\n', wire.index('static func proof('))
end = wire.index('\n        }', start)
wire = wire[:start] + '\n            String(repeating: "e", count: 64)' + wire[end:]
assert 'session.data(for:' not in wire and 'session.bytes(for:' not in wire

stubs = r"""
import Foundation
protocol ObservableObject {}
@propertyWrapper struct Published<T> {
    var wrappedValue: T
    init(wrappedValue: T) { self.wrappedValue = wrappedValue }
}
func L(_ text: String) -> String { text }
func LF(_ text: String, _ values: String...) -> String {
    values.enumerated().reduce(text) { $0.replacingOccurrences(of:"{\($1.offset)}",with:$1.element) }
}
// The real composer is covered separately by the Darwin-only ChatComposerChecks.
enum ContactChat {
    final class ComposerMemory {
        func discardAccount(_ username: String) {}
        func updateAccount(_ username: String?) {}
        func observeBinding(owner: String, space: String?, onlyIfSpace: String?) {}
    }
}
enum SharedKeychain {
    static var values = [String:String]()
    static func get(_ name: String) throws -> String? { values[name] }
    static func put(_ name: String, _ value: String?) throws { values[name] = value }
}
enum SharedCipher {
    struct Failure: LocalizedError { let reason: String }
    static func newKey() throws -> String { String(repeating: "a", count: 64) }
    static func username(_ text: String) throws -> String { text }
}
enum Fixture {
    static var attempts = 0, logins = 0
    static var unavailable = false, taken = false
    static var serverSalt = String(repeating: "a", count: 32)
    static func transport(_ path: String, _ data: Data?) throws -> Data {
        if path == "/v5/register" {
            attempts += 1
            if unavailable { throw URLError(.timedOut) }
            if taken { throw SyncPilotWire.Problem(status: 409, code: "account_number_taken") }
        } else if path.hasPrefix("/v5/password/salt?") {
            return try JSONEncoder().encode(["salt":serverSalt])
        } else if path == "/v5/login" { logins += 1 }
        else if path == "/v4/profile" {
            return try JSONEncoder().encode(SyncPilotWire.AccountProfile(displayName:"Test", accountNumber:"279999", avatar:nil))
        } else if path == "/v5/password/status" || path == "/v5/password" {
            return try JSONEncoder().encode(["configured":true])
        } else { fatalError("Unexpected endpoint") }
        return try JSONEncoder().encode(["username":"example","session":String(repeating:"b",count:64)])
    }
}
"""
test = r"""
@main struct Test {
    @MainActor static func main() async throws {
        let id = "279999", password = "061428", slot = "pending-password-account:" + id
        func enroll(_ account: PartnerAccount) async throws {
            try await account.register(name:"Test", number:id, password:password, confirmation:password)
        }
        let initial = PartnerAccount()
        do {
            try await initial.register(name:"Test", number:id, password:password, confirmation:"061429")
            fatalError("Mismatched password accepted")
        } catch { precondition(Fixture.attempts == 0 && initial.session == nil) }
        do {
            try await initial.register(name:"Test", number:id, password:"01234", confirmation:"01234")
            fatalError("Five-character password accepted")
        } catch { precondition(Fixture.attempts == 0 && initial.session == nil) }
        try await enroll(initial)
        precondition(initial.newlyCreated && initial.arrival && initial.passwordConfigured == true)
        precondition(SharedKeychain.values[slot] == nil && !SharedKeychain.values.values.contains(password))
        await initial.refresh()
        precondition(initial.profile?.accountNumber == id)
        do {
            try await initial.changePassword(new:"12345",confirmation:"12345",current:password,recovery:nil)
            fatalError("Five-character password accepted on change")
        } catch let issue as SyncPilotWire.Problem { precondition(issue.code == "invalid_password") }
        try await initial.changePassword(new:"526491",confirmation:"526491",current:password,recovery:nil)
        try await initial.changePassword(new:password,confirmation:password,current:"526491",recovery:nil)
        initial.finishArrival()
        precondition(!initial.arrival)
        let reopened = PartnerAccount()
        try reopened.readStoredSession()
        precondition(reopened.session == initial.session && !reopened.arrival)
        // Even when a faulty Keychain leaves the deleted account's record, never reopen it in this process.
        reopened.retireDeletedAccount("different")
        precondition(reopened.session == initial.session)
        reopened.retireDeletedAccount("example")
        precondition(reopened.session == nil)
        try reopened.readStoredSession()
        precondition(reopened.session == nil)
        SharedKeychain.values.removeAll()
        Fixture.taken = true
        let other = PartnerAccount()
        do { try await enroll(other); fatalError("Taken ID") }
        catch { precondition(Fixture.logins == 0 && other.session == nil && SharedKeychain.values[slot] == nil) }
        Fixture.unavailable = true
        do { try await enroll(other); fatalError("Expected timeout") }
        catch { precondition(SharedKeychain.values[slot] != nil && other.session == nil) }
        Fixture.unavailable = false
        Fixture.serverSalt = String(repeating:"f", count:32)
        do { try await enroll(other); fatalError("Unrelated account") }
        catch { precondition(Fixture.logins == 0 && other.session == nil) }
        Fixture.serverSalt = String(repeating:"a", count:32)
        try await enroll(other)
        precondition(Fixture.logins == 1 && other.arrival && other.newlyCreated && SharedKeychain.values[slot] == nil)
        SharedKeychain.values.removeAll()
        let last = PartnerAccount()
        Fixture.unavailable = true
        do { try await enroll(last); fatalError("Expected timeout") }
        catch { precondition(SharedKeychain.values[slot] != nil) }
        Fixture.unavailable = false
        try await last.signIn(number:id,password:password)
        let recovery = try last.recoveryKey()
        precondition(!last.newlyCreated && last.arrival && recovery == String(repeating:"a", count:64))
        precondition(SharedKeychain.values[slot] == nil)
        print("PASS: 6-digit creation, login, password change, rejection below minimum, arrival, relaunch, taken ID, timeout, matching signup retry and recovery key retention")
    }
}
"""
with tempfile.TemporaryDirectory() as temp:
    directory = Path(temp)
    (directory / "Account.swift").write_text(stubs + account + test)
    (directory / "Wire.swift").write_text(wire)
    subprocess.run([os.getenv("SWIFTC","swiftc"), "-swift-version","5", "Account.swift","Wire.swift","-o","run"],cwd=temp,check=True)
    subprocess.run(["./run"],cwd=temp,check=True)
