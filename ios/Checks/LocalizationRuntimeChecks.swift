import Foundation

@main struct LocalizationRuntimeChecks {
    static func main() throws {
        try PartnerAIChecks.run()
        try AIChatChecks.run()
        let expected: [(SupportedLocale,String,String,String)] = [
            (.simplified,"登录已失效，请重新登录。","无法生成安全密钥。","旧版记录的金额"),
            (.traditional,"登入狀態已失效，請重新登入。","無法產生安全金鑰。","舊版記錄的金額"),
            (.english,"Your session expired. Sign in again.","Couldn’t generate a secure key.","Amount from the previous version"),
            (.japanese,"ログインの有効期限が切れました。再度ログインしてください。","安全なキーを生成できませんでした。","旧バージョンの記録金額"),
            (.korean,"로그인 세션이 만료됐어요. 다시 로그인해 주세요.","보안 키를 만들지 못했어요.","이전 버전에 기록한 금액")
        ]
        let state=SyncPilotWire.Problem(status:401,code:"login_required")
        let secure=SharedCipher.Failure(reason:"无法生成安全密钥。")
        let ray="abcdef87654321-HKG"
        for (locale,login,crypto,legacy) in expected {
            AppCopy.current=locale
            precondition(state.code=="login_required" && state.status==401 && state.localizedDescription==login)
            precondition(secure.localizedDescription==crypto)
            precondition(L(SpendingLine.legacyTitleKey)==legacy)
            let proxy=SyncPilotWire.diagnostic(403,ray:ray,type:"1010",origin:"safe-edge",mitigated:nil,contentType:"text/html",body:"synthetic-private")
            let rendered=SyncPilotWire.Problem(status:403,code:"unexpected_response",diagnostic:proxy).localizedDescription
            precondition(rendered.contains(ray) && rendered.contains("1010") && rendered.contains("403"))
            precondition(!rendered.contains("synthetic-private") && !rendered.contains("{0}"))
            let unhandled=SyncPilotWire.Problem(status:503,code:"unhandled_status").localizedDescription
            precondition(unhandled.contains("503") && !unhandled.contains("{0}") && !unhandled.contains("unhandled_status"))
        }
        print("PASS: loaded actual resources for five languages; localized sync, crypto and legacy label with safe HTTP placeholders")
    }
}
