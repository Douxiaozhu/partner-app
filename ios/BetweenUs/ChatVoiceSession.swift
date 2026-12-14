import AVFoundation
import Observation

/// No audio outside chat. Files exist only in a protected temporary recording directory.
@MainActor @Observable final class ChatVoiceSession: NSObject, AVAudioRecorderDelegate, AVAudioPlayerDelegate {
    enum State: Equatable { case idle, recording, preview(Int) }
    private(set) var state:State = .idle
    private(set) var seconds=0
    private(set) var playing:String?
    private(set) var failed=false
    @ObservationIgnored private var recorder:AVAudioRecorder?
    @ObservationIgnored private var player:AVAudioPlayer?
    @ObservationIgnored private var timer:Task<Void,Never>?
    @ObservationIgnored private var folder:URL?
    @ObservationIgnored private var file:URL?
    private let session=AVAudioSession.sharedInstance()

    func start(maximum:Int) throws {
        guard state == .idle,(1...ChatMediaCodec.maxVoiceMs).contains(maximum) else { throw ChatMediaCodec.Failure.format }
        cancel()
        failed=false
        let fm=FileManager.default
        let root=fm.temporaryDirectory.appendingPathComponent("PartnerChatVoice-v1",isDirectory:true)
        try fm.createDirectory(at:root,withIntermediateDirectories:true,attributes:[.protectionKey:FileProtectionType.complete])
        cleanAbandoned(in:root)
        var working=root.appendingPathComponent(UUID().uuidString,isDirectory:true)
        try fm.createDirectory(at:working,withIntermediateDirectories:false,attributes:[.protectionKey:FileProtectionType.complete])
        folder=working
        do {
            var privacy=URLResourceValues();privacy.isExcludedFromBackup=true
            try working.setResourceValues(privacy)
            let url=working.appendingPathComponent("voice.m4a")
            file=url
            try session.setCategory(.playAndRecord,mode:.default,options:[.defaultToSpeaker])
            try session.setActive(true)
            let audio=try AVAudioRecorder(url:url,settings:[
                AVFormatIDKey:Int(kAudioFormatMPEG4AAC),AVSampleRateKey:22_050,AVNumberOfChannelsKey:1,
                AVEncoderBitRateKey:48_000,AVEncoderAudioQualityKey:AVAudioQuality.high.rawValue
            ])
            audio.delegate=self
            guard audio.prepareToRecord() else {throw ChatMediaCodec.Failure.format}
            try fm.setAttributes([.protectionKey:FileProtectionType.complete],ofItemAtPath:url.path)
            recorder=audio
            // Leave room for AAC framing so the actual file obeys the negotiated duration cap.
            guard audio.record(forDuration:max(0.02,Double(maximum)/1_000-0.10)) else {throw ChatMediaCodec.Failure.format}
            seconds=0;state = .recording
            timer=Task { [weak self] in
                while !Task.isCancelled {
                    guard let self,self.state == .recording,let recorder=self.recorder else {return}
                    self.seconds=max(0,Int(recorder.currentTime))
                    do {try await Task.sleep(for:.milliseconds(150))} catch {return}
                }
            }
        } catch {cancel();throw error}
    }

    func stop() {
        guard state == .recording,let recorder else {return}
        recorder.stop()
        finished(ObjectIdentifier(recorder),success:true)
    }

    func sampleFile() -> URL? {
        if case .preview=state { return file }
        return nil
    }

    func preview() throws {
        guard let file=sampleFile() else {throw ChatMediaCodec.Failure.format}
        if playing=="preview" {stopPlayer();return}
        try play(AVAudioPlayer(contentsOf:file),id:"preview")
    }

    func play(_ data:Data,id:String,advertised:Int) throws {
        guard (1...ChatMediaCodec.maxVoiceMs).contains(advertised),Self.m4a(data) else {throw ChatMediaCodec.Failure.format}
        if playing==id {stopPlayer();return}
        let next=try AVAudioPlayer(data:data,fileTypeHint:"public.mpeg-4-audio")
        guard next.duration.isFinite,next.duration>0,next.duration<=60.2,
              abs(next.duration*1_000-Double(advertised))<=1_000 else {throw ChatMediaCodec.Failure.format}
        try play(next,id:id)
    }

    private func play(_ next:AVAudioPlayer,id:String) throws {
        guard state != .recording else {throw ChatMediaCodec.Failure.unavailable}
        stopPlayer()
        do {
            try session.setCategory(.playback,mode:.default)
            try session.setActive(true)
            next.delegate=self
            guard next.prepareToPlay(),next.play() else {throw ChatMediaCodec.Failure.unavailable}
            player=next;playing=id
        } catch {stopPlayer();throw error}
    }

    func stopPlayer() {
        player?.delegate=nil;player?.stop();player=nil;playing=nil
        if state != .recording { try? session.setActive(false,options:.notifyOthersOnDeactivation) }
    }

    func cancel() {
        timer?.cancel();timer=nil
        recorder?.delegate=nil;recorder?.stop();recorder=nil
        state = .idle;seconds=0;failed=false
        stopPlayer()
        if let folder {try? FileManager.default.removeItem(at:folder)}
        folder=nil;file=nil
    }

    nonisolated static func m4a(_ data:Data) -> Bool {
        data.count>=12 && data.dropFirst(4).prefix(4).elementsEqual([0x66,0x74,0x79,0x70])
    }

    nonisolated func audioRecorderDidFinishRecording(_ recorder:AVAudioRecorder,successfully flag:Bool) {
        let id=ObjectIdentifier(recorder)
        Task { @MainActor [weak self] in self?.finished(id,success:flag) }
    }

    nonisolated func audioRecorderEncodeErrorDidOccur(_ recorder:AVAudioRecorder,error:Error?) {
        let id=ObjectIdentifier(recorder)
        Task { @MainActor [weak self] in self?.finished(id,success:false) }
    }

    private func finished(_ id:ObjectIdentifier,success:Bool) {
        guard let recorder,ObjectIdentifier(recorder)==id,state == .recording else {return}
        timer?.cancel();timer=nil
        self.recorder=nil
        try? session.setActive(false,options:.notifyOthersOnDeactivation)
        if success,let file,let loaded=try? AVAudioPlayer(contentsOf:file),loaded.duration.isFinite,
           (0.15...60.0).contains(loaded.duration) {
            state = .preview(Int((loaded.duration*1_000).rounded()))
        } else {cancel();failed=true}
    }

    nonisolated func audioPlayerDidFinishPlaying(_ player:AVAudioPlayer,successfully flag:Bool) {
        let id=ObjectIdentifier(player)
        Task { @MainActor [weak self] in
            guard let self,let current=self.player,ObjectIdentifier(current)==id else {return}
            self.stopPlayer()
        }
    }

    private func cleanAbandoned(in root:URL) {
        let fm=FileManager.default
        let keys:Set<URLResourceKey>=[.isDirectoryKey,.isSymbolicLinkKey,.contentModificationDateKey]
        let cutoff=Date().addingTimeInterval(-2*60*60)
        for old in (try? fm.contentsOfDirectory(at:root,includingPropertiesForKeys:Array(keys))) ?? [] {
            guard UUID(uuidString:old.lastPathComponent) != nil,let info=try? old.resourceValues(forKeys:keys),
                  info.isDirectory==true,info.isSymbolicLink != true,
                  let modified=info.contentModificationDate,modified<cutoff else {continue}
            try? fm.removeItem(at:old)
        }
    }
}
