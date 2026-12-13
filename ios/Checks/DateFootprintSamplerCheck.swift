import Foundation
@main struct SamplerCheck {
 static func main() {
    var draft=DateFootprintSampler()
    let date=UUID(), first=DateFootprintSampler.Point(lat:38,lon:120,accuracy:10,measured:2000000)
    precondition(!draft.offer(first,dateID:date,monotonicMs:300000,wallMs:2000000))
    precondition(draft.start(dateID:date,monotonicMs:0))
    precondition(!draft.offer(first,dateID:date,monotonicMs:299999,wallMs:2000000))
    precondition(!draft.offer(first,dateID:UUID(),monotonicMs:300000,wallMs:2000000))
    precondition(draft.offer(first,dateID:date,monotonicMs:300000,wallMs:2000000))
    let other=DateFootprintSampler.Point(lat:38.01,lon:120,accuracy:12,measured:2300000)
    precondition(!draft.offer(other,dateID:date,monotonicMs:599999,wallMs:2300000))
    precondition(!draft.offer(other,dateID:date,monotonicMs:600000,wallMs:2330001))
    precondition(draft.offer(other,dateID:date,monotonicMs:2000000,wallMs:2300000))
    precondition(!draft.offer(other,dateID:date,monotonicMs:2000001,wallMs:2300000))
    draft.stop()
    precondition(!draft.offer(.init(lat:38,lon:120,accuracy:12,measured:2600000),dateID:date,monotonicMs:2600000,wallMs:2600000))
    precondition(draft.points.count==2)
    print("PASS Swift footprint sampler: explicit start, five minutes, stale fixes, no backfill, and stop")
 }
}
