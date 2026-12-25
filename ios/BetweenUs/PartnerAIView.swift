import SwiftUI
import UIKit

struct PartnerAIView: View {
    var access: PartnerAI.Access = .diary

    var body: some View {
        List {
            if access.canUseDiary {
                Section {
                    NavigationLink { Group {
                        if AIChat.Pilot.bundled != nil { GeminiChat(allowRecords:true) }
                        else { AIChatView() }
                    }.toolbarVisibility(.hidden, for:.tabBar) } label: {
                        HStack(spacing: 14) {
                            Image(systemName: "bubble.left.and.bubble.right.fill").font(.title2)
                                .foregroundStyle(.white).frame(width: 46, height: 46)
                                .background(LinearGradient(colors: [.indigo, .purple], startPoint: .topLeading,
                                                           endPoint: .bottomTrailing), in: RoundedRectangle(cornerRadius: 14))
                            VStack(alignment: .leading, spacing: 4) {
                                Text(L("AI 聊天")).font(.headline)
                                Text(AIChat.Pilot.bundled != nil ? L("Gemini 在线聊天") : L("聊聊约会、相处和想说的话")).font(.subheadline).foregroundStyle(.secondary)
                            }
                        }.padding(.vertical, 5)
                    }.accessibilityIdentifier("partner.ai.chat")
                }
            }
            Section {
                NavigationLink { IdeaForm(kind: .date, access: access) } label: { Label(PartnerAI.Kind.date.title, systemImage: "calendar.badge.plus") }
                NavigationLink { IdeaForm(kind: .place, access: access) } label: { Label(PartnerAI.Kind.place.title, systemImage: "fork.knife") }
                NavigationLink { IdeaForm(kind: .note, access: access) } label: { Label(PartnerAI.Kind.note.title, systemImage: "heart.text.square") }
            } header: {
                Label(L(access.localOnly ? "本机模拟 · 离线可用" : "在线建议"), systemImage: "sparkles")
            } footer: {
                if access.canUseDiary {
                    Text(access.localOnly ? L("本机生成，不上传手帐或聊天。") : L("在线生成只发送所选选项与登录凭证。具体日期和钟点保留在本机。"))
                } else {
                    Text(L("本机模拟，不用登录。进入手帐后才能保存计划和查看回忆。"))
                }
            }
            if access.canUseDiary {
                Section {
                    NavigationLink { MemoryRecapView() } label: { Label(L("回忆助手"), systemImage: "calendar.badge.clock") }
                } footer: { Text(L("只在本机统计约会日期。不会读取日记正文。")) }
            }
        }
        .navigationTitle(L("AI 灵感"))
    }
}

private struct MemoryRecapView: View {
    @Environment(DiaryStore.self) private var store
    var body: some View {
        let recap = LocalDateRecap(store.snapshot.dates.map(\.when))
        Group {
            if recap.count == 0 {
                ContentUnavailableView(L("回忆助手"), systemImage: "heart.text.square",
                    description: Text(L("记录第一次约会后，这里会显示每月的回忆。")))
            } else {
                List {
                    Section {
                        Text(recap.summary { months, repeated in
                            LF("有约会记录的月份共 {0} 个，其中有 {1} 个月记录了至少两次。", String(months), String(repeated))
                        }).font(.headline)
                        LabeledContent(L("约会总次数"), value: String(recap.count))
                        LabeledContent(L("有约会的天数"), value: String(recap.days))
                    } footer: { Text(L("只在本机统计约会日期。不会读取日记正文。")) }
                    Section(L("最近有约会的月份")) {
                        ForEach(recap.months.keys.sorted(by: >).prefix(12), id: \.self) { month in
                            LabeledContent(month.formatted(.dateTime.year().month(.wide).locale(AppCopy.current.locale)),
                                           value: String(recap.months[month] ?? 0))
                        }
                    }
                }
            }
        }
        .navigationTitle(L("回忆助手"))
    }
}

private struct IdeaForm: View {
    let access: PartnerAI.Access
    // The sign-in preview has no diary in its environment.
    @Environment(DiaryStore.self) private var store: DiaryStore?
    @EnvironmentObject private var account: PartnerAccount
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var options: PartnerAI.Options
    @State private var result: PartnerAI.Result?
    @State private var issue: String?
    @State private var round = 0
    @State private var job: Task<Void, Never>?
    @State private var draft: Plan?

    @State private var copied: Int?
    @State private var localSelected = false

    init(kind: PartnerAI.Kind, access: PartnerAI.Access) {
        self.access = access
        _options = State(initialValue: .init(kind))
    }

    private var canDraft: Bool {
        access.canUseDiary && options.kind != .note && store != nil && store?.snapshot.archivedAt == nil
    }

    private var topicTitle: String {
        switch options.kind {
        case .date: L("活动偏好")
        case .place: L("打卡类别")
        case .note: L("文案风格")
        }
    }

    private var timeRange: String {
        let end = options.when.addingTimeInterval(TimeInterval(options.duration * 60))
        let finish = Calendar.current.isDate(options.when, inSameDayAs: end)
            ? end.formatted(.dateTime.hour().minute().locale(AppCopy.current.locale)) : end.diaryStamp
        return options.when.diaryStamp + " – " + finish
    }

    var body: some View {
        ScrollViewReader { reader in
            form.onChange(of: result) { _, value in
                guard value != nil else { return }
                withAnimation(reduceMotion ? nil : .smooth(duration: 0.22)) {
                    reader.scrollTo("partner.ideas.actions", anchor: .top)
                }
            }
        }
        .navigationTitle(options.kind.title)
        .navigationBarTitleDisplayMode(.inline)
        .onChange(of: options) { reset() }
        .onChange(of: account.session) { reset() }
        .onChange(of: store.map { ObjectIdentifier($0) }) { reset() }
        .onDisappear { job?.cancel(); job = nil }
        .sheet(item: $draft) { plan in
            if canDraft { PlanEditor(suggestion: plan) }
        }
    }

    private var form: some View {
        Form {
            Section {
                Picker(topicTitle, selection: $options.topic) {
                    ForEach(options.kind.topics, id: \.self) { topic in Text(topic.label).tag(topic) }
                }
                if options.kind == .note {
                    Picker(L("文案语言"), selection: $options.language) {
                        ForEach(SupportedLocale.allCases) { language in Text(language.label).tag(language) }
                    }
                } else {
                    Picker(L("约会城市"), selection: $options.city) {
                        ForEach(PartnerAI.City.allCases, id: \.self) { city in Text(city.label).tag(city) }
                    }
                    Picker(L("两人预算"), selection: $options.budget) {
                        ForEach(PartnerAI.Budget.allCases, id: \.self) { budget in Text(budget.label).tag(budget) }
                    }
                    DatePicker(L("开始时间"), selection: $options.when, in: Date()...)
                    Picker(L("可用时间"), selection: $options.duration) {
                        Text(L("1 小时")).tag(60)
                        Text(L("2 小时")).tag(120)
                        Text(L("3 小时")).tag(180)
                    }
                }
            } footer: {
                if options.kind == .place { Text(L("只提供选店或拍照思路。出发前请向商家或场馆核实地点、价格和开放时间。")) }
            }

            Section {
                if job != nil {
                    ProgressView(L("正在整理灵感…"))
                    Button(L("使用本机模拟")) {
                        job?.cancel()
                        job = nil
                        generate(local: true)
                    }
                } else {
                    Button { generate(local: access.localOnly || issue != nil || localSelected) } label: {
                        Label(result == nil ? L("生成灵感") : L("换一组灵感"),
                              systemImage: "sparkles").frame(maxWidth: .infinity)
                    }.buttonStyle(.glassProminent).controlSize(.large)
                    if let issue {
                        Text(issue).foregroundStyle(.secondary)
                        if !access.localOnly { Button(L("重试生成")) { generate(local: false) } }
                    }
                }
            } footer: {
                if result == nil && issue == nil && job == nil { Text(L("选好条件后，点一下生成灵感。")) }
            }
            .id("partner.ideas.actions")

            if let result {
                ForEach(result.indices, id: \.self) { index in
                    Section {
                        if options.kind != .note {
                            Text(options.title).font(.headline)
                            Text(timeRange).font(.subheadline).foregroundStyle(.secondary)
                        }
                        Text(options.render(index)).lineSpacing(4).textSelection(.enabled)
                        if options.kind == .note {
                            Button {
                                UIPasteboard.general.setItems([["public.utf8-plain-text": options.render(index)]],
                                                              options: [.localOnly: true])
                                copied = index
                            } label: {
                                Label(L(copied == index ? "已复制" : "复制"),
                                      systemImage: copied == index ? "checkmark" : "doc.on.doc")
                            }
                        } else if canDraft {
                            Button { draft = options.draft(index) } label: {
                                Label(L("加入计划"), systemImage: "calendar.badge.plus")
                            }
                        }
                    } header: {
                        Text(result.mock ? L("模拟建议") : L("在线建议"))
                    } footer: {
                        if canDraft { Text(L("可先编辑，点保存后才会加入计划并按原设置同步。")) }
                    }
                }
            }
        }
    }

    private func reset() {
        job?.cancel()
        job = nil
        issue = nil
        result = nil
        round = 0
        copied = nil
        draft = nil
    }

    private func show(_ response: PartnerAI.Result, issue: String? = nil) {
        withAnimation(reduceMotion ? nil : .smooth(duration: 0.25)) {
            job = nil
            self.issue = issue
            copied = nil
            result = response
            round = (round + 1) % 3
        }
    }

    private func generate(local: Bool) {
        guard job == nil else { return }
        if options.kind != .note && options.when <= Date() {
            result = nil
            issue = L("请选择未来的时间。")
            return
        }
        localSelected = local
        if local || access.localOnly {
            show(options.offline(round: round), issue: result == nil ? nil : issue)
            return
        }
        issue = nil
        let input = options, session = account.session, attempt = round
        job = Task { @MainActor in
            do {
                let response = try await PartnerAI.online(input, round: attempt, token: session?.token)
                guard !Task.isCancelled, options == input, session == account.session else { return }
                show(response)
            } catch {
                guard !Task.isCancelled, options == input, session == account.session else { return }
                // No second HTTP attempt after a timeout, policy denial or rate limit.
                show(input.offline(round: attempt), issue: ((error as? PartnerAI.Problem) ?? .unavailable).message)
            }
        }
    }
}
