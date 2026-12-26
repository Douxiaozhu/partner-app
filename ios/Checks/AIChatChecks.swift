import Foundation

enum AIChatChecks {
    static func run() throws {
        let longText=String(repeating:"🌷",count:35)+"River [a+b] 旅行"+String(repeating:"春",count:120)
        let snippet=AIChat.History.snippet(in:longText,matching:" river [A+B] ")
        precondition(snippet?.contains("River [a+b]")==true && snippet!.count < 80)
        precondition(AIChat.History.snippet(in:"나들이",matching:"들이")=="나들이")
        precondition(AIChat.History.snippet(in:"海边",matching:".*")==nil)
        precondition(AIChat.History.snippet(in:"你好",matching:" ")==nil)
        precondition(AIChat.History.shouldSwitch(showingHistory:false,x:100,y:9,width:393))
        precondition(AIChat.History.shouldSwitch(showingHistory:true,x:-100,y:9,width:393))
        precondition(!AIChat.History.shouldSwitch(showingHistory:false,x:-120,y:0,width:393))
        precondition(!AIChat.History.shouldSwitch(showingHistory:true,x:-96,y:131,width:393))
        precondition(!AIChat.History.shouldSwitch(showingHistory:false,x:24,y:1,width:393))
        print("PASS local literal history search, Unicode and directional swipes")
        let language = AppCopy.current
        defer { AppCopy.current = language }
        precondition(AIChat.Channel.local.available && !AIChat.Channel.original.available && !AIChat.Channel.guided.available)
        let localToken = String(repeating:"a",count:64)
        for invalid in ["", "host.test", "-bad","bad-","a\n","a:b","a@b","a/b","A","用户",String(repeating:"a",count:64)] {
            precondition(AIChat.Pilot(slug:invalid,token:localToken) == nil)
        }
        let pilot = AIChat.Pilot(slug:"example",token:localToken)!
        precondition(pilot.reviewID == "da8cff6a639f929f968f6f8710d9285f")
        precondition(pilot.approvalLine(for:.japan,on:Date(timeIntervalSince1970:0)) == "adult-pro-unbilled:JP:1970-01-01:" + pilot.reviewID)
        precondition(pilot.approvalLine(for:.usa,on:Date(timeIntervalSince1970:0)) == "adult-pro-unbilled:US:1970-01-01:" + pilot.reviewID)
        precondition(AIChat.PilotCountry(rawValue:"GB") == nil && AIChat.PilotCountry(rawValue:"CN") == nil)
        precondition(AIChat.Pilot(slug:"different",token:localToken)!.reviewID != pilot.reviewID)
        let picked = AIChat.select("SYNTHETIC_DIARY private@example.invalid 约会",after:nil)!
        let task = AIChat.Request.guided(picked,.simplified)
        let credential = String(repeating:"c",count:64)
        let invitation = String(repeating:"d",count:64)
        precondition(AIChat.Pilot.installed(token:nil,device:credential,invitation:invitation) == nil)
        precondition(AIChat.Pilot.installed(token:localToken,device:localToken,invitation:invitation) == nil)
        precondition(AIChat.Pilot.installed(token:localToken,device:credential,invitation:"disabled") == nil)
        let automatic = AIChat.Pilot.installed(token:localToken,device:credential,invitation:invitation)!
        precondition(automatic.automatic && !pilot.automatic)
        // The same test build works before login, without an install or a challenge.
        let buildID = "chat-v1:" + String(repeating:"b",count:64)
        let direct = AIChat.Pilot(internalBuild:buildID)!
        precondition(direct.direct && direct.automatic && direct.reviewID.isEmpty)
        for invalid in ["disabled\n",invitation,buildID+"\n","chat-v1:"] {
            precondition(AIChat.Pilot(internalBuild:invalid) == nil)
        }
        let prompt = "Explain this code\nif a < b { print(a) }"
        let directItem = AIChat.Question(prompt,context:["What is Swift?"],language:.english,tone:.warm,direct:true)!
        let directTask = AIChat.Request.question(directItem)
        let outgoing = try direct.directRequest(directTask,tone:.warm)
        precondition(outgoing.url?.absoluteString == "https://partner-ai-deepseek-qa.douxiaozhudehao.workers.dev/v1/ai/ask")
        precondition(outgoing.value(forHTTPHeaderField:"Authorization") == "PartnerBuild " + String(buildID.dropFirst(8)))
        precondition(outgoing.httpMethod == "POST" && !outgoing.httpShouldHandleCookies)
        let fields = try JSONSerialization.jsonObject(with:outgoing.httpBody!) as! [String:Any]
        precondition(fields.count == 4 && fields["question"] as? String == prompt && fields["context"] as? [String] == ["What is Swift?"])
        // This endpoint tests the phone -> Worker hop, not model eligibility or an answer.
        let bands=AIChat.Insight(extended:false,wide:true,difference:3,locale:.english)
        let summary=try direct.cycleRequest(bands)
        let cycleFields=try JSONDecoder().decode([String:String].self,from:summary.httpBody!)
        precondition(summary.url?.path=="/v1/ai/cycle")
        precondition(cycleFields == ["language":"en","trend":"longer","variation":"wide","history":"short"])
        let focus=Data(#"{"version":1,"kind":"cycle","source":"deepseek","language":"en","focus":"trend"}"#.utf8)
        precondition((try? bands.decode(focus)) == .trend)
        precondition((try? bands.decode(Data(#"{"version":1,"kind":"cycle","source":"mock","language":"en","focus":"trend"}"#.utf8))) == nil)
        let health=try direct.healthRequest()
        precondition(health.url?.absoluteString==direct.origin+"/v1/ai/health")
        precondition(health.httpMethod=="GET" && health.httpBody==nil && !health.httpShouldHandleCookies)
        precondition(health.value(forHTTPHeaderField:"Authorization")==nil && health.timeoutInterval==8)
        precondition((try? automatic.healthRequest())==nil && (try? pilot.healthRequest())==nil)
        precondition(outgoing.timeoutInterval==28)
        func probe(_ body:String,_ status:Int=200,_ mime:String="application/json; charset=utf-8",url:URL?=nil) throws {
            let http=HTTPURLResponse(url:url ?? health.url!,statusCode:status,httpVersion:"HTTP/1.1",
                                     headerFields:["Content-Type":mime])!
            try AIChat.validateHealth(Data(body.utf8),http,request:health)
        }
        let ok=#"{"ok":true}"#
        try probe(ok)
        for fake in [#"{"ok":false}"#,#"{"ok":"true"}"#,#"{"ok":true,"extra":1}"#,
                     "<html>please sign in</html>",String(repeating:"a",count:129)] {
            precondition((try? probe(fake))==nil)
        }
        precondition((try? probe(ok,200,"text/html"))==nil)
        precondition((try? probe(ok,url:URL(string:"https://example.invalid/v1/ai/health")))==nil)
        for code in [301,302,400,401,403,408,429,502,503,504] {
            precondition((try? probe(ok,code))==nil)
        }
        typealias Issue=AIChat.LinkIssue
        for (code,issue) in [(URLError.Code.notConnectedToInternet,Issue.offline),(.cannotFindHost,.dns),
                             (.cannotConnectToHost,.unreachable),(.timedOut,.timedOut),
                             (.networkConnectionLost,.interrupted),(.secureConnectionFailed,.tls),
                             (.serverCertificateUntrusted,.tls)] {
            precondition(Issue(URLError(code))==issue)
        }
        for (code,issue) in [(401,Issue.forbidden),(403,.forbidden),(400,.invalidInput),
                             (429,.limited),(502,.noAnswer),(503,.unavailable),(504,.serverTimeout)] {
            precondition(Issue(AIChat.Failure(status:code))==issue)
        }
        precondition(!Issue.forbidden.retry && !Issue.tls.retry && !Issue.limited.retry && Issue.interrupted.retry)
        print("PASS: independent anonymous AI health request, response validation and actionable failures")
        let jpegFrame = Data([0xff,0xd8,0x02,0x03,0xff,0xd9])
        let withImage = AIChat.Question("Explain this image",context:[],language:.english,tone:.warm,direct:true,image:jpegFrame)!
        let imageRequest = try direct.directRequest(.question(withImage),tone:.warm)
        let imageBody = try JSONSerialization.jsonObject(with:imageRequest.httpBody!) as! [String:Any]
        precondition(Set(imageBody.keys)==["tone","question","language","image","context"])
        precondition(imageRequest.url==outgoing.url && imageBody["image"] as? String == jpegFrame.base64EncodedString())
        precondition(AIChat.Question(prompt,context:[],language:.english,tone:.warm,image:jpegFrame)==nil)
        for bad in [Data(),Data([0xff,0xd8,0,1]),Data([0xff,0xd8])+Data(repeating:0,count:393216)+Data([0xff,0xd9])] {
            precondition(AIChat.Question(prompt,context:[],language:.english,tone:.warm,direct:true,image:bad)==nil)
        }
        print("PASS: image payload isolated to a single direct turn, no account, location or legacy transport")
        precondition((try? direct.directRequest(task,tone:.warm)) == nil)
        precondition((try? direct.prepare(directTask,token:localToken,tone:.warm,claim:true)) == nil)
        precondition(AIChat.Question.allowed(String(repeating:"星",count:1200),direct:true))
        precondition(!AIChat.Question.allowed(String(repeating:"星",count:1201),direct:true))
        for value in ["SYNTHETIC_\nPRIVATE", "我的日记", "user@example.invalid", "Bearer synthetic", "私\n聊"] {
            precondition(AIChat.Question("Hi",context:[value],language:.english,tone:.warm,direct:true) == nil)
        }
        let longReply = "a < b\n" + String(repeating:"星",count:1900)
        let goodReply = try JSONSerialization.data(withJSONObject:["version":1,"kind":"answer","source":"deepseek","language":"en","tone":"warm","text":longReply])
        let parsed = try AIChat.parse(goodReply,status:200,for:directTask,pilotTone:.warm,direct:true)
        precondition(parsed.live && parsed.text == longReply)
        precondition((try? AIChat.parse(goodReply,status:428,for:directTask,pilotTone:.warm,direct:true)) == nil)
        print("PASS: direct chat needs no login, device or activation and is separate from local data")

        for tone in AIChat.Tone.allCases {
            let built = try pilot.prepare(task,token:localToken,tone:tone)
            let verified = try automatic.prepare(task,token:localToken,tone:tone)
            precondition(verified.url?.absoluteString == "https://partner-ai-free-qa.douxiaozhudehao.workers.dev/v1/ai/install/chat")
            let expected = "PartnerDevice ios." + credential
            precondition(verified.value(forHTTPHeaderField:"Authorization") == expected)
            let claim = try automatic.prepare(task,token:localToken,tone:tone,claim:true)
            precondition(claim.value(forHTTPHeaderField:"Authorization") == expected + "." + invitation)
            precondition(!expected.contains(localToken) && !expected.contains(invitation))
            precondition((try? pilot.prepare(task,token:localToken,tone:tone,claim:true)) == nil)
            precondition(!verified.httpShouldHandleCookies && verified.httpMethod == "POST")
            let confirmed = try JSONDecoder().decode([String:String].self,from:verified.httpBody!)
            precondition(built.url?.absoluteString == pilot.origin + "/v1/ai/chat" && !built.httpShouldHandleCookies)
            let auth = built.value(forHTTPHeaderField:"Authorization")!
            precondition(auth.hasPrefix("PartnerQA ") && !auth.contains(localToken) && !auth.contains(pilot.reviewID))
            var fields = try JSONDecoder().decode([String:String].self,from:built.httpBody!)
            precondition(confirmed == fields && confirmed.count == 5)
            precondition(fields.removeValue(forKey:"tone") == tone.rawValue && fields == picked.fields(.simplified))
            var reply:[String:Any] = fields
            reply["tone"] = tone.rawValue
            reply["source"] = "gemini"
            reply["text"] = "Synthetic result"
            reply["version"] = 1
            reply["kind"] = "chat"
            let data = try JSONSerialization.data(withJSONObject:reply)
            let answer = try AIChat.parse(data,status:200,for:task,pilotTone:tone)
            precondition(answer.live && answer.text == "Synthetic result")
            precondition((try? AIChat.parse(data,status:200,for:task,pilotTone:tone == .warm ? .playful : .warm)) == nil)
        }
        let questions = try JSONDecoder().decode([String:[String]].self,
            from:Data(contentsOf:URL(fileURLWithPath:"../server/ai/question-vectors.json")))
        for line in questions["bad"]! + [String(repeating:"字",count:601)] {
            precondition(!AIChat.Question.allowed(line))
            precondition(AIChat.Question("Hello",context:[line],language:.english,tone:.warm) == nil)
        }
        precondition(AIChat.Question("Hello",context:["1","2","3"],language:.english,tone:.warm) == nil)
        for line in questions["good"]! {
            let item = AIChat.Question(line,context:["Hello"],language:.english,tone:.practical)!
            let ask = AIChat.Request.question(item)
            let req = try automatic.prepare(ask,token:localToken,tone:.practical)
            precondition(req.url?.path == "/v1/ai/install/ask")
            precondition((try? ask.payload()) == nil && (try? pilot.prepare(ask,token:localToken,tone:.practical)) == nil)
            let data = try JSONSerialization.jsonObject(with:req.httpBody!) as! [String:Any]
            precondition(data.count == 4 && data["question"] as? String == line && data["context"] as? [String] == ["Hello"])
            var reply:[String:Any] = ["version":1,"source":"gemini","language":"en","tone":"practical","kind":"answer","text":"Test"]
            let response = try AIChat.parse(JSONSerialization.data(withJSONObject:reply),status:200,for:ask,pilotTone:.practical)
            precondition(response.live && response.text == "Test")
            reply["question"] = "echo"
            precondition((try? AIChat.parse(JSONSerialization.data(withJSONObject:reply),status:200,for:ask,pilotTone:.practical)) == nil)
        }
        print("PASS: five-language public questions, privacy guards, isolated context, private authorization and answer envelope")
        let denied = AIChat.Request.original(.init(language:.simplified,message:"SYNTHETIC_DIARY",history:[]))
        precondition((try? pilot.prepare(denied,token:localToken,tone:.warm)) == nil)
        precondition((try? automatic.prepare(denied,token:localToken,tone:.warm)) == nil)
        precondition((try? automatic.prepare(task,token:String(repeating:"b",count:64),tone:.warm)) == nil)
        precondition((try? pilot.prepare(task,token:String(repeating:"b",count:64),tone:.warm)) == nil)
        let vectors = try JSONDecoder().decode([[String:String]].self,
            from: Data(contentsOf:URL(fileURLWithPath:"../server/ai/chat-vectors.json")))
        for fields in vectors {
            let lang = SupportedLocale(rawValue:fields["language"]!)!
            AppCopy.current = lang
            let pick = AIChat.Selection(index:AIChat.topics.firstIndex { $0.id == fields["topic"]! }!,
                                        variant:Int(fields["variant"]!)!, mode:AIChat.Mode(rawValue:fields["mode"]!)!)
            let request = AIChat.Request.guided(pick,lang)
            let body = try JSONDecoder().decode([String:String].self,from:request.payload())
            precondition(fields == body)
            var response: [String:Any] = fields
            response["kind"] = "chat"; response["source"] = "mock"; response["text"] = NSNull(); response["version"] = 1
            let mock = try JSONSerialization.data(withJSONObject:response)
            let rendered = try AIChat.parse(mock,status:200,for:request)
            precondition(!rendered.live && rendered.text == pick.reply)
            response["topic"] = "wrong"
            let bad = try JSONSerialization.data(withJSONObject:response)
            precondition((try? AIChat.parse(bad,status:200,for:request)) == nil)
        }
        var cases = 0
        for locale in SupportedLocale.allCases {
            AppCopy.current = locale
            for id in AIChat.starters {
                var choice = AIChat.select(AIChat.starter(id),after:nil)!
                precondition(choice.topic.id == id)
                let followup = AIChat.select(L("展开说说"),after:choice)!
                for selection in [choice,followup] {
                    let outgoing = try automatic.prepare(.guided(selection,locale),token:localToken,tone:.practical)
                    let sent = try JSONDecoder().decode([String:String].self,from:outgoing.httpBody!)
                    precondition(sent == ["language":locale.rawValue,"topic":id,"variant":"0",
                                          "tone":"practical","mode":selection == choice ? "normal" : "detail"])
                }
                precondition(AIChat.select("SYNTHETIC_UNKNOWN",after:followup) == nil)
                var unique = Set<String>()
                for _ in 0..<3 {
                    unique.insert(choice.reply)
                    let detail = AIChat.select(L("展开说说"),after:choice)!
                    let brief = AIChat.select(L("简短一点"),after:detail)!
                    precondition(detail.variant == choice.variant && detail.reply.hasPrefix(choice.reply))
                    precondition(brief.reply.count < choice.reply.count && choice.reply.hasPrefix(brief.reply))
                    choice = AIChat.select(L("换一个"),after:choice)!
                    cases += 1
                }
                precondition(unique.count == 3 && choice.variant == 0)
            }
        }
        AppCopy.current = .simplified
        let privateLine = "SYNTHETIC_FIXTURE 下雨天去哪约会？"
        let pick = AIChat.select(privateLine,after:nil)!
        precondition(pick.topic.id == "home")
        let guided = try AIChat.Request.guided(pick,.simplified).payload()
        precondition(!String(decoding:guided,as:UTF8.self).contains("SYNTHETIC_FIXTURE"))
        precondition(AIChat.select("???",after:pick) == nil)
        let history = (0..<6).map { AIChat.Pair(question:"q\($0)",answer:"a\($0)") }
        let raw = AIChat.TextRequest(language:.simplified,message:privateLine,history:history)
        precondition(raw.history.count == 3 && raw.preview.contains(privateLine) && !raw.preview.contains("q2"))
        let request = AIChat.Request.original(raw)
        let sent = try JSONSerialization.jsonObject(with:request.payload()) as! [String:Any]
        precondition(sent.count == 3 && sent["message"] as? String == privateLine &&
                    (sent["history"] as? [[String:String]])?.first == ["question":"q3","answer":"a3"])
        for blocked in ["", "   ", "Bearer synthetic", "token: demo", String(repeating:"a",count:64),
                        String(repeating:"😄",count:601)] {
            let value = AIChat.TextRequest(language:.english,message:blocked,history:[])
            precondition(!value.valid && (try? AIChat.Request.original(value).payload()) == nil)
        }
        let valid:[String:Any] = ["version":1,"source":"gemini","kind":"conversation","language":"zh-Hans","text":"你好！"]
        let json = try JSONSerialization.data(withJSONObject:valid)
        let answer = try AIChat.parse(json,status:200,for:request)
        precondition(answer.live && answer.text == "你好！")
        for (key,v) in [("source","mock"),("kind","chat"),("language","ko"),("text",""),("text","https://example.invalid"),
                        ("text",String(repeating:"x",count:601)),("history","unexpected")] {
            var reply = valid; reply[key] = v
            let data = try JSONSerialization.data(withJSONObject:reply)
            precondition((try? AIChat.parse(data,status:200,for:request)) == nil)
        }
        for status in [302,400,401,403,429,502,503,504] {
            precondition((try? AIChat.parse(json,status:status,for:request)) == nil)
        }
        precondition((try? AIChat.parse(Data(repeating:1,count:4097),status:200,for:request)) == nil)
        print("PASS: \(cases) AI chat variations, five languages, context bounds, original text gating and response checks")
    }
}
