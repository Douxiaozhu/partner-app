import Foundation
// Standalone fixture for testing inbox state/shape. Not target code, not encryption.
enum SharedCipher {
    static func username(_ name:String)throws->String {name}
    static func isID(_ s:String)->Bool { UUID(uuidString:s) != nil }
    static func diaryID(collection:String,stableID:String,circle:String)throws->String {circle+":"+collection+":"+stableID}
    static func openDiary(space:String,id:String,version:Int,circle:String,wire:String)throws->Data{
        guard let bytes=Data(base64Encoded:wire) else{throw WholeDiaryPull.failure()}
        return bytes
    }
}
