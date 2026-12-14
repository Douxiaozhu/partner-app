import SwiftUI

actor ECBQuotes {
    static let shared = ECBQuotes()
    private var cache: [String: FXQuote] = [:]

    func quote(from: String, to: String, day: String) async throws -> FXQuote {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(secondsFromGMT: 0) ?? .current
        let fields = day.split(separator: "-").compactMap { Int($0) }
        guard FXMath.isDay(day), fields.count == 3,
              let when = calendar.date(from: DateComponents(year: fields[0], month: fields[1], day: fields[2])) else {
            throw DiaryError.invalid(L("无法生成汇率查询。"))
        }
        let key = "\(from)/\(to)/\(day)"
        if let result = cache[key], !FXMath.isProvisional(result) { return result }
        guard from != to, DiaryMoney.codes.contains(from), DiaryMoney.codes.contains(to),
              let beginning = calendar.date(byAdding: .day, value: -14, to: when) else {
            throw DiaryError.invalid(L("这种货币没有可用的历史参考汇率。"))
        }
        let earliest = FXMath.day(beginning, calendar: calendar)
        let published = try? await publishedQuote(from: from, to: to, day: day, earliest: earliest)
        if let published, !FXMath.isProvisional(published) { return remember(published, key: key) }
        // A proxy can still have yesterday's fixing when the ECB has published today's.
        do {
            let direct = try await portalQuote(from: from, to: to, day: day, earliest: earliest)
            if let published, published.observed > direct.observed { return remember(published, key: key) }
            return remember(direct, key: key)
        } catch {
            if let published { return remember(published, key: key) }
            throw error
        }
    }

    private func portalQuote(from: String, to: String, day: String, earliest: String) async throws -> FXQuote {
        let currencies = [from, to].filter { $0 != "EUR" }.sorted().joined(separator: "+")
        var parts = URLComponents()
        parts.scheme = "https"
        parts.host = "data-api.ecb.europa.eu"
        parts.path = "/service/data/EXR/D.\(currencies).EUR.SP00.A"
        parts.queryItems = [URLQueryItem(name: "startPeriod", value: earliest),
                            URLQueryItem(name: "endPeriod", value: day),
                            URLQueryItem(name: "format", value: "csvdata")]
        guard let url = parts.url else { throw DiaryError.invalid(L("无法生成汇率查询。")) }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 12)
        request.setValue("text/csv", forHTTPHeaderField: "Accept")
        let (bytes, response) = try await URLSession.shared.data(for: request)
        guard let status = (response as? HTTPURLResponse)?.statusCode, (200...299).contains(status), bytes.count <= 512_000,
              let csv = String(data: bytes, encoding: .utf8),
              let quote = FXMath.extract(csv, from: from, to: to, request: day, earliest: earliest) else {
            throw DiaryError.invalid(L("没有找到该日或之前 14 天内的欧洲央行参考汇率。"))
        }
        return quote
    }

    private func remember(_ quote: FXQuote, key: String) -> FXQuote {
        if let existing = cache[key], existing.observed >= quote.observed { return existing }
        if cache.count >= 192 { cache.removeAll(keepingCapacity: true) }
        cache[key] = quote
        return quote
    }

    private func publishedQuote(from: String, to: String, day: String, earliest: String) async throws -> FXQuote {
        var parts = URLComponents()
        parts.scheme = "https"
        parts.host = "api.frankfurter.dev"
        parts.path = "/v2/rate/\(from)/\(to)"
        parts.queryItems = [.init(name: "date", value: day), .init(name: "providers", value: "ecb")]
        guard let url = parts.url else { throw URLError(.badURL) }
        struct Response: Decodable { let date: String; let base: String; let quote: String; let rate: Decimal }
        let request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 10)
        let (bytes, response) = try await URLSession.shared.data(for: request)
        guard let status = (response as? HTTPURLResponse)?.statusCode, (200...299).contains(status), bytes.count <= 32_000 else {
            throw URLError(.badServerResponse)
        }
        let dto = try JSONDecoder().decode(Response.self, from: bytes)
        let result = FXQuote(from: dto.base, to: dto.quote, requested: day, observed: dto.date, rate: dto.rate)
        guard result.valid, dto.base == from, dto.quote == to, dto.date >= earliest else { throw URLError(.cannotParseResponse) }
        return result
    }
}

@MainActor
extension DiaryStore {
    func updateRates(_ lines:[SpendingLine],base:String,currentBase:()->String) async -> Int {
        guard base==currentBase() else {return lines.count}
        let calendar = DiaryCalendar.calendar
        let now = Date.now
        var pending: [(line: SpendingLine, rate: FXQuote)] = []
        var rates: [String: FXQuote] = [:]
        var failed = Set<String>()
        var unavailable = 0
        for line in lines.prefix(80) {
            let e = line.expense
            let day = e.rateDay(calendar: calendar)
            guard FXMath.needsLookup(e.exchange, currency: e.currency, base: base,
                                     day: day, now: now, calendar: calendar) else { continue }
            let key = "\(e.currency)/\(day)"
            if let rate = rates[key] { pending.append((line, rate)); continue }
            if failed.contains(key) { unavailable += 1; continue }
            do {
                let rate = try await ECBQuotes.shared.quote(from: e.currency, to: base, day: day)
                rates[key] = rate
                pending.append((line, rate))
            } catch { failed.insert(key); unavailable += 1 }
        }
        if pending.isEmpty { return unavailable }
        do {
            try edit { snapshot in
                guard currentBase()==base else {return}
                for item in pending {
                    let expense = item.line.expense
                    if item.line.legacy {
                        if let i = snapshot.dates.firstIndex(where: { $0.id == expense.id }),
                           snapshot.dates[i].currency == expense.currency,
                           snapshot.dates[i].when == expense.date,
                           snapshot.dates[i].cost != nil,
                           (snapshot.dates[i].legacyExpenseDay ?? FXMath.day(snapshot.dates[i].when, calendar: calendar)) == item.rate.requested,
                           Self.canReplaceRate(snapshot.dates[i].legacyExchange, with: item.rate) {
                            snapshot.dates[i].legacyExchange = item.rate
                            snapshot.dates[i].legacyExpenseDay = item.rate.requested
                        }
                    } else if let i = snapshot.expenses.firstIndex(where: { $0.id == expense.id }),
                              snapshot.expenses[i].currency == expense.currency,
                              snapshot.expenses[i].date == expense.date,
                              snapshot.expenses[i].rateDay(calendar: calendar) == item.rate.requested,
                              Self.canReplaceRate(snapshot.expenses[i].exchange, with: item.rate) {
                        snapshot.expenses[i].exchange = item.rate
                        snapshot.expenses[i].fxDay = item.rate.requested
                    }
                }
            }
        } catch { report(error); return unavailable + pending.count }
        return unavailable
    }

    private static func canReplaceRate(_ previous: FXQuote?, with quote: FXQuote) -> Bool {
        guard let previous, previous.matches(currency: quote.from, base: quote.to, day: quote.requested) else { return true }
        return quote.observed > previous.observed
    }

    func autoPrice(_ id:UUID,legacy:Bool=false,preferences:DiaryStore) {
        let base=preferences.snapshot.profile.reportingCurrency
        guard preferences.snapshot.profile.usesAutomaticRates,
              let line=snapshot.spending().first(where:{$0.expense.id==id && $0.legacy==legacy}),
              line.expense.currency != base else {return}
        Task { @MainActor in _=await updateRates([line],base:base,currentBase:{preferences.snapshot.profile.reportingCurrency}) }
    }
}

struct CurrencyMenu: View {
    @Binding var code: String
    var body: some View {
        Picker(L("币种"), selection: $code) {
            ForEach(DiaryMoney.codes + (DiaryMoney.codes.contains(code) ? [] : [code]), id: \.self) { value in
                Text(currencyLabel(value)).tag(value)
            }
        }
    }

    private func currencyLabel(_ code: String) -> String {
        let name = AppCopy.current.locale.localizedString(forCurrencyCode: code)
        return name.map { "\(code) · \($0)" } ?? code
    }
}

struct MoneyPreferences: View {
    @Environment(DiaryWorkspace.self) private var workspace
    private var store:DiaryStore {workspace.original}

    var body: some View {
        Form {
            Section {
                CurrencyMenu(code: Binding(get: { store.snapshot.profile.reportingCurrency }, set: { value in
                    do { try store.edit { $0.profile.mainCurrency = value } }
                    catch { store.report(error) }
                }))
                Toggle(L("自动获取历史汇率"), isOn: Binding(get: { store.snapshot.profile.usesAutomaticRates }, set: { value in
                    do { try store.edit { $0.profile.automaticRates = value } }
                    catch { store.report(error) }
                }))
            } header: { Text(L("主币与汇率")) } footer: {
                Text(L("新增外币支出时，仅查询币种和日期，不发送金额、地点或记录内容。可关闭自动查询。非发布日使用最近的已发布参考价，和发卡行实际结算可能不同。"))
            }
        }.navigationTitle(L("主币与汇率")).navigationBarTitleDisplayMode(.inline)
    }
}

