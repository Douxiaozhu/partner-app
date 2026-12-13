import CoreLocation
import EventKit
import EventKitUI
import SwiftUI

/// One-way export. Only the visible system editor can write the event.
struct CalendarExportSection: View {
    let draft: CalendarDraft
    @State private var presented: CalendarDraft?
    @State private var savedThisSession = false
    @State private var confirmAnother = false

    var body: some View {
        Section {
            Button {
                if savedThisSession { confirmAnother = true }
                else { presented = draft }
            } label: {
                Label(L("添加到 Apple 日历"), systemImage: "calendar.badge.plus")
            }
            if savedThisSession {
                Label(L("已在系统日历保存"), systemImage: "checkmark.circle")
                    .foregroundStyle(.secondary)
                    .font(.footnote)
            }
        } header: {
            Text(L("日历"))
        } footer: {
            Text(L("预填标题、时间、地点和已填写的活动安排。私人备注和照片不会复制。你可以在系统编辑器修改并选择日历；选用 iCloud 或共享日历时可能同步或共享。日历事件不会随手帐里的改期而更新。"))
        }
        .sheet(item: $presented) { value in
            NativeCalendarEditor(draft: value) { saved in
                if saved { savedThisSession = true }
                presented = nil
            }
            .ignoresSafeArea(edges: .bottom)
        }
        .confirmationDialog(L("可能会在日历中创建重复事件"), isPresented: $confirmAnother, titleVisibility: .visible) {
            Button(L("继续添加")) { presented = draft }
        }
    }
}

@MainActor
private struct NativeCalendarEditor: UIViewControllerRepresentable {
    let draft: CalendarDraft
    let onFinish: (Bool) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onFinish: onFinish) }

    func makeUIViewController(context: Context) -> EKEventEditViewController {
        let store = context.coordinator.eventStore
        let editor = EKEventEditViewController()
        editor.eventStore = store
        let event = EKEvent(eventStore: store)
        event.title = draft.title
        event.startDate = draft.start
        event.endDate = draft.end
        event.location = draft.location
        event.notes = draft.notes
        if let title = draft.location, let latitude = draft.latitude, let longitude = draft.longitude {
            let pin = EKStructuredLocation(title: title)
            pin.geoLocation = CLLocation(latitude: latitude, longitude: longitude)
            event.structuredLocation = pin
        }
        editor.event = event
        editor.editViewDelegate = context.coordinator
        return editor
    }

    func updateUIViewController(_ controller: EKEventEditViewController, context: Context) {}

    @MainActor
    final class Coordinator: NSObject, EKEventEditViewDelegate {
        let eventStore = EKEventStore()
        let onFinish: (Bool) -> Void

        init(onFinish: @escaping (Bool) -> Void) {
            self.onFinish = onFinish
        }

        nonisolated func eventEditViewController(_ controller: EKEventEditViewController, didCompleteWith action: EKEventEditViewAction) {
            let saved = action == .saved
            Task { @MainActor [weak self] in self?.onFinish(saved) }
        }
    }
}

