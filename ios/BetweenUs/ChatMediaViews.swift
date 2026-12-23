import SwiftUI
import PhotosUI
import CoreTransferable
import UniformTypeIdentifiers
import UIKit

struct ChatPickerPhoto: Transferable {
    let jpeg:Data
    static var transferRepresentation:some TransferRepresentation {
        FileRepresentation(importedContentType:.image) { received in
            let jpeg=try await Task.detached(priority:.userInitiated) {try ChatMediaPhoto.fromFile(received.file)}.value
            return Self(jpeg:jpeg)
        }
    }
}

struct ChatMediaPhotoStack: View {
    let items:[ChatMediaCodec.Pointer]
    let sender:String
    let transport:ChatMediaTransport
    let cache:ChatMediaCodec.Cache
    let generation:UUID?
    let authorized:@MainActor () -> Bool
    let selected:(String)->Void

    var body:some View {
        let active=items.last?.id
        VStack(spacing:8) {
            ZStack(alignment:.topLeading) {
                ForEach(Array(items.enumerated()),id:\.element.id) { index,pointer in
                    Button {selected(pointer.id)} label: {
                        Group {
                            if pointer.id==active {
                                ChatMediaFrame(pointer:pointer,sender:sender,transport:transport,cache:cache,
                                               display:true,authorized:authorized,thumbnail:true,generation:generation)
                            } else {
                                Color.secondary.opacity(0.25)
                                    .overlay {Image(systemName:"photo").foregroundStyle(.secondary)}
                            }
                        }
                        .frame(width:155,height:111)
                        .clipShape(.rect(cornerRadius:12))
                        .overlay {RoundedRectangle(cornerRadius:12).strokeBorder(.white.opacity(0.55),lineWidth:2)}
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain).offset(x:CGFloat(index*13),y:CGFloat(index*6))
                    .accessibilityLabel(LF("聊天照片 {0}","\(index+1)"))
                }
            }
            .frame(width:155+CGFloat(max(0,items.count-1)*13),height:111+CGFloat(max(0,items.count-1)*6),alignment:.topLeading)
            if items.count>1 {
                HStack(spacing:7) {
                    ForEach(Array(items.enumerated()),id:\.element.id) { index,pointer in
                        Button {selected(pointer.id)} label: {
                            Text(String(index+1)).font(.caption.weight(.semibold))
                                .frame(minWidth:42,minHeight:44)
                                .background(.thinMaterial,in:Capsule())
                        }.buttonStyle(.plain).accessibilityLabel(LF("聊天照片 {0}","\(index+1)"))
                    }
                }
            }
        }
    }
}

struct ChatMediaGallery: View {
    struct Selection:Identifiable {
        let id:String
        let pin:UUID
        let items:[ChatMediaCodec.Pointer]
        let first:String
        let sender:String
    }
    let selection:Selection
    let transport:ChatMediaTransport
    let cache:ChatMediaCodec.Cache
    let authorized:@MainActor () -> Bool
    @Environment(\.dismiss) private var dismiss
    @State private var page:String

    init(selection:Selection,transport:ChatMediaTransport,cache:ChatMediaCodec.Cache,authorized:@escaping @MainActor ()->Bool) {
        self.selection=selection;self.transport=transport;self.cache=cache;self.authorized=authorized
        _page=State(initialValue:selection.first)
    }

    var body:some View {
        NavigationStack {
            TabView(selection:$page) {
                ForEach(selection.items,id:\.id) { pointer in
                    ChatMediaFrame(pointer:pointer,sender:selection.sender,transport:transport,cache:cache,
                                   display:page==pointer.id,authorized:authorized,thumbnail:false)
                        .tag(pointer.id)
                }
            }
            .tabViewStyle(.page(indexDisplayMode:selection.items.count>1 ? .automatic : .never))
            .background(.black)
            .navigationBarTitleDisplayMode(.inline)
            .navigationTitle("\((selection.items.firstIndex{$0.id==page} ?? 0)+1) / \(selection.items.count)")
            .toolbarColorScheme(.dark,for:.navigationBar)
            .toolbarBackground(Color.black,for:.navigationBar)
            .toolbarBackground(.visible,for:.navigationBar)
            .toolbar { ToolbarItem(placement:.confirmationAction) {Button(L("关闭")){dismiss()}} }
        }
    }
}

private struct ChatMediaFrame: View {
    let pointer:ChatMediaCodec.Pointer
    let sender:String
    let transport:ChatMediaTransport
    let cache:ChatMediaCodec.Cache
    let display:Bool
    let authorized:@MainActor ()->Bool
    let thumbnail:Bool
    var generation:UUID?
    @Environment(\.scenePhase) private var phase
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.displayScale) private var scale
    @State private var image:UIImage?
    @State private var failed=false
    @State private var loading=false
    @State private var retry=UUID()
    @State private var requestID:UUID?

    var body:some View {
        Group {
            if let image,phase == .active,display,authorized() {
                if thumbnail {Image(uiImage:image).resizable().scaledToFill()}
                else {Image(uiImage:image).resizable().scaledToFit()}
            } else if failed && !thumbnail {
                ContentUnavailableView {
                    Label(L("这条聊天附件已过期或暂不可用。"),systemImage:"photo")
                } actions:{
                    Button(L("重试")){retry=UUID()}
                }.foregroundStyle(.white)
            } else {
                (thumbnail ? Color.secondary.opacity(0.18) : Color.black)
                    .overlay {if loading {ProgressView().tint(thumbnail ? .secondary : .white)} else {Image(systemName:"photo").foregroundStyle(.secondary)}}
            }
        }
        .onChange(of:generation) { _,value in
            if value != nil,image==nil {retry=UUID()}
        }
        .task(id:display && phase == .active ? retry : nil) {
            guard !Task.isCancelled else {return}
            let id=UUID()
            requestID=id
            image=nil;failed=false;loading=false
            guard display,phase == .active,authorized() else {return}
            defer {if requestID==id {loading=false}}
            do {
                // A fast flick through history should not fetch every passing thumbnail.
                // Full-screen taps bypass the short visibility check.
                if thumbnail {try await Task.sleep(for:.milliseconds(85))}
                guard !Task.isCancelled,requestID==id,authorized() else {return}
                loading=true
                let data=try await fetchPhoto()
                guard !Task.isCancelled,requestID==id,authorized() else {return}
                let size=thumbnail ? min(480,max(155,Int((155*scale).rounded(.up)))) : 2_400
                let decode=Task.detached(priority:.userInitiated) {
                    try Task.checkCancellation()
                    return try ChatMediaPhoto.image(data,pixels:size)
                }
                let pixels=try await withTaskCancellationHandler {
                    try await decode.value
                } onCancel: {decode.cancel()}
                guard !Task.isCancelled,requestID==id,authorized() else {return}
                let frame=UIImage(cgImage:pixels)
                withAnimation(reduceMotion ? nil : .easeOut(duration:0.14)) {image=frame}
            } catch {if !Task.isCancelled,requestID==id,authorized(){failed=true}}
        }
        .onDisappear {requestID=nil;image=nil;loading=false}
        .accessibilityHidden(phase != .active || !authorized())
    }

    private func fetchPhoto() async throws -> Data {
        for delay in [2,10,30] {
            try Task.checkCancellation()
            guard authorized() else {throw CancellationError()}
            do {return try await transport.read(pointer,sender:sender,cache:cache)}
            catch {
                guard ContactChat.transient(error) else {throw error}
                try await Task.sleep(for:.seconds(delay))
            }
        }
        try Task.checkCancellation()
        guard authorized() else {throw CancellationError()}
        return try await transport.read(pointer,sender:sender,cache:cache)
    }
}
