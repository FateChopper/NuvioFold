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

//!HOOK MAIN
//!BIND HOOKED
//!DESC AMD FSR 1 upscaling (EASU)
//!WIDTH OUTPUT.w
//!HEIGHT OUTPUT.h
//!COMPONENTS 3
//!WHEN OUTPUT.w HOOKED.w 1.01 * > OUTPUT.h HOOKED.h 1.01 * > *

void set_edge(inout vec2 dir, inout float len, float w, float a, float b, float c, float d, float e) {
    float dir_x = d - b;
    float dir_y = e - a;
    dir += vec2(dir_x, dir_y) * w;
    float len_x = clamp(abs(dir_x) / max(max(abs(d - c), abs(c - b)), 1e-5), 0.0, 1.0);
    float len_y = clamp(abs(dir_y) / max(max(abs(e - c), abs(c - a)), 1e-5), 0.0, 1.0);
    len += (len_x * len_x + len_y * len_y) * w;
}

void tap(inout vec3 sum, inout float weight, vec2 off, vec2 dir, vec2 len, float lobe, float clip_at, vec3 c) {
    vec2 v = vec2(dot(off, dir), dot(off, vec2(-dir.y, dir.x))) * len;
    float d2 = min(dot(v, v), clip_at);
    float base = 0.4 * d2 - 1.0;
    float window = lobe * d2 - 1.0;
    float w = (1.5625 * base * base - 0.5625) * window * window;
    sum += c * w;
    weight += w;
}

#define AT(right, down) HOOKED_tex((f + vec2(right, down) + 0.5) * HOOKED_pt).rgb

float grey(vec3 c) {
    return 0.5 * (c.r + c.b) + c.g;
}

vec4 hook() {
    vec2 pp = HOOKED_pos * HOOKED_size - 0.5;
    vec2 f = floor(pp);
    pp -= f;
    //    b c
    //  e m g h
    //  i j k l
    //    n o
    vec3 b = AT(0.0, -1.0), c = AT(1.0, -1.0);
    vec3 e = AT(-1.0, 0.0), m = AT(0.0, 0.0), g = AT(1.0, 0.0), h = AT(2.0, 0.0);
    vec3 i = AT(-1.0, 1.0), j = AT(0.0, 1.0), k = AT(1.0, 1.0), l = AT(2.0, 1.0);
    vec3 n = AT(0.0, 2.0), o = AT(1.0, 2.0);
    float bL = grey(b), cL = grey(c), eL = grey(e), fL = grey(m), gL = grey(g), hL = grey(h);
    float iL = grey(i), jL = grey(j), kL = grey(k), lL = grey(l), nL = grey(n), oL = grey(o);
    vec2 dir = vec2(0.0);
    float len = 0.0;
    set_edge(dir, len, (1.0 - pp.x) * (1.0 - pp.y), bL, eL, fL, gL, jL);
    set_edge(dir, len, pp.x * (1.0 - pp.y), cL, fL, gL, hL, kL);
    set_edge(dir, len, (1.0 - pp.x) * pp.y, fL, iL, jL, kL, nL);
    set_edge(dir, len, pp.x * pp.y, gL, jL, kL, lL, oL);
    float strength = dot(dir, dir);
    dir = strength < 1.0 / 32768.0 ? vec2(1.0, 0.0) : dir * inversesqrt(strength);
    len = len * 0.5;
    len *= len;
    float stretch = 1.0 / max(abs(dir.x), abs(dir.y));
    vec2 len2 = vec2(1.0 + (stretch - 1.0) * len, 1.0 - 0.5 * len);
    float lobe = 0.5 + (0.21 - 0.5) * len;
    float clip_at = 1.0 / lobe;
    vec3 sum = vec3(0.0);
    float weight = 0.0;
    tap(sum, weight, vec2(0.0, -1.0) - pp, dir, len2, lobe, clip_at, b);
    tap(sum, weight, vec2(1.0, -1.0) - pp, dir, len2, lobe, clip_at, c);
    tap(sum, weight, vec2(-1.0, 1.0) - pp, dir, len2, lobe, clip_at, i);
    tap(sum, weight, vec2(0.0, 1.0) - pp, dir, len2, lobe, clip_at, j);
    tap(sum, weight, vec2(0.0, 0.0) - pp, dir, len2, lobe, clip_at, m);
    tap(sum, weight, vec2(-1.0, 0.0) - pp, dir, len2, lobe, clip_at, e);
    tap(sum, weight, vec2(1.0, 1.0) - pp, dir, len2, lobe, clip_at, k);
    tap(sum, weight, vec2(2.0, 1.0) - pp, dir, len2, lobe, clip_at, l);
    tap(sum, weight, vec2(2.0, 0.0) - pp, dir, len2, lobe, clip_at, h);
    tap(sum, weight, vec2(1.0, 0.0) - pp, dir, len2, lobe, clip_at, g);
    tap(sum, weight, vec2(1.0, 2.0) - pp, dir, len2, lobe, clip_at, o);
    tap(sum, weight, vec2(0.0, 2.0) - pp, dir, len2, lobe, clip_at, n);
    vec3 low = min(min(m, g), min(j, k));
    vec3 high = max(max(m, g), max(j, k));
    return vec4(clamp(sum / weight, low, high), 1.0);
}
