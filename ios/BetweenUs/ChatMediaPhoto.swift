import Foundation
import CoreGraphics
import ImageIO
import UniformTypeIdentifiers

/// Decode pixels off the UI thread without carrying the original GPS, EXIF, IPTC, or XMP dictionaries.
enum ChatMediaPhoto {
    static let sourceLimit=64*1024*1024
    static let outputLimit=3*1024*1024

    static func fromFile(_ url:URL) throws -> Data {
        let values=try url.resourceValues(forKeys:[.fileSizeKey,.isRegularFileKey])
        guard values.isRegularFile==true,let size=values.fileSize,(1...sourceLimit).contains(size),
              let source=CGImageSourceCreateWithURL(url as CFURL,[kCGImageSourceShouldCache:false] as CFDictionary)
        else {throw ChatMediaCodec.Failure.format}
        return try encode(source)
    }

    static func fromData(_ data:Data) throws -> Data {
        guard (1...sourceLimit).contains(data.count),
              let source=CGImageSourceCreateWithData(data as CFData,[kCGImageSourceShouldCache:false] as CFDictionary)
        else {throw ChatMediaCodec.Failure.format}
        return try encode(source)
    }

    private static func pixels(_ source:CGImageSource, max:Int, originalLimit:Int) -> CGImage? {
        guard let properties=CGImageSourceCopyPropertiesAtIndex(source,0,nil) as? [CFString:Any],
              let width=properties[kCGImagePropertyPixelWidth] as? Int,let height=properties[kCGImagePropertyPixelHeight] as? Int,
              (1...originalLimit).contains(width),(1...originalLimit).contains(height),width*height<=100_000_000 else {return nil}
        return CGImageSourceCreateThumbnailAtIndex(source,0,[
            kCGImageSourceCreateThumbnailFromImageAlways:true,kCGImageSourceCreateThumbnailWithTransform:true,
            kCGImageSourceShouldCacheImmediately:true,kCGImageSourceThumbnailMaxPixelSize:max
        ] as CFDictionary)
    }

    private static func encode(_ source:CGImageSource) throws -> Data {
        try Task.checkCancellation()
        guard let image=pixels(source,max:1_600,originalLimit:20_000),
              let context=CGContext(data:nil,width:image.width,height:image.height,bitsPerComponent:8,bytesPerRow:0,
                  space:CGColorSpace(name:CGColorSpace.sRGB)!,bitmapInfo:CGImageAlphaInfo.noneSkipLast.rawValue)
        else {throw ChatMediaCodec.Failure.format}
        let box=CGRect(x:0,y:0,width:image.width,height:image.height)
        context.setFillColor(red:1,green:1,blue:1,alpha:1)
        context.fill(box)
        context.draw(image,in:box)
        guard let flattened=context.makeImage() else {throw ChatMediaCodec.Failure.format}
        let data=NSMutableData()
        guard let writer=CGImageDestinationCreateWithData(data as CFMutableData,UTType.jpeg.identifier as CFString,1,nil)
        else {throw ChatMediaCodec.Failure.format}
        CGImageDestinationAddImage(writer,flattened,[kCGImageDestinationLossyCompressionQuality:0.80] as CFDictionary)
        guard CGImageDestinationFinalize(writer),data.length<=outputLimit else {throw ChatMediaCodec.Failure.tooLarge}
        try Task.checkCancellation()
        return data as Data
    }

    static func image(_ jpeg:Data,pixels size:Int) throws -> CGImage {
        guard (4...ChatMediaCodec.maxPlain).contains(jpeg.count),
              jpeg.prefix(2).elementsEqual([0xff,0xd8]),jpeg.suffix(2).elementsEqual([0xff,0xd9]),
              let source=CGImageSourceCreateWithData(jpeg as CFData,[kCGImageSourceShouldCache:false] as CFDictionary),
              CGImageSourceGetType(source) as String? == UTType.jpeg.identifier,
              let result=pixels(source,max:min(max(1,size),2_400),originalLimit:2_400) else {throw ChatMediaCodec.Failure.format}
        return result
    }
}
