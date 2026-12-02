/*
 * REZ VPN - Copyright (C) 2026 REZ <https://rez.ir>
 * Licensed under GPLv2: <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation
import Metal

/// Minimal KTX 1.1 reader for the three ETC2 earth textures shipped with the
/// Android app (`glInternalFormat` 0x9274 = GL_COMPRESSED_RGB8_ETC2).
///
/// MTKTextureLoader does not accept KTX 1.x files, so the container is parsed
/// by hand and the compressed blocks are uploaded level by level. Apple GPUs
/// sample `.etc2_rgb8` natively (A8 and later); the iOS Simulator (desktop
/// GPU) does not, so callers fall back to the bundled JPG when `makeTexture`
/// returns nil.
enum Ktx {
    struct Level {
        var width: Int
        var height: Int
        var data: Data
    }

    struct Image {
        var format: MTLPixelFormat
        var levels: [Level]
    }

    enum KtxError: Error {
        case notKtx
        case unsupportedFormat(UInt32)
        case truncated
    }

    /// GL internal formats produced by the Android asset pipeline.
    private static let glCompressedRGB8ETC2: UInt32 = 0x9274
    private static let glCompressedRGBA8ETC2EAC: UInt32 = 0x9278
    private static let glCompressedRGB8ETC2PunchThrough: UInt32 = 0x9276
    private static let glCompressedR11EAC: UInt32 = 0x9270
    private static let glCompressedRG11EAC: UInt32 = 0x9272

    private static func readU32(_ data: Data, _ offset: Int, little: Bool) -> UInt32 {
        var v: UInt32 = 0
        for i in 0..<4 {
            let b = UInt32(data[data.startIndex + offset + (little ? i : 3 - i)])
            v |= b << (8 * UInt32(i))
        }
        return v
    }

    /// Parse a KTX 1.x byte buffer.
    static func parse(_ data: Data) throws -> Image {
        guard data.count >= 64 else { throw KtxError.notKtx }
        let magic: [UInt8] = [0xAB, 0x4B, 0x54, 0x58, 0x20, 0x31, 0x31, 0xBB, 0x0D, 0x0A, 0x1A, 0x0A]
        for (i, m) in magic.enumerated() where data[data.startIndex + i] != m { throw KtxError.notKtx }
        let endian = readU32(data, 12, little: true)
        let little: Bool
        switch endian {
        case 0x04030201: little = true
        case 0x01020304: little = false
        default: throw KtxError.notKtx
        }
        let glType = readU32(data, 16, little: little)
        let glFormat = readU32(data, 24, little: little)
        let internalFormat = readU32(data, 28, little: little)
        let width = Int(readU32(data, 32, little: little))
        let height = Int(readU32(data, 36, little: little))
        let depth = Int(readU32(data, 40, little: little))
        let faces = Int(readU32(data, 48, little: little))
        let mipLevels = Int(readU32(data, 52, little: little))
        let kvBytes = Int(readU32(data, 56, little: little))
        guard glType == 0, glFormat == 0 else { throw KtxError.unsupportedFormat(internalFormat) }
        guard depth == 1, faces == 1, width > 0, height > 0 else { throw KtxError.notKtx }

        let format: MTLPixelFormat
        switch internalFormat {
        case glCompressedRGB8ETC2: format = .etc2_rgb8
        case glCompressedRGBA8ETC2EAC: format = .eac_rgba8
        case glCompressedRGB8ETC2PunchThrough: format = .etc2_rgb8a1
        case glCompressedR11EAC: format = .eac_r11Unorm
        case glCompressedRG11EAC: format = .eac_rg11Unorm
        default: throw KtxError.unsupportedFormat(internalFormat)
        }

        var offset = 64 + kvBytes
        let levels = max(1, mipLevels)
        var out: [Level] = []
        out.reserveCapacity(levels)
        for level in 0..<levels {
            guard data.count >= offset + 4 else { throw KtxError.truncated }
            let imageSize = Int(readU32(data, offset, little: little))
            offset += 4
            guard data.count >= offset + imageSize else { throw KtxError.truncated }
            let w = max(1, width >> level)
            let h = max(1, height >> level)
            let start = data.startIndex + offset
            out.append(Level(width: w, height: h, data: data.subdata(in: start..<(start + imageSize))))
            offset += imageSize
            offset = (offset + 3) & ~3
        }
        return Image(format: format, levels: out)
    }

    /// Blocks per row for a 4x4-block compressed format.
    private static func bytesPerRow(format: MTLPixelFormat, width: Int) -> Int {
        let blocks = max(1, (width + 3) / 4)
        switch format {
        case .etc2_rgb8, .etc2_rgb8a1, .eac_r11Unorm, .eac_rg11Unorm: return blocks * 8
        case .eac_rgba8: return blocks * 16
        default: return blocks * 8
        }
    }

    /// Create a Metal texture from parsed levels. Returns nil when the device
    /// cannot allocate the format at the requested size (caller falls back).
    static func makeTexture(_ image: Image, device: MTLDevice, skipLevels: Int, srgb: Bool) -> MTLTexture? {
        var first = max(0, min(skipLevels, image.levels.count - 1))
        // size cap for devices with a smaller texture limit: keep skipping until it fits
        let cap = 8192
        while first < image.levels.count - 1 && max(image.levels[first].width, image.levels[first].height) > cap { first += 1 }
        let base = image.levels[first]
        var format = image.format
        if srgb {
            switch format {
            case .etc2_rgb8: format = .etc2_rgb8_srgb
            case .etc2_rgb8a1: format = .etc2_rgb8a1_srgb
            case .eac_rgba8: format = .eac_rgba8_srgb
            default: break
            }
        }
        let count = image.levels.count - first
        let desc = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: format, width: base.width, height: base.height, mipmapped: false)
        desc.mipmapLevelCount = count
        desc.textureType = .type2D
        desc.usage = [.shaderRead]
        desc.storageMode = .shared   // CPU-writable on iOS; sampled fine on Apple GPUs
        guard let tex = device.makeTexture(descriptor: desc) else { return nil }
        for (i, level) in image.levels[first...].enumerated() {
            let bpr = bytesPerRow(format: format, width: level.width)
            let expected = bpr * max(1, (level.height + 3) / 4)
            guard level.data.count >= expected else { continue }
            level.data.withUnsafeBytes { ptr in
                tex.replace(region: MTLRegionMake2D(0, 0, level.width, level.height), mipmapLevel: i, withBytes: ptr.baseAddress!, bytesPerRow: bpr)
            }
        }
        return tex
    }

    /// Convenience: load `name.ktx` from the bundle, return nil on any failure.
    static func load(name: String, device: MTLDevice, skipLevels: Int = 0, srgb: Bool = false) -> MTLTexture? {
        #if targetEnvironment(simulator)
        // the Simulator GPU has no ETC2: skip reading the 22 MB file, use the JPG
        return nil
        #endif
        guard let url = Bundle.main.url(forResource: name, withExtension: "ktx"),
              let data = try? Data(contentsOf: url, options: .mappedIfSafe),
              let image = try? parse(data) else { return nil }
        return makeTexture(image, device: device, skipLevels: skipLevels, srgb: srgb)
    }
}
