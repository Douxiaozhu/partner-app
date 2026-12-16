import Foundation

@main
struct DomainSmoke {
    static func main() throws {
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = try unwrap(TimeZone(secondsFromGMT: 0))
        utc.firstWeekday = 2
        utc.minimumDaysInFirstWeek = 4

        func day(_ y: Int, _ m: Int, _ d: Int, _ h: Int = 12) throws -> Date {
            try unwrap(utc.date(from: DateComponents(year: y, month: m, day: d, hour: h)))
        }

        let feb29 = try day(2024, 2, 29)
        let march1 = try day(2024, 3, 1)
        try check(DiaryCalendar.days(from: feb29, to: march1, calendar: utc) == 1, "leap day counts")
        try check(DiaryCalendar.days(from: march1, to: feb29, calendar: utc) == 0, "future start does not go negative")
        try check(DiaryCalendar.days(from: feb29, to: feb29, calendar: utc) == 0, "same day is zero")
        try check(DiaryCalendar.togetherDays(from: feb29, to: feb29, calendar: utc) == 1, "relationship starts at one")
        try check(DiaryCalendar.togetherDays(from: feb29, to: march1, calendar: utc) == 2, "both leap-day dates count")
        try check(DiaryCalendar.togetherDays(from: march1, to: feb29, calendar: utc) == 0, "future relationship remains zero")
        try check(DiaryCalendar.togetherDays(from: try day(2023, 12, 31), to: try day(2024, 1, 1), calendar: utc) == 2,
                  "both sides of the year boundary count")
        let month = try DiaryCalendar.togetherDuration(from: day(2024, 1, 1), to: day(2024, 1, 31), calendar: utc)
        try check(month.year == 0 && month.month == 1 && month.day == 0, "calendar breakdown includes the last day")
        let nextYear = try DiaryCalendar.next(feb29, yearly: true, from: day(2025, 1, 1), calendar: utc)
        try check(nextYear == utc.startOfDay(for: day(2025, 2, 28)), "leap anniversary clamped")
        try check(DiaryCalendar.nextRelationshipAnniversary(feb29, from: feb29, calendar: utc) == nextYear,
                  "relationship anniversary excludes original start day and carries the leap-day clamp")
        try check(DiaryCalendar.nextRelationshipAnniversary(feb29, from: try day(2025, 2, 28, 23), calendar: utc) == nextYear,
                  "anniversary remains visible until local midnight on the actual anniversary")
        try check(DiaryCalendar.next(feb29, yearly: false, from: march1, calendar: utc) == nil, "expired single anniversary")
        let afterMidnight = utc.startOfDay(for: march1).addingTimeInterval(30 * 60)
        let beforeMidnight = afterMidnight.addingTimeInterval(-40 * 60)
        let acrossMidnight = PlanCountdown(from: beforeMidnight, to: afterMidnight)
        try check(acrossMidnight?.days == 0 && acrossMidnight?.hours == 0 && acrossMidnight?.minutes == 40,
                  "23:50 to the next day's 00:30 is 40 minutes, not a whole day")
        try check(PlanCountdown(from: beforeMidnight, to: beforeMidnight.addingTimeInterval(86_399))?.days == 0 &&
                  PlanCountdown(from: beforeMidnight, to: beforeMidnight.addingTimeInterval(86_400))?.days == 1,
                  "countdown uses the actual 24-hour boundary, not rounded display minutes")
        try check(PlanCountdown(from: afterMidnight, to: beforeMidnight) == nil &&
                  PlanCountdown(from: beforeMidnight, to: beforeMidnight.addingTimeInterval(1))?.minutes == 1,
                  "expired plans have no countdown, but positive partial minutes remain visible")
        var daylight = utc
        daylight.timeZone = try unwrap(TimeZone(identifier: "America/Los_Angeles"))
        let dstStart = try unwrap(daylight.date(from: DateComponents(year: 2026, month: 3, day: 7, hour: 23)))
        let dstEnd = try unwrap(daylight.date(from: DateComponents(year: 2026, month: 3, day: 9, hour: 1)))
        try check(DiaryCalendar.days(from: dstStart, to: dstEnd, calendar: daylight) == 2, "DST uses calendar dates")

        try check(DiaryCalendar.togetherDays(from: dstStart, to: dstEnd, calendar: daylight) == 3,
                  "three civil dates count across a short DST day")
        var anchored = Profile()
        anchored.setRelationshipStart(feb29, calendar: utc)
        try check(anchored.startLocalDate == "2024-02-29", "saving creates the existing synchronized calendar date")
        var asia = utc
        asia.timeZone = try unwrap(TimeZone(identifier: "Asia/Tokyo"))
        anchored.start = try day(2024, 2, 29, 23)
        try check(asia.component(.day, from: anchored.start!) == 1 &&
                  asia.component(.day, from: anchored.relationshipStart(calendar: asia)!) == 29,
                  "the saved civil date overrides a timestamp that shifts across time zones")
        anchored.startLocalDate = "2023-02-29"
        try check(anchored.relationshipStart(calendar: asia) == anchored.start, "invalid anchors fall back without migrating")
        anchored.setRelationshipStart(nil, calendar: utc)
        try check(anchored.startLocalDate == nil && anchored.relationshipStart(calendar: utc) == nil, "clearing start removes both fields")

        var diary = Snapshot()
        diary.profile.start = feb29
        let cafe = try diary.resolve(name: "  Café  ", city: "上海")
        let same = try diary.resolve(name: "CAFE", city: " 上海 ")
        try check(cafe == same, "normalize case, accents and whitespace")
        let other = try diary.resolve(name: " Café ", city: "深圳")
        try check(cafe != other, "same name in distinct cities")
        try expectFailure("reject ambiguous name without city") { _ = try diary.resolve(name: "cafe", city: "") }

        let photo = UUID()
        let laterPhoto = UUID()
        let visit = DateEntry(title: "午饭", when: feb29, place: cafe, kind: "吃饭", cost: 28.5, photos: [photo], photoAdded: [photo: march1])
        let again = try DateEntry(title: "电影", when: day(2024, 2, 29, 20), place: cafe, photos: [laterPhoto], photoAdded: [laterPhoto: feb29])
        let trip = DateEntry(title: "逛街", when: march1, place: other)
        diary.put(visit, in: \.dates)
        diary.put(again, in: \.dates)
        diary.put(trip, in: \.dates)
        let wish = Wishlist(place: other, done: true, dateLink: trip.id)
        diary.put(wish, in: \.wishes)
        try check(diary.recentDatePhotos == [photo, laterPhoto], "recent photos use date added")
        try check(diary.visits(cafe).map(\.id) == [again.id, visit.id], "same day visits stay independent")
        try check(diary.visits(cafe).first?.id == again.id && diary.visits(cafe).last?.id == visit.id, "first and last visits")
        try check(DiaryCalendar.count(diary.dates, component: .month, now: feb29, calendar: utc) == 2, "monthly totals")
        let buckets = DiaryCalendar.counts(diary.dates, months: 3, ending: march1, calendar: utc)
        try check(buckets.map(\.count) == [0, 2, 1], "zero months retained")
        try check(DiaryCalendar.average(diary.dates, now: march1, calendar: utc) == 1.5, "monthly average uses elapsed month span")

        let scheduled = Plan(title: "下次约会", when: march1, place: other, details: "记得带照片")
        diary.put(scheduled, in: \.plans)
        try check(diary.upcomingPlans(now: feb29).map(\.id) == [scheduled.id], "next plan found")
        let conversion = DateEntry(title: scheduled.title, when: scheduled.when, place: other)
        try diary.convert(scheduled.id, to: conversion)
        try expectFailure("only one conversion per plan") { try diary.convert(scheduled.id, to: DateEntry(title: "重复", place: other)) }
        try check(diary.plans.first?.dateLink == conversion.id && diary.plans.first?.state == .completed, "conversion links and completes")
        try check(diary.upcomingPlans(now: feb29).isEmpty, "completed plan excluded")
        try diary.mergePlace(other, into: cafe)
        try check(diary.visits(cafe).count == 4 && diary.places.count == 1, "merge keeps all visits")
        try check(diary.wishes.first?.place == cafe && diary.plans.first?.place == cafe, "merge rewrites references")

        diary.removeDate(conversion.id)
        diary.removeDate(trip.id)
        try check(diary.plans.first?.dateLink == nil && diary.wishes.first?.dateLink == nil, "delete clears related links")
        try check(diary.plans.first?.state == .completed && diary.wishes.first?.done == true, "delete preserves completion states")

        let goal = Goal(title: "一起旅行", state: .doing, tasks: [Subtask(title: "制定行程", done: true), Subtask(title: "收拾行李")])
        diary.put(goal, in: \.goals)
        try check(goal.progress == 0.5, "goal reflects its subtasks")
        let special = SpecialDay(title: "生日", date: feb29, remind: true)
        diary.put(special, in: \.special)
        let capsule = Journal(title: "给未来", when: feb29, body: "未来见。", unlock: march1)
        diary.put(capsule, in: \.journals)
        try diary.validate()

        let backup = Backup(snapshot: diary, media: [photo.uuidString: Data([1, 2, 3]), laterPhoto.uuidString: Data([4, 5, 6])])
        try backup.verifyStructure()
        let encoded = try JSONEncoder().encode(backup)
        let decoded = try JSONDecoder().decode(Backup.self, from: encoded)
        try decoded.verifyStructure()
        try check(decoded.media == backup.media, "backup preserves attachment bytes")
        try check(decoded.snapshot.dates.contains(visit) && decoded.snapshot.goals == [goal] &&
                  decoded.snapshot.special == [special] && decoded.snapshot.journals == [capsule], "backup preserves records and identifiers")

        var incomplete = decoded
        incomplete.media.removeAll()
        try expectFailure("reject missing attachment") { try incomplete.verifyStructure() }
        var unsupported = decoded
        unsupported.version += 1
        try expectFailure("reject unsupported backup") { try unsupported.verifyStructure() }
        var invalid = diary
        invalid.dates[0].place = UUID()
        try expectFailure("reject orphaned place link") { try invalid.validate() }
        invalid = diary
        invalid.places.append(invalid.places[0])
        try expectFailure("reject duplicate record") { try invalid.validate() }
        invalid = diary
        invalid.places[0].latitude = 45
        try expectFailure("reject partial coordinates") { try invalid.validate() }

        let exportCalendar = CalendarDraft(title: "  下午约会  ", start: feb29, place: diary.place(cafe))
        try check(exportCalendar.title == "下午约会", "calendar title stripped of surrounding whitespace")
        try check(exportCalendar.start == feb29 && exportCalendar.end.timeIntervalSince(feb29) == 3600, "calendar proposes a one-hour event")
        try check(exportCalendar.location == "Café · 上海", "calendar prefers the saved place and city")
        let blankCalendar = CalendarDraft(title: " ", start: march1, place: nil)
        try check(blankCalendar.title == "约会" && blankCalendar.location == nil, "calendar works for plans without a place")
        let empty = LoveCardStats(snapshot: Snapshot(), asOf: march1, calendar: utc)
        try check(empty.daysTogether == nil && empty.dateCount == 0 && empty.visitedCount == 0 && empty.goalsCount == 0,
                  "empty card shows no invented countdown or counts")
        var withGoal = diary
        withGoal.put(Goal(title: "周末出游", state: .done, completedAt: march1), in: \.goals)
        let stats = LoveCardStats(snapshot: withGoal, asOf: march1, calendar: utc)
        try check(stats.daysTogether == 2 && stats.asOf == march1, "card computes inclusive days at the export date")
        try check(stats.dateCount == 2 && stats.visitedCount == 1 && stats.goalsCount == 1, "card counts real visits, distinct places, completed goals")
        func luminance(_ hex: UInt32) -> Double {
            let channels = [16, 8, 0].map { shift -> Double in
                let value = Double((hex >> shift) & 255) / 255
                return value <= 0.04045 ? value / 12.92 : pow((value + 0.055) / 1.055, 2.4)
            }
            return channels[0] * 0.2126 + channels[1] * 0.7152 + channels[2] * 0.0722
        }
        try check(ThemePalette.all.count == 10 && Set(ThemePalette.all.map(\.cardEnd)).count == 10 &&
                  ThemePalette.all.allSatisfy { palette in
                      [palette.cardStart, palette.cardEnd].allSatisfy { endpoint in
                          let a = luminance(endpoint) + 0.05, b = luminance(palette.cardInk) + 0.05
                          return max(a, b) / min(a, b) >= 4.5
                      }
                  }, "all ten card gradients have distinct palettes and readable text contrast")
        
        try check(LoveCardDesign.width == 1200 && LoveCardDesign.height == 930,
                  "card export matches Android 1200 × 930 dimensions")
        // Expected colors calculated using Android 2.0's float/Math.round painter.
        let androidGradients: [(UInt32, UInt32)] = [
            (0xFBF4F7, 0xEDCBD8), (0xF7F5FA, 0xD9CEE7), (0xFBF5F3, 0xECD1C8),
            (0xF2F6F9, 0xC3D7E4), (0xF3F7F5, 0xC6D9D2), (0xFAF3F5, 0xE6C8D0),
            (0xF4F5F9, 0xCCD1E5), (0xF8F5F4, 0xDED2CB), (0xF2F7F7, 0xC3D8DA), (0xF5F6F7, 0xD0D3D8)
        ]
        for (palette, expected) in zip(ThemePalette.all, androidGradients) {
            let start = LoveCardDesign.tint(palette.hex, whitePercent: 94)
            let end = LoveCardDesign.tint(palette.hex, whitePercent: 72)
            try check(start == expected.0 && end == expected.1 &&
                      min(luminance(start), luminance(end)) + 0.05 >= 4.5 * (luminance(0x17131B) + 0.05),
                      "Android gradient colors and contrast for \(palette.id)")
        }

        let english = Locale(identifier: "en_US")
        let german = Locale(identifier: "de_DE")
        try check(SpendingMath.parse(" 25.90 ", locale: english) == 25.90, "dot amount parsed as Decimal")
        try check(SpendingMath.parse("12,50", locale: german) == 12.50, "local decimal separator")
        try check(SpendingMath.parse("12,50", locale: german, appLocale: english) == 12.50 &&
                  SpendingMath.parse("12.50", locale: german, appLocale: english) == 12.50 &&
                  SpendingMath.parse("12,50", locale: english, appLocale: german) == 12.50 &&
                  SpendingMath.parse("12,50.25", locale: german, appLocale: english) == nil,
                  "expense amount allows device/app decimal separators independently and not mixed")
        try check(SpendingMath.parse("12USD", locale: english) == nil && SpendingMath.parse("-10") == nil
                  && SpendingMath.parse("0") == nil && SpendingMath.parse("1,234", locale: english) == nil,
                  "reject partial, negative, zero or grouped amount")
        var ledger = diary
        let food = Expense(kind: .date, title: "咖啡", amount: 12.50, currency: visit.currency, date: feb29, dateID: visit.id, category: "餐饮")
        let ticket = Expense(kind: .date, title: "电影票", amount: 22, currency: "JPY", date: feb29, dateID: visit.id, category: "门票")
        let gift = Expense(kind: .gift, title: "礼物", amount: 30, currency: "JPY", date: march1, category: "礼物")
        ledger.put(food, in: \.expenses); ledger.put(ticket, in: \.expenses); ledger.put(gift, in: \.expenses)
        try ledger.validate()
        let lines = ledger.spending(kind: .date, dateID: visit.id)
        try check(lines.count == 3 && lines.filter(\.legacy).count == 1 && ledger.spending(kind: .gift).count == 1,
                  "legacy, date expenses and gift shown correctly")
        let totals = SpendingMath.totals(ledger.spending().map(\.expense))
        let expected = visit.currency == "JPY" ? [ExpenseTotal(currency: "JPY", amount: 93)] :
            [ExpenseTotal(currency: "JPY", amount: 52), ExpenseTotal(currency: visit.currency, amount: 41)]
        try check(Set(totals.map(\.currency)) == Set(expected.map(\.currency)) &&
                  expected.allSatisfy { totals.contains($0) }, "totals grouped by currency with no double count")
        var removed = ledger
        removed.removeDate(visit.id)
        try removed.validate()
        try check(removed.expenses.map(\.id) == [gift.id], "date deletion removes its expenses, not unrelated gifts")
        var corrupted = ledger
        corrupted.expenses[0].dateID = UUID()
        try expectFailure("orphaned expenses cannot restore") { try corrupted.validate() }
        corrupted = ledger
        corrupted.expenses[2].dateID = visit.id
        try expectFailure("gift should not be tied to date") { try corrupted.validate() }

        let late = DiaryTodo(title: "取蛋糕", note: "保持私密", due: march1, notify: true)
        let early = DiaryTodo(title: "预订座位", due: feb29, notify: true)
        let completed = DiaryTodo(title: "买花", due: feb29, notify: true, done: true)
        let untimed = DiaryTodo(title: "选礼物")
        try check(untimed.valid && untimed.calendarDraft() == nil, "undated todo can save and export only as a reminder")
        try check(DiaryTodo.notificationQueue([late, completed, early, untimed], now: feb29.addingTimeInterval(-300), limit: 1).map(\.id) == [early.id],
                  "notification queue excludes completed or undated todos and prioritizes next")
        try check(DiaryTodo.notificationQueue([late, completed, early], now: feb29, limit: 24).map(\.id) == [late.id], "past todos are not scheduled")
        let todoDraft = late.calendarDraft()
        try check(todoDraft?.title == late.title && todoDraft?.start == march1 &&
                  todoDraft?.end.timeIntervalSince(march1) == 1800, "todo calendar copy time and duration")
        corrupted = ledger
        corrupted.todos = [DiaryTodo(title: "missing due", notify: true)]
        try expectFailure("notification without due date rejected") { try corrupted.validate() }
        ledger.todos = [late, early, completed, untimed]
        let v2 = Backup(snapshot: ledger, media: backup.media)
        let reloaded = try JSONDecoder().decode(Backup.self, from: JSONEncoder().encode(v2))
        try reloaded.verifyStructure()
        try check(reloaded.snapshot.expenses == ledger.expenses && reloaded.snapshot.todos == ledger.todos,
                  "backup preserves full expenses and todos")
        let v1 = Backup(version: 1, snapshot: diary, media: backup.media)
        let restoredV1 = try JSONDecoder().decode(Backup.self, from: JSONEncoder().encode(v1))
        try restoredV1.verifyStructure()
        try check(restoredV1.snapshot.expenses.isEmpty && restoredV1.snapshot.todos.isEmpty
                  && restoredV1.snapshot.spending().filter(\.legacy).count == 1,
                  "v1 backups keep the old date expense and default new collections to empty")

        var mapped = Snapshot()
        let branch1 = MapPlaceChoice(name: "咖啡店", city: "上海", address: "上海市南京东路 1 号",
                                     appleID: "APPLE-MAP-A", latitude: 31.2, longitude: 121.49)
        let branch2 = MapPlaceChoice(name: "咖啡店", city: "上海", address: "上海市南京西路 2 号",
                                     appleID: "APPLE-MAP-B", latitude: 31.23, longitude: 121.46)
        let aID = try mapped.resolve(branch1)
        let bID = try mapped.resolve(branch2)
        try check(aID != bID && mapped.places.count == 2, "distinct map branches in one city stay distinct")
        try check(try mapped.resolve(branch1) == aID && mapped.places.count == 2, "selecting the same map result reuses the saved place")
        try expectFailure("typing a same-name branch requires disambiguation") { _ = try mapped.resolve(name: "咖啡店", city: "上海") }
        let newLabel = MapPlaceChoice(name: "咖啡分店", city: "上海", address: "新地址", appleID: "APPLE-MAP-A",
                                      latitude: 31.2, longitude: 121.49)
        try check(try mapped.resolve(newLabel) == aID && mapped.place(aID)?.streetAddress == branch1.address,
                  "same Apple place ID preserves existing diary data")
        let invalidPin = MapPlaceChoice(name: "坏结果", city: "", address: nil, appleID: nil, latitude: 100, longitude: 0)
        try expectFailure("unusable map pin cannot leave a broken location") { _ = try mapped.resolve(invalidPin) }

        let outing = DateEntry(title: "晚饭后看电影", when: march1, place: aID,
                               kind: "看电影", story: "私人故事", highlight: "私人摘记",
                               photos: [], calendarActivity: "  18:00 晚餐；20:00 看电影  ")
        mapped.put(outing, in: \.dates)
        let exported = CalendarDraft(title: outing.title, start: outing.when, place: mapped.place(aID), activity: outing.exportedActivity)
        try check(exported.location == "咖啡店 · 上海市南京东路 1 号" &&
                  exported.latitude == branch1.latitude && exported.longitude == branch1.longitude,
                  "calendar keeps the selected venue address and pin")
        try check(exported.notes == "18:00 晚餐；20:00 看电影", "calendar includes explicit activity text, not story or highlight")
        let oldDate = DateEntry(title: "旧约会", kind: "吃饭", story: "不导出")
        try check(oldDate.calendarActivity == nil && oldDate.exportedActivity == "吃饭", "old date exports the category but not private notes")
        let oldPlan = Plan(title: "约会计划", details: "一直是私人备注")
        let oldPlanDraft = CalendarDraft(title: oldPlan.title, start: oldPlan.when, place: nil, activity: oldPlan.calendarActivity)
        try check(oldPlanDraft.notes == nil && oldPlanDraft.location == nil, "old plan notes do not become public export details")
        let mapBackup = Backup(snapshot: mapped, media: [:])
        let restoredMapBackup = try JSONDecoder().decode(Backup.self, from: JSONEncoder().encode(mapBackup))
        try restoredMapBackup.verifyStructure()
        try check(restoredMapBackup.snapshot.dates.first(where: { $0.id == outing.id })?.calendarActivity == outing.calendarActivity &&
                  restoredMapBackup.snapshot.place(aID)?.streetAddress == branch1.address,
                  "backup retains activity and selected location")
        let oldLedgerBackup = Backup(version: 2, snapshot: ledger, media: backup.media)
        let restoredLedger = try JSONDecoder().decode(Backup.self, from: JSONEncoder().encode(oldLedgerBackup))
        try restoredLedger.verifyStructure()
        try check(restoredLedger.snapshot.expenses == ledger.expenses &&
                  restoredLedger.snapshot.dates.allSatisfy { $0.calendarActivity == nil },
                  "v2 backup opens without new location or activity fields")

        let sunday = try day(2025, 3, 16, 19)
        let weekly = WeeklyPlanSpec(from: sunday, weekday: 1, interval: 1, count: 4, duration: 90)
        let weeklyDates = weekly.occurrences(now: feb29, calendar: utc)
        try check(weeklyDates.count == 4 && utc.component(.hour, from: weeklyDates[3]) == 19, "weekly dates keep chosen time")
        try check(utc.component(.weekday, from: weeklyDates[0]) == 1 &&
                  DiaryCalendar.days(from: weeklyDates[0], to: weeklyDates[3], calendar: utc) == 21,
                  "weekly cadence matches selected weekday")
        let startBeforeDST = try unwrap(daylight.date(from: DateComponents(year: 2026, month: 3, day: 1, hour: 19, minute: 30)))
        let acrossDST = WeeklyPlanSpec(from: startBeforeDST, weekday: 1, interval: 1, count: 3, duration: 30)
        try check(acrossDST.occurrences(now: feb29, calendar: daylight).allSatisfy {
            daylight.component(.hour, from: $0) == 19 && daylight.component(.minute, from: $0) == 30
        }, "scheduled wall time survives daylight saving")
        var batch = Snapshot()
        let ids = try batch.addBatch(spec: weekly, title: "周日约会", place: nil, activity: "吃饭看电影", now: feb29, calendar: utc)
        try check(ids.count == 4 && batch.plans.allSatisfy { $0.exportDuration == 90 && $0.calendarActivity == "吃饭看电影" },
                  "batch writes independent plans with activity and duration")
        let secondBatch = try batch.addBatch(spec: weekly, title: " 周日约会 ", place: nil, activity: "一样", now: feb29, calendar: utc)
        try check(secondBatch.isEmpty, "running the same batch does not duplicate events")
        let marker = CalendarPlanLink(eventID: "test-calendar-id", marker: UUID())
        try check(marker.valid && marker.url?.scheme == "betweenus-plan", "calendar linkage has an app-owned marker")

        let sampleRates = [
            "CURRENCY,TIME_PERIOD,OBS_VALUE,COMMENT",
            "USD,2025-03-14,1.10,\"two, words\"",
            "CNY,2025-03-14,7.7,\"quoted \"\"field\"\"\"",
            "CNY,2025-03-15,7.6,partial",
            "USD,2025-03-17,1.12,future",
            "CNY,2025-03-17,8,future"
        ].joined(separator: "\r\n")
        let rate = try unwrap(FXMath.extract(sampleRates, from: "USD", to: "CNY", request: "2025-03-16", earliest: "2025-03-02"))
        try check(rate.observed == "2025-03-14" && rate.rate == Decimal(7), "FX cross uses both quotes from the same latest eligible date")
        let expenseDay = try day(2025, 3, 16)
        let followingDay = try day(2025, 3, 17, 23)
        let later = try day(2025, 3, 18, 0)
        try check(FXMath.needsLookup(rate, currency: "USD", base: "CNY", day: rate.requested, now: expenseDay, calendar: utc) &&
                  FXMath.needsLookup(rate, currency: "USD", base: "CNY", day: rate.requested, now: followingDay, calendar: utc),
                  "same-day fallback remains eligible for retries today and the next local date")
        var exact = rate; exact.observed = rate.requested
        try check(!FXMath.needsLookup(exact, currency: "USD", base: "CNY", day: rate.requested, now: expenseDay, calendar: utc) &&
                  !FXMath.needsLookup(rate, currency: "USD", base: "CNY", day: rate.requested, now: later, calendar: utc),
                  "exact quote or past retry window settles without excluding valid estimated totals")
        try check(FXMath.needsLookup(nil, currency: "USD", base: "CNY", day: rate.requested, now: later, calendar: utc) &&
                  !FXMath.needsLookup(nil, currency: "CNY", base: "CNY", day: rate.requested, now: later, calendar: utc),
                  "a missing historical foreign quote remains queryable, same currency never queries")
        let eurRate = FXMath.extract(sampleRates, from: "EUR", to: "USD", request: "2025-03-16", earliest: "2025-03-02")
        try check(eurRate?.rate == Decimal(string: "1.10"), "EUR legs use a base of one")
        try check(FXMath.extract(sampleRates, from: "JPY", to: "CNY", request: "2025-03-16", earliest: "2025-03-02") == nil,
                  "absent currency cannot invent a quote")
        let solarDay = try day(2025, 3, 16)
        let foreign = Expense(kind: .gift, title: "测试外币", amount: 10, currency: "USD", date: solarDay, category: "礼物", exchange: rate)
        let domestic = Expense(kind: .gift, title: "测试主币", amount: 20, currency: "CNY", date: solarDay, category: "礼物")
        let unconverted = Expense(kind: .gift, title: "测试未查", amount: 100, currency: "KRW", date: solarDay, category: "礼物")
        let summary = SpendingConversion([foreign, domestic, unconverted].map { SpendingLine(expense: $0, legacy: false) }, base: "CNY", calendar: utc)
        try check(summary.amount == 90 && summary.included == 2 && summary.missing == 1, "only matching historical rates enter the primary-currency total")
        try check(!rate.matches(currency: "USD", base: "JPY", when: solarDay, calendar: utc), "base-currency changes cannot reuse an unrelated rate")
        batch.profile.language = .japanese
        batch.profile.theme = "薄荷绿"
        batch.profile.mainCurrency = "JPY"
        batch.expenses = [foreign]
        let newBackup = Backup(snapshot: batch, media: [:])
        try newBackup.verifyStructure()
        let upgraded = try JSONDecoder().decode(Backup.self, from: JSONEncoder().encode(newBackup))
        try check(upgraded.version == Backup.version && upgraded.snapshot.profile.language == .japanese &&
                  upgraded.snapshot.expenses.first?.exchange == rate, "backup preserves appearance, language, and historical rate")


        var parity = Snapshot()
        let parityCafe = Place(name: "测试咖啡店")
        parity.places = [parityCafe]
        let today = Date(timeIntervalSince1970: 1_796_486_400)
        var finished = DateEntry(title: "测试已结束", when: today.addingTimeInterval(-7200), place: parityCafe.id)
        finished.endsAt = today.addingTimeInterval(-60)
        finished.expenseReminder = true
        var ongoing = DateEntry(title: "测试进行中", when: today.addingTimeInterval(-3600), place: parityCafe.id)
        ongoing.endsAt = today.addingTimeInterval(1800)
        ongoing.expenseReminder = true
        let legacy = DateEntry(title: "旧记录", when: today.addingTimeInterval(-86400), place: parityCafe.id, cost: 20)
        parity.dates = [finished, ongoing, legacy]
        try parity.validate()
        try check(parity.pendingDateExpenses(now: today).map(\.id) == [finished.id], "only ended unpaid dates appear in pending expenses")
        try check(parity.expenseReminderQueue(now: today).map(\.id) == [finished.id, ongoing.id], "expenses reminders use real end times")
        try expectFailure("ongoing dates cannot be marked no expense") {
            var copy = parity; try copy.setNoDateExpense(ongoing.id, noExpense: true, now: today)
        }
        try parity.setNoDateExpense(finished.id, noExpense: true, now: today)
        try check(parity.pendingDateExpenses(now: today).isEmpty &&
                  parity.expenseReminderQueue(now: today).map(\.id) == [ongoing.id], "no expense hides checklist entry and cancels reminder")
        try parity.setNoDateExpense(finished.id, noExpense: false, now: today)
        try check(parity.pendingDateExpenses(now: today).count == 1, "undo restores pending date")
        try parity.setNoDateExpense(finished.id, noExpense: true, now: today)
        parity.put(Expense(kind: .date, title: "晚餐", amount: 23, currency: "CNY", date: today,
                           dateID: finished.id, category: "餐饮"), in: \.expenses)
        parity.put(Expense(kind: .date, title: "电影", amount: 39, currency: "CNY", date: today,
                           dateID: finished.id, category: "电影"), in: \.expenses)
        try parity.validate()
        try check(parity.pendingDateExpenses(now: today).isEmpty && parity.dates.first?.noExpense == nil &&
                  parity.expenses.filter { $0.dateID == finished.id }.reduce(Decimal(0)) { $0 + $1.amount } == 62,
                  "multiple expenses retain their amounts and remove no-expense flag")
        var parityGift = Expense(kind: .gift, title: "测试礼物", amount: 15, currency: "CNY", date: today, category: "礼物")
        let image = UUID()
        parityGift.photos = [image]
        parity.put(parityGift, in: \.expenses)
        try parity.archive(now: today)
        let withGift = Backup(snapshot: parity, media: [image.uuidString: Data([1,2,3])])
        try withGift.verifyStructure()
        let archived = try JSONDecoder().decode(Backup.self, from: JSONEncoder().encode(withGift))
        try check(archived.version == 5 && archived.snapshot.archivedAt == today && archived.snapshot.dates.count == 3,
                  "archive and date history survive v5 backup")
        try check(archived.snapshot.photoIDs == Set([image]) && archived.snapshot.expenses.first { $0.id == parityGift.id }?.photos == [image],
                  "gift photos participate in backup references")
        try check(archived.snapshot.pendingDateExpenses(now: today).isEmpty && archived.snapshot.expenseReminderQueue(now: today).isEmpty,
                  "archived diary has no pending actions or notifications")
        try expectFailure("gift photos cannot be missing") {
            try Backup(snapshot: parity, media: [:]).verifyStructure()
        }
        var before = Backup(snapshot: Snapshot(), media: [:])
        before.version = 4
        let readOld = try JSONDecoder().decode(Backup.self, from: JSONEncoder().encode(before))
        try readOld.verifyStructure()
        try check(readOld.snapshot.archivedAt == nil && readOld.snapshot.dates.isEmpty,
                  "older backup gets unarchived default without new fields")
        try expectFailure("invalid date interval cannot be saved") {
            var invalid = parity
            invalid.dates[0].endsAt = invalid.dates[0].when
            try invalid.validate()
        }

        try testPortableBackups()
        try runFrameworkDomainChecks()
        print("PASS: \(count) core domain checks")
    }

    static var count = 0

    static func check(_ test: @autoclosure () throws -> Bool, _ name: String) throws {
        guard try test() else { throw DiaryError.invalid("FAILED: \(name)") }
        count += 1
        print("PASS: \(name)")
    }

    static func expectFailure(_ name: String, _ work: () throws -> Void) throws {
        do { try work() } catch { try check(true, name); return }
        try check(false, name)
    }

    static func unwrap<T>(_ value: T?) throws -> T {
        guard let value else { throw DiaryError.invalid("Test setup value was nil") }
        return value
    }
}

