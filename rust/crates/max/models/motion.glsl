// NUVIO MAX, smooth motion. GPL-3.0-only.
// The pictures between two frames of a film, worked out on the GPU by looking for where every spot moves.
// MotionShaders.kt explains the steps, and MotionRenderer.kt runs them.

//!STEP Grey
#version 300 es
precision highp float;
precision highp int;
in vec2 vPos;
out vec4 fragColor;

uniform mediump sampler2D FRAME;
void main() {
    vec2 px = 1.0 / vec2(textureSize(FRAME, 0));
    vec3 sum = textureLod(FRAME, vPos + px * vec2(-1.0, -1.0), 0.0).rgb + textureLod(FRAME, vPos + px * vec2(1.0, -1.0), 0.0).rgb
        + textureLod(FRAME, vPos + px * vec2(-1.0, 1.0), 0.0).rgb + textureLod(FRAME, vPos + px * vec2(1.0, 1.0), 0.0).rgb;
    fragColor = vec4(dot(sum * 0.25, vec3(0.2126, 0.7152, 0.0722)), 0.0, 0.0, 1.0);
}

//!STEP Half
#version 300 es
precision highp float;
precision highp int;
in vec2 vPos;
out vec4 fragColor;

uniform mediump sampler2D GREY;
void main() {
    fragColor = textureLod(GREY, vPos, 0.0);
}

//!STEP Coarse
#version 300 es
precision highp float;
precision highp int;
in vec2 vPos;
out vec4 fragColor;
const int REACH = 1;

uniform mediump sampler2D BEFORE;
uniform mediump sampler2D AFTER;

// How badly the surroundings of this spot of the first frame fit the second when they move by shift.
float misfit(vec2 shift, vec2 px) {
    float sum = 0.0;
    for (int y = -REACH; y <= REACH; y++) for (int x = -REACH; x <= REACH; x++) {
        vec2 at = vPos + vec2(x, y) * px;
        sum += abs(textureLod(BEFORE, at, 0.0).r - textureLod(AFTER, at + shift, 0.0).r);
    }
    return sum / float((2 * REACH + 1) * (2 * REACH + 1));
}

void main() {
    vec2 px = 1.0 / vec2(textureSize(BEFORE, 0));
    vec2 best = vec2(0.0);
    float least = misfit(best, px) - 0.004;
    for (int y = -5; y <= 5; y++) for (int x = -7; x <= 7; x++) {
        vec2 shift = vec2(x, y) * px;
        float bad = misfit(shift, px) + 0.0009 * length(vec2(x, y));
        if (bad < least) { least = bad; best = shift; }
    }
    fragColor = vec4(best, least, 1.0);
}

//!STEP Finer
#version 300 es
precision highp float;
precision highp int;
in vec2 vPos;
out vec4 fragColor;
const int REACH = 2;

uniform mediump sampler2D BEFORE;
uniform mediump sampler2D AFTER;

// How badly the surroundings of this spot of the first frame fit the second when they move by shift.
float misfit(vec2 shift, vec2 px) {
    float sum = 0.0;
    for (int y = -REACH; y <= REACH; y++) for (int x = -REACH; x <= REACH; x++) {
        vec2 at = vPos + vec2(x, y) * px;
        sum += abs(textureLod(BEFORE, at, 0.0).r - textureLod(AFTER, at + shift, 0.0).r);
    }
    return sum / float((2 * REACH + 1) * (2 * REACH + 1));
}

uniform highp sampler2D GUESS;
void main() {
    vec2 px = 1.0 / vec2(textureSize(BEFORE, 0));
    vec2 wide = 1.0 / vec2(textureSize(GUESS, 0));
    vec2 near = textureLod(GUESS, vPos, 0.0).xy;
    vec2 best = near;
    float least = misfit(near, px) - 0.002;
    for (int i = 0; i < 9; i++) {
        vec2 shift = i == 4 ? vec2(0.0) : textureLod(GUESS, vPos + (vec2(i % 3, i / 3) - 1.0) * wide, 0.0).xy;
        float bad = misfit(shift, px) + 0.0008 * length((shift - near) / px);
        if (bad < least) { least = bad; best = shift; }
    }
    vec2 middle = best;
    for (int y = -2; y <= 2; y++) for (int x = -2; x <= 2; x++) {
        if (x == 0 && y == 0) continue;
        vec2 shift = middle + vec2(x, y) * px * 0.5;
        float bad = misfit(shift, px) + 0.0004 * length(vec2(x, y));
        if (bad < least) { least = bad; best = shift; }
    }
    fragColor = vec4(best, max(least, 0.0), 1.0);
}

//!STEP Settle
#version 300 es
precision highp float;
precision highp int;
in vec2 vPos;
out vec4 fragColor;

uniform highp sampler2D GUESS;
void main() {
    vec2 px = 1.0 / vec2(textureSize(GUESS, 0));
    vec3 all[9];
    for (int i = 0; i < 9; i++) all[i] = textureLod(GUESS, vPos + (vec2(i % 3, i / 3) - 1.0) * px, 0.0).xyz;
    vec3 best = all[4];
    float least = 1e9;
    for (int i = 0; i < 9; i++) {
        float far = i == 4 ? -0.0005 : 0.0;
        for (int j = 0; j < 9; j++) far += length(all[i].xy - all[j].xy);
        if (far < least) { least = far; best = all[i]; }
    }
    fragColor = vec4(best, 1.0);
}

//!STEP Whole
#version 300 es
precision highp float;
precision highp int;
in vec2 vPos;
out vec4 fragColor;

uniform highp sampler2D GUESS;
void main() {
    float sum = 0.0;
    for (int y = 0; y < 12; y++) for (int x = 0; x < 20; x++) sum += min(textureLod(GUESS, (vec2(x, y) + 0.5) / vec2(20.0, 12.0), 0.0).z, 0.15);
    fragColor = vec4(sum / 240.0, 0.0, 0.0, 1.0);
}

//!STEP Through
#version 300 es
precision highp float;
precision highp int;
in vec2 vPos;
out vec4 fragColor;

uniform mediump sampler2D BEFORE;
uniform mediump sampler2D AFTER;
uniform highp sampler2D GUESS;
uniform float TIME;
void main() {
    vec2 px = 1.0 / vec2(textureSize(BEFORE, 0));
    vec2 here = textureLod(GUESS, vPos, 0.0).xy;
    vec2 best = here;
    float least = 1e9;
    for (int i = 0; i < 26; i++) {
        vec2 shift = here;
        if (i == 1) shift = textureLod(GUESS, vPos - here * TIME, 0.0).xy;
        if (i > 1) {
            float turn = 0.7853982 * float(i - 2) + 0.39 * float((i - 2) / 8);
            float reach = i < 10 ? 3.0 : (i < 18 ? 9.0 : 22.0);
            shift = textureLod(GUESS, vPos + vec2(cos(turn), sin(turn)) * reach * px, 0.0).xy;
        }
        vec2 from = vPos - shift * TIME;
        // What starts there has to come by here.
        vec3 there = textureLod(GUESS, from, 0.0).xyz;
        float bad = 0.012 * min(length((there.xy - shift) / px), 10.0);
        for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
            vec2 by = vec2(x, y) * px;
            bad += abs(textureLod(BEFORE, from + by, 0.0).r - textureLod(AFTER, from + shift + by, 0.0).r) / 9.0;
        }
        if (bad < least) { least = bad; best = shift; }
    }
    fragColor = vec4(best, least, 1.0);
}

//!STEP Between
#version 300 es
precision highp float;
precision highp int;
in vec2 vPos;
out vec4 fragColor;

uniform mediump sampler2D BEFORE;
uniform mediump sampler2D AFTER;
uniform highp sampler2D GUESS;
uniform highp sampler2D WHOLE;
uniform float TIME;
void main() {
    vec3 still = TIME < 0.5 ? textureLod(BEFORE, vPos, 0.0).rgb : textureLod(AFTER, vPos, 0.0).rgb;
    float cut = smoothstep(0.030, 0.045, textureLod(WHOLE, vec2(0.5), 0.0).r);
    vec3 guess = textureLod(GUESS, vPos, 0.0).xyz;
    vec2 from = vPos - guess.xy * TIME;
    vec2 to = vPos + guess.xy * (1.0 - TIME);
    vec3 a = textureLod(BEFORE, from, 0.0).rgb;
    vec3 b = textureLod(AFTER, to, 0.0).rgb;
    // Past the edge there is only one frame to take it from.
    float hasA = step(0.0, min(min(from.x, from.y), min(1.0 - from.x, 1.0 - from.y)));
    float hasB = step(0.0, min(min(to.x, to.y), min(1.0 - to.x, 1.0 - to.y)));
    float share = hasA > hasB ? 0.0 : (hasB > hasA ? 1.0 : TIME);
    vec3 off = abs(a - b);
    float apart = max(off.r, max(off.g, off.b));
    // Where the two disagree a mix would be a ghost of both: the nearer one it is.
    vec3 moved = mix(mix(a, b, step(0.5, share)), mix(a, b, share), smoothstep(0.30, 0.10, apart));
    float lost = hasA + hasB < 1.5 ? 0.0 : smoothstep(0.09, 0.18, guess.z);
    fragColor = vec4(mix(moved, still, max(cut, lost)), 1.0);
}
