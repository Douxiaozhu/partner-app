import Foundation

@main struct CycleChecks {
    static func main() throws {
        let now = CycleDay.local(Date(timeIntervalSince1970: 1_709_164_800), zone: CycleDay.calendar.timeZone)
        let components = CycleDay.calendar.dateComponents([.month,.day], from: CycleDay.date(now))
        precondition(components.month == 2 && components.day == 29)
        precondition(CycleDay.shift(now,1) == now + 1)
        let utc = Date(timeIntervalSince1970: 1_709_164_800 - 60)
        precondition(CycleDay.local(utc,zone: TimeZone(identifier:"Asia/Shanghai")!) == now)
        precondition(CycleDay.local(utc,zone: TimeZone(identifier:"America/Los_Angeles")!) == now-1)
        var log = CycleLog()
        precondition(log.estimate([], today: now) == .few)
        log.toggle(now + 1, today: now)
        precondition(log.entries.isEmpty)
        let info = CycleLog.Entry(flow: 5, symptoms: 513, test: 1)
        log.set(info,on:now-45,today:now)
        precondition(log.history(through:now).isEmpty && log.entry(now-45).extra)
        log.set(.init(flow:3,symptoms:513,test:1),on:now,today:now)
        log.toggle(now,today:now)
        precondition(log.entry(now) == .init(flow:0,symptoms:513,test:1))
        for offset in [-57,-56,-54,-29,0] { log.toggle(now + offset,today:now) }
        let history = log.history(through:now)
        precondition(history.count == 3 && history[0].count == 3)
        let prediction = log.estimate(history,today:now)
        precondition(prediction == .range(now+27,now+31,29))
        precondition(prediction.contains(now+27) && !prediction.contains(now+32))
        precondition(log.estimate(history,today:now+32) == .expired)
        precondition(log.history(through:now+31).count == 3 && !log.entry(now+27).period)
        for bit in [1,2,4] {
            var copy = log
            copy.factors = bit
            precondition(copy.estimate(history,today:now) == .paused)
        }
        for step in [1,2] {
            var copy = log
            copy.stage = step
            precondition(copy.estimate(history,today:now) == .paused)
        }
        var off = log
        off.predict = false
        precondition(off.estimate(history,today:now) == .paused)
        var changed = log
        changed.toggle(now-12,today:now)
        precondition(changed.estimate(changed.history(through:now),today:now) == .uneven)
        precondition(changed != log && log.history(through:now) == history)
        // Gaps are newest first. The seventh interval must never affect the estimate.
        func projected(_ gaps: [Int], length: Int = 1) -> CycleLog.Estimate {
            var data = CycleLog()
            var start = now
            for i in 0..<length { data.toggle(start+i, today:now+length-1) }
            for gap in gaps { start -= gap; data.toggle(start, today:now+length-1) }
            return data.estimate(data.history(through:now+length-1),today:now+length-1)
        }
        precondition(projected([28]) == .few)
        precondition(projected([14,14]) == .uneven && projected([61,61]) == .uneven)
        precondition(projected([24,35]) == .uneven)
        precondition(projected([15,15]) == .range(now+13,now+17,15))
        precondition(projected([60,60]) == .range(now+58,now+62,60))
        precondition(projected([27,28],length:27) == .uneven)
        precondition(projected([28,28,28,28,28,28,75]) == .range(now+26,now+30,28))
        precondition(log.entry(now-55) == CycleLog.Entry())
        // 1,000 different histories with known central values and asymmetric bounds.
        for n in 0..<1000 {
            let middle = 21+n%33
            let a = n/33%6, b = n/198%6
            let gaps = [middle+a, middle-b, middle, middle, middle-1, middle+1]
            let expected = CycleLog.Estimate.range(now+middle-max(2,b), now+middle+max(2,a), middle)
            precondition(projected(gaps) == expected)
        }
        var sample = CycleLog()
        for gap in [0,30,58,85] { sample.toggle(now-gap,today:now) }
        let dates = sample.history(through:now)
        let w = sample.window(dates,today:now)!
        precondition(w.first == now+10 && w.reference == now+15 && w.spread == 3 && w.difference == 2)
        precondition(w.contains(w.first) && w.contains(w.reference) && !w.contains(w.reference+1))
        precondition(sample.window(Array(dates.suffix(3)),today:now) == nil)
        precondition(sample.window(dates,today:now+31) == nil)
        sample.factors=1
        precondition(sample.window(dates,today:now) == nil)
        sample.factors=0
        sample.set(.init(test:2),on:now+2,today:now+2)
        precondition(sample.estimate(dates,today:now+2) == .paused && sample.window(dates,today:now+2) == nil)
        print("PASS calendar range, short history, expiry, factors and current positive test")
        let fm=FileManager.default
        let root = fm.temporaryDirectory.appendingPathComponent(UUID().uuidString,isDirectory:true)
        try fm.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: root) }
        let own = try CycleFile(root:root,owner:"case_one")
        let other = try CycleFile(root:root,owner:"case_one2")
        let device = try CycleFile(root:root,owner:nil)
        precondition((try? CycleFile(root:root,owner:"../case_one")) == nil)
        try own.replace(log,previous:CycleLog())
        try other.replace(off,previous:CycleLog())
        try device.replace(changed,previous:CycleLog())
        precondition((try? own.load()) == log && (try? other.load()) == off && (try? device.load()) == changed)
        precondition((try? own.replace(off,previous:CycleLog())) == nil)
        let cleanup = try AccountLocalFiles(support:root,owner:"case_one")
        precondition(cleanup.removePairedData() && (try? own.load()) == CycleLog())
        precondition((try? other.load()) == off && (try? device.load()) == changed)
        try device.replace(CycleLog(),previous:changed)
        precondition((try? device.load()) == CycleLog())
        let damaged = other.directory.appendingPathComponent("log.json")
        try Data("{}".utf8).write(to: damaged)
        precondition((try? other.load()) == nil && (try? other.replace(log,previous:CycleLog())) == nil)
        precondition((try? Data(contentsOf:damaged)) == Data("{}".utf8))
        print("PASS: cycle log, civil dates, 1000 forecasts, pause, editing, isolated writes, damage and deletion")
    }
}
