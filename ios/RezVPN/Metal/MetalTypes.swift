/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation
import simd

/*
 * Swift mirrors of the uniform structs in the .metal files.  Field order,
 * types and alignment must match the MSL definitions exactly (the whole
 * struct is uploaded with set*Bytes); keep them in sync.
 */

/// SceneShaders.metal: MapUniforms { float2 res; float2 map; float t; float tw; }
struct MapUniforms {
    var res: SIMD2<Float>
    var map: SIMD2<Float>
    var t: Float
    var tw: Float
}

/// SceneShaders.metal: SkyUniforms { MapUniforms map; float sky; float aur; float moonA; float2 moonC; }
struct SkyUniforms {
    var map: MapUniforms
    var sky: Float
    var aur: Float
    var moonA: Float
    var moonC: SIMD2<Float>
}

/// SceneShaders.metal: RectUniforms { MapUniforms map; float4 rect; float2 mapV; }
struct RectUniforms {
    var map: MapUniforms
    var rect: SIMD4<Float>
    var mapV: SIMD2<Float>
    /// MSL sizeof(RectUniforms) is 64 (rounded to its 16 byte alignment) while
    /// Swift places the next field right after the 56 used bytes: pad so the
    /// structs that embed it (Mtn/Flare/Lake) line up with the shaders
    var _pad: SIMD2<Float> = .zero
}

/// SceneShaders.metal: MtnUniforms { RectUniforms rect; float land; float yw; }
struct MtnUniforms {
    var rect: RectUniforms
    var land: Float
    var yw: Float
}

/// SceneShaders.metal: FlareUniforms { RectUniforms rect; float flare; float2 fp; }
struct FlareUniforms {
    var rect: RectUniforms
    var flare: Float
    var fp: SIMD2<Float>
}

/// SceneShaders.metal: LakeUniforms { RectUniforms rect; float lake; float yw; float reflOn; float2 scr; }
struct LakeUniforms {
    var rect: RectUniforms
    var lake: Float
    var yw: Float
    var reflOn: Float
    var scr: SIMD2<Float>
}

/// SceneShaders.metal: RingAurUniforms (two float4x4 + six floats)
struct RingAurUniforms {
    var modelView: float4x4
    var proj: float4x4
    var t: Float
    var seed: Float
    var a: Float
    var gain: Float
    var hue: Float
    var circ: Float
}

/// SceneShaders.metal: PU { packed_float3 pos; packed_float2 uv; } (20 bytes)
struct PU {
    var pos: SIMD3<Float>
    var uv: SIMD2<Float>
}

/// GlobeShaders.metal: EarthUniforms (matrices first, then floats)
struct EarthUniforms {
    var model: float4x4
    var viewProj: float4x4
    var camPos: SIMD3<Float>
    var lit: Float
    var cloud: Float
    var coreA: Float
    var lights: Float
    var dots: Float
    var relief: Float
    var l: SIMD3<Float>
    var pole: SIMD3<Float>
}

/// GlobeShaders.metal: AtmoUniforms
struct AtmoUniforms {
    var view: float4x4
    var proj: float4x4
    var lit: Float
}

/// GlobeShaders.metal: SimpleUniforms { float4x4 mvp; float a; float t; float dash; float4 color; }
struct SimpleUniforms {
    var mvp: float4x4
    var a: Float
    var t: Float
    var dash: Float
    var color: SIMD4<Float>
}

/// GlobeShaders.metal: ParticleUniforms { float4x4 mvp; float dpr; float a; }
struct ParticleUniforms {
    var mvp: float4x4
    var dpr: Float
    var a: Float
}

/// GlobeShaders.metal: TubeUniforms { float4x4 modelView; float4x4 proj; float t; float a; float d; float dr; float3 color; }
struct TubeUniforms {
    var modelView: float4x4
    var proj: float4x4
    var t: Float
    var a: Float
    var d: Float
    var dr: Float
    var color: SIMD3<Float>
}

/// GlobeShaders.metal: SpriteUniforms { float4x4 view; float4x4 proj; float projScale; float maxPoint; }
struct SpriteUniforms {
    var view: float4x4
    var proj: float4x4
    var projScale: Float
    var maxPoint: Float
}

/// GlobeShaders.metal: DotsUniforms { float4x4 modelView; float4x4 proj; float scale; float size; float maxPoint; }
struct DotsUniforms {
    var modelView: float4x4
    var proj: float4x4
    var scale: Float
    var size: Float
    var maxPoint: Float
}

/// GlobeShaders.metal: BillboardUniforms { float4x4 view; float4x4 proj; float3 center; float size; float a; }
struct BillboardUniforms {
    var view: float4x4
    var proj: float4x4
    var center: SIMD3<Float>
    var size: Float
    var a: Float
}

/// CPU-side sprite batch entry (matches the Sprite struct: 8 floats)
struct SpriteData {
    var pos: SIMD3<Float>
    var size: Float
    var color: SIMD4<Float>
}
