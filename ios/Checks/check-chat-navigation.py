"""Source-level navigation contracts; the real edge swipe is a separate device check."""
from pathlib import Path
import re

app = Path(__file__).resolve().parents[1] / "BetweenUs"
route = (app / "ContactFeatureView.swift").read_text()
panel = (app / "ContactChatPanel.swift").read_text()
root = (app / "BetweenUsApp.swift").read_text()
hub = route.split("struct PartnerChatHub:",1)[1].split("private struct PartnerSharedAlbum:",1)[0]
assert re.search(r"NavigationLink\s*\{\s*ContactFeatureView\(mode: \.chat\)\s*\.toolbarVisibility\(\.hidden,for:\.tabBar\)",hub)
assert hub.count(".toolbarVisibility(") == 2 and ".navigationBarBackButtonHidden" not in hub
assert "NavigationStack { PartnerChatHub() }" in root
assert ".toolbarVisibility(" not in root
assert "NavigationLink { PartnerSharedMusic() }" in hub and "PartnerSharedAlbum()" in hub
assert ".safeAreaInset(edge:.bottom,spacing:0) { composer }" in panel
assert re.search(r"HStack\(alignment:\.bottom,spacing:9\)\s*\{\s*attachmentMenu\s*messageInput\.layoutPriority\(1\)\s*composerAccessories",panel)
assert 'accessibilityIdentifier("partner.chat.attachments")' in panel
assert re.search(r"Button\(action:\s*send\)",panel)
assert 'accessibilityIdentifier("partner.chat.send")' in panel
accessories = panel.split("if showMediaControls {",1)[1].split("private var canStartMedia:",1)[0]
assert "Button(action: openChatCamera)" in accessories and "Button(action: startVoice)" in accessories
assert accessories.index("} else {") < accessories.index("Button(action: send)")
assert ".onDisappear" in panel and "rememberPosition()" in panel and "proxy.scrollTo(seq,anchor:.top)" in panel
assert ".navigationBarBackButtonHidden" not in panel
print("PASS: shared tab, partner and AI chat hide tabs; album and playlist retain native navigation and the attachment/input/accessory layout")

media=(app / "ChatMediaViews.swift").read_text()
assert panel.count("publicChatLinkHTML(")==1 and "publicChatLinkHTML(" not in media
assert 'Button(L("生成预览")) {prepareLinkPreview(preview)}' in panel
assert "ContactChat.LinkCard.parse(text.body)" in panel and "Button {openURL(link.url)}" in panel
assert "guard !cameraOpen,gallery==nil,!albumOpen" in panel
assert ".sweep" not in media and "PhotosPicker" not in media.split("struct ChatMediaGallery",1)[1]
print("PASS: rich-link fetch has only explicit compose action; receiving tiles and viewer never preview pages")

# The route hint is local. Sending a recognized topic or retrying must not open a review sheet.
chat = (app / "AIChatView.swift").read_text()
submit = chat.split("private func submit(", 1)[1].split("private func append(", 1)[0]
assert re.search(r'if channel == \.guided, let next \{\s*send\(question,request:\.guided\(next,AppCopy.current\),selection:next\)', submit)
assert 'Button { submit(text) }' in chat and 'Button(L("重试")) { submit(text) }' in chat
assert 'job == nil' in submit and 'pending == nil' in submit and 'scene == .active' in submit
assert 'AIChat.select(text,after:choice)' in chat and 'pilotReview' not in chat
assert 'AIChat.fallback(question)' in submit and 'pending = request' in submit
print("PASS: one-tap topic send and retry, local fallback, separate original-text preview")

assert 'if allowRecords && store != nil && !asking' in chat and 'guard !asking else' in chat
assert 'draft = otherDraft' in chat and 'otherDraft = previous' in chat
assert 'AIChat.Question(question,context:publicQuestions' in submit
assert submit.index('request:.question(item)') < submit.index('AIChat.select(question')
assert 'publicQuestions = Array((item.context + [item.question]).suffix(2))' in chat
print("PASS: private QA composer isolated from imported records and on-device drafts")
assert 'if allowRecords, !asking, let store' in chat
assert 'GeminiChat(allowRecords:false)' in (app / 'AccountCenter.swift').read_text()
assert 'let session = direct ? nil : account.session' in chat
assert 'if AIChat.Pilot.bundled == nil' in chat
print('PASS: internal chat before login, no access to local sources or session credentials')

direct=(app / 'GeminiChat.swift').read_text()
assert 'AIChat.remote(.question(input),token:nil,pilot:pilot' in direct
assert r'thread.turns.suffix(2).filter { $0.provider == "deepseek" }.map(\.question)' in direct
assert 'list.prefix(20)' in direct and 'thread.turns.suffix(24)' in direct
assert 'PhotosPickerItem' in direct and 'image:photo' in direct
assert all(word not in direct for word in ['session?.token','CycleLog','DiaryStore','ContactChat','CLLocation','regionCode'])
print("PASS: direct question context, photo opt-in and per-device text history bounds")
check=direct.split("private struct GeminiConnectionCheck:",1)[1]
assert "AIChat.checkConnection(pilot)" in check
assert all(x not in check for x in ["AIChat.remote", "send()", "thread.turns", "draft", "GeminiPhoto"])

home=(app/'HomeDates.swift').read_text()
assert 'Tab(L("共享"), systemImage: "person.2"' in root and '.navigationTitle(L("共享"))' in hub
assert 'CycleTrackingView()' in hub and 'GeminiChat(allowRecords:true)' in hub and 'else { AIChatView() }' in hub
assert 'CycleTrackingView()' not in home and 'GeminiChat(' not in home and 'PartnerAIView()' in home
assert 'partner.history.query' in direct and 'partner.history.search' in direct and 'partner.gemini.search' in direct
assert '.offset(x:offset-width)' in direct and '0.86' not in direct
search=direct.split('private var matches:',1)[1].split('private var profile:',1)[0]
assert 'AIChat.History.snippet(in:turn.question' in search and 'snippet(in:turn.reply' in search
assert 'destination=hit.turnID' in search and 'reader.scrollTo(destination' in direct
assert all(term not in search for term in ['.remote(', 'send()', 'URLRequest', 'UserDefaults'])
print("PASS shared tab routes, full-screen local history, search and jump")
