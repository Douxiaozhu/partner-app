import MapKit
import SwiftUI

struct MapSearchPicker: View {
    @Environment(\.dismiss) private var dismiss
    @FocusState private var searchFocused: Bool
    let onChoose: (MapPlaceChoice) -> Void
    @State private var query = ""
    @State private var results: [MapPlaceChoice] = []
    @State private var selectedID: UUID?
    @State private var position: MapCameraPosition = .automatic
    @State private var loading = false
    @State private var searched = false
    @State private var problem: String?
    @State private var request: MKLocalSearch?
    @State private var job: Task<Void, Never>?

    private var selected: MapPlaceChoice? { results.first { $0.id == selectedID } }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                searchBar
                if loading {
                    Spacer()
                    ProgressView(L("正在搜索 Apple 地图…"))
                    Spacer()
                } else if let problem {
                    ContentUnavailableView(L("暂时无法搜索"), systemImage: "wifi.exclamationmark", description: Text(problem))
                } else if results.isEmpty {
                    ContentUnavailableView(L(searched ? "没有匹配的地点" : "搜索地点"), systemImage: "map",
                        description: Text(L(searched ? "试试店名加城市、分店名或完整地址。" : "可以搜店名、景点或地址，再从地图或列表中选一个。")))
                } else {
                    resultsPanel
                }
            }
            .background(Color(uiColor: .systemGroupedBackground))
            .navigationTitle(L("从地图选地点"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(L("取消")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("使用此地点"), action: choose).disabled(selected == nil || loading)
                }
            }
        }
        .onDisappear {
            job?.cancel()
            request?.cancel()
        }
    }

    private var searchBar: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass").foregroundStyle(.secondary).accessibilityHidden(true)
                TextField(L("店名、城市或地址"), text: $query)
                    .submitLabel(.search).onSubmit(performSearch)
                    .focused($searchFocused)
                Button(L("搜索"), action: performSearch)
                    .buttonStyle(.glass).disabled(query.clean.isEmpty)
            }
            Text(L("点「搜索」才会把关键词发给 Apple 地图。不会请求你的实时定位。"))
                .font(.caption).foregroundStyle(.secondary)
        }
        .padding(14)
    }

    private var resultsPanel: some View {
        VStack(spacing: 0) {
            Map(position: $position, selection: $selectedID) {
                ForEach(results) { item in
                    Marker(item.name, coordinate: item.coordinate).tag(item.id)
                }
            }
            .frame(height: 200)
            .accessibilityLabel(L("搜索结果地图"))
            List(results) { item in
                Button {
                    selectedID = item.id
                    position = .region(MKCoordinateRegion(center: item.coordinate, latitudinalMeters: 700, longitudinalMeters: 700))
                } label: {
                    HStack(alignment: .top, spacing: 10) {
                        Image(systemName: selectedID == item.id ? "checkmark.circle.fill" : "mappin.circle")
                            .foregroundStyle(.tint)
                            .accessibilityHidden(true)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(item.name).font(.body.weight(.semibold))
                            if let address = item.address ?? (item.city.isEmpty ? nil : item.city) {
                                Text(address).font(.subheadline).foregroundStyle(.secondary)
                            }
                        }
                        Spacer()
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(selectedID == item.id ? [.isSelected] : [])
            }
            .listStyle(.plain)
        }
    }

    private func choose() {
        guard let selected else { return }
        onChoose(selected)
        dismiss()
    }

    @MainActor
    private func performSearch() {
        let keyword = query.clean
        guard !keyword.isEmpty else { return }
        searchFocused = false
        job?.cancel()
        request?.cancel()
        loading = true
        searched = true
        results = []
        selectedID = nil
        problem = nil
        let parameters = MKLocalSearch.Request()
        parameters.naturalLanguageQuery = keyword
        parameters.resultTypes = [.address, .pointOfInterest]
        let search = MKLocalSearch(request: parameters)
        request = search
        job = Task { @MainActor in
            do {
                let response = try await search.start()
                guard !Task.isCancelled else { return }
                var choices: [MapPlaceChoice] = []
                for item in response.mapItems {
                    let candidate = MapPlaceChoice(item: item)
                    guard candidate.valid else { continue }
                    let staged = candidate.filling(Place())
                    if !choices.contains(where: { $0.filling(Place()).matches(staged) }) { choices.append(candidate) }
                    if choices.count == 16 { break }
                }
                results = choices
                if let first = choices.first {
                    if choices.count == 1 {
                        position = .region(MKCoordinateRegion(center: first.coordinate, latitudinalMeters: 950, longitudinalMeters: 950))
                    } else { position = .region(response.boundingRegion) }
                }
                loading = false
            } catch {
                guard !Task.isCancelled else { return }
                if (error as? MKError)?.code != .placemarkNotFound {
                    problem = L("请检查网络再试。也可以返回，先用文字记录地点。")
                }
                loading = false
            }
        }
    }
}

extension MapPlaceChoice {
    fileprivate var coordinate: CLLocationCoordinate2D { CLLocationCoordinate2D(latitude: latitude, longitude: longitude) }

    fileprivate init(item: MKMapItem) {
        let coordinate = item.location.coordinate
        let address = item.addressRepresentations?.fullAddress(includingRegion: false, singleLine: true)
        let city = item.addressRepresentations?.cityName ?? ""
        let name = item.name?.clean ?? ""
        self.init(name: name.isEmpty ? (address ?? "") : name, city: city, address: address, appleID: item.identifier?.rawValue,
                  latitude: coordinate.latitude, longitude: coordinate.longitude)
    }
}

