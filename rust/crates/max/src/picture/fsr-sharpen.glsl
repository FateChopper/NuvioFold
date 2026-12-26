// AMD FidelityFX Super Resolution 1.0, from ffx_fsr1.h, rewritten for NUVIO as an mpv shader.
//
// Copyright (c) 2021 Advanced Micro Devices, Inc. All rights reserved.
//
// Permission is hereby granted, free of charge, to any person obtaining a copy
// of this software and associated documentation files (the "Software"), to deal
// in the Software without restriction, including without limitation the rights
// to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
// copies of the Software, and to permit persons to whom the Software is
// furnished to do so, subject to the following conditions:
//
// The above copyright notice and this permission notice shall be included in
// all copies or substantial portions of the Software.
//
// THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
// IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
// FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.  IN NO EVENT SHALL THE
// AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
// LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
// OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
// THE SOFTWARE.

//!HOOK OUTPUT
//!BIND HOOKED
//!DESC AMD FSR 1 sharpening (RCAS)

// 1.0 is the sharpest; every halving is one of AMD's "stops".
#define SHARPNESS 1.0

float grey(vec3 c) {
    return 0.5 * (c.r + c.b) + c.g;
}

vec4 hook() {
    //    b
    //  d e f
    //    h
    vec4 middle = HOOKED_texOff(vec2(0.0));
    vec3 e = clamp(middle.rgb, 0.0, 1.0);
    vec3 b = clamp(HOOKED_texOff(vec2(0.0, -1.0)).rgb, 0.0, 1.0);
    vec3 d = clamp(HOOKED_texOff(vec2(-1.0, 0.0)).rgb, 0.0, 1.0);
    vec3 f = clamp(HOOKED_texOff(vec2(1.0, 0.0)).rgb, 0.0, 1.0);
    vec3 h = clamp(HOOKED_texOff(vec2(0.0, 1.0)).rgb, 0.0, 1.0);
    float bL = grey(b), dL = grey(d), eL = grey(e), fL = grey(f), hL = grey(h);
    float range = max(max(max(bL, dL), max(fL, hL)), eL) - min(min(min(bL, dL), min(fL, hL)), eL);
    float noise = clamp(abs(0.25 * (bL + dL + fL + hL) - eL) / max(range, 1e-4), 0.0, 1.0);
    vec3 low = min(min(b, d), min(f, h));
    vec3 high = max(max(b, d), max(f, h));
    vec3 hit_low = min(low, e) / max(4.0 * high, 1e-4);
    vec3 hit_high = (1.0 - max(high, e)) / min(4.0 * low - 4.0, -1e-4);
    vec3 lobes = max(-hit_low, hit_high);
    float lobe = max(-0.1875, min(max(max(lobes.r, lobes.g), lobes.b), 0.0)) * SHARPNESS;
    lobe *= 1.0 - 0.5 * noise;
    return vec4((lobe * (b + d + f + h) + e) / (4.0 * lobe + 1.0), middle.a);
}
