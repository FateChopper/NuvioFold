// The pictures between two frames of a film, worked out by looking for where every spot moves. Desktop's version of
// `motion.glsl` on phones and TVs. `src/motion/draw.rs` runs the steps.
//
// Both frames are made small and grey. From coarse to fine, every spot of the first frame looks for the shift that
// brings it to where it is in the second. For the time asked for, every spot of the new picture then finds the shift
// that passes through it, and the full frames are moved along that and mixed. Where nothing fits, as behind something
// that has moved, the nearer frame is shown as it is, and at a cut all of it is.
//
// The alpha of a frame says how much of a subtitle lies on it. Those spots take no part in the search, and stay still.
//
// Shifts are in fractions of the picture, from the first frame to the second.

in vec2 at;

uniform sampler2D BEFORE;
uniform sampler2D AFTER;
uniform sampler2D GUESS;
uniform sampler2D WHOLE;
uniform float TIME;

const vec3 LIGHTNESS = vec3(0.2126, 0.7152, 0.0722);

// How badly the surroundings of this spot of the first frame fit the second when they move by `shift`.
float misfit(vec2 shift, vec2 px, int reach) {
    float sum = 0.0;
    float seen = 0.0;
    for (int y = -reach; y <= reach; y++) for (int x = -reach; x <= reach; x++) {
        vec2 spot = at + vec2(x, y) * px;
        vec2 a = textureLod(BEFORE, spot, 0.0).rg;
        vec2 b = textureLod(AFTER, spot + shift, 0.0).rg;
        float weight = (1.0 - a.g) * (1.0 - b.g);
        sum += weight * abs(a.r - b.r);
        seen += weight;
    }
    return sum / max(seen, 1.0);
}

//!STEP Marks
// Whether subtitles are marked at all, in one pixel: where the marking doesn't work, everything is.
void main() {
    float marked = 0.0;
    for (int y = 0; y < 12; y++) for (int x = 0; x < 20; x++) {
        marked += step(0.99, textureLod(BEFORE, (vec2(x, y) + 0.5) / vec2(20.0, 12.0), 0.0).a);
    }
    color = vec4(step(marked, 235.0), 0.0, 0.0, 1.0);
}

//!STEP Grey
// A small frame: lightness, and how much of a subtitle is on it. BEFORE has its smaller versions with it.
void main() {
    vec2 px = 1.0 / vec2(textureSize(AFTER, 0));
    float level = max(log2(float(textureSize(BEFORE, 0).x) * px.x) - 1.0, 0.0);
    vec4 sum = vec4(0.0);
    for (int i = 0; i < 4; i++) sum += textureLod(BEFORE, at + px * (vec2(i % 2, i / 2) - 0.5) * 0.5, level) * 0.25;
    color = vec4(dot(sum.rgb, LIGHTNESS), sum.a * textureLod(WHOLE, vec2(0.5), 0.0).r, 0.0, 1.0);
}

//!STEP Half
void main() {
    color = textureLod(BEFORE, at, 0.0);
}

//!STEP Coarse
// The first guess, on the smallest frames: every shift up to an eighth of their width.
void main() {
    vec2 px = 1.0 / vec2(textureSize(BEFORE, 0));
    vec2 best = vec2(0.0);
    float least = misfit(best, px, 1) - 0.004;
    for (int y = -5; y <= 5; y++) for (int x = -7; x <= 7; x++) {
        vec2 shift = vec2(x, y) * px;
        float bad = misfit(shift, px, 1) + 0.0009 * length(vec2(x, y));
        if (bad < least) { least = bad; best = shift; }
    }
    color = vec4(best, least, 1.0);
}

//!STEP Finer
// A better one from the coarser: the best of the guesses around, then the shifts close to it.
void main() {
    vec2 px = 1.0 / vec2(textureSize(BEFORE, 0));
    vec2 wide = 1.0 / vec2(textureSize(GUESS, 0));
    vec2 near = textureLod(GUESS, at, 0.0).xy;
    vec2 best = near;
    float least = misfit(near, px, 2) - 0.002;
    for (int i = 0; i < 9; i++) {
        vec2 shift = i == 4 ? vec2(0.0) : textureLod(GUESS, at + (vec2(i % 3, i / 3) - 1.0) * wide, 0.0).xy;
        float bad = misfit(shift, px, 2) + 0.0008 * length((shift - near) / px);
        if (bad < least) { least = bad; best = shift; }
    }
    vec2 middle = best;
    for (int y = -2; y <= 2; y++) for (int x = -2; x <= 2; x++) {
        if (x == 0 && y == 0) continue;
        vec2 shift = middle + vec2(x, y) * px * 0.5;
        float bad = misfit(shift, px, 2) + 0.0004 * length(vec2(x, y));
        if (bad < least) { least = bad; best = shift; }
    }
    color = vec4(best, max(least, 0.0), 1.0);
}

//!STEP Exact
// The last guess, to less than the half pixel it was looked for in: a large screen shows every small frame's pixel as
// eight of its own. How the misfit rises on both sides tells where between them it is least.
void main() {
    vec2 px = 1.0 / vec2(textureSize(BEFORE, 0));
    vec3 guess = textureLod(GUESS, at, 0.0).xyz;
    float here = misfit(guess.xy, px, 2);
    vec2 off = vec2(0.0);
    for (int i = 0; i < 2; i++) {
        vec2 by = (i == 0 ? vec2(0.5, 0.0) : vec2(0.0, 0.5)) * px;
        float less = misfit(guess.xy - by, px, 2);
        float more = misfit(guess.xy + by, px, 2);
        float rise = max(less, more) - here;
        // Without any detail there is nothing to go by.
        if (rise > 0.002) off += by * clamp(0.5 * (less - more) / rise, -0.5, 0.5);
    }
    color = vec4(guess.xy + off, guess.z, 1.0);
}

//!STEP Settle
// Takes out the odd ones: of the nine shifts around, the one closest to all others.
void main() {
    vec2 px = 1.0 / vec2(textureSize(GUESS, 0));
    vec3 all[9];
    for (int i = 0; i < 9; i++) all[i] = textureLod(GUESS, at + (vec2(i % 3, i / 3) - 1.0) * px, 0.0).xyz;
    vec3 best = all[4];
    float least = 1e9;
    for (int i = 0; i < 9; i++) {
        float far = i == 4 ? -0.0005 : 0.0;
        for (int j = 0; j < 9; j++) far += length(all[i].xy - all[j].xy);
        if (far < least) { least = far; best = all[i]; }
    }
    color = vec4(best, 1.0);
}

//!STEP Whole
// How well the frames fit each other as a whole, in one pixel: at a cut they don't. Beside it, whether subtitles are
// marked in the second.
void main() {
    float sum = 0.0;
    for (int y = 0; y < 12; y++) for (int x = 0; x < 20; x++) {
        vec2 spot = (vec2(x, y) + 0.5) / vec2(20.0, 12.0);
        sum += min(textureLod(GUESS, spot, 0.0).z, 0.15);
    }
    color = vec4(sum / 240.0, textureLod(AFTER, vec2(0.5), 0.0).r, 0.0, 1.0);
}

//!STEP Through
// The shifts seen from the picture in between: for every spot, the one of those around that passes through it at TIME.
void main() {
    vec2 px = 1.0 / vec2(textureSize(BEFORE, 0));
    vec2 here = textureLod(GUESS, at, 0.0).xy;
    vec2 best = here;
    float least = 1e9;
    for (int i = 0; i < 26; i++) {
        vec2 shift = here;
        if (i == 1) shift = textureLod(GUESS, at - here * TIME, 0.0).xy;
        if (i > 1) {
            float turn = 0.7853982 * float(i - 2) + 0.39 * float((i - 2) / 8);
            float reach = i < 10 ? 3.0 : (i < 18 ? 9.0 : 22.0);
            shift = textureLod(GUESS, at + vec2(cos(turn), sin(turn)) * reach * px, 0.0).xy;
        }
        vec2 from = at - shift * TIME;
        // What starts there has to come by here.
        vec3 there = textureLod(GUESS, from, 0.0).xyz;
        float bad = 0.012 * min(length((there.xy - shift) / px), 10.0);
        for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
            vec2 by = vec2(x, y) * px;
            vec2 a = textureLod(BEFORE, from + by, 0.0).rg;
            vec2 b = textureLod(AFTER, from + shift + by, 0.0).rg;
            bad += (1.0 - a.g) * (1.0 - b.g) * abs(a.r - b.r) / 9.0;
        }
        if (bad < least) { least = bad; best = shift; }
    }
    color = vec4(best, least, 1.0);
}

//!STEP Between
// The full picture at TIME between the frames: 0 is the first, 1 the second.
float inside(vec2 spot) {
    return step(0.0, min(min(spot.x, spot.y), min(1.0 - spot.x, 1.0 - spot.y)));
}

void main() {
    vec4 still = TIME < 0.5 ? textureLod(BEFORE, at, 0.0) : textureLod(AFTER, at, 0.0);
    vec2 whole = textureLod(WHOLE, vec2(0.5), 0.0).rg;
    vec3 guess = textureLod(GUESS, at, 0.0).xyz;
    vec2 from = at - guess.xy * TIME;
    vec2 to = at + guess.xy * (1.0 - TIME);
    vec4 a = textureLod(BEFORE, from, 0.0);
    vec4 b = textureLod(AFTER, to, 0.0);
    // Past the edge there is only one frame to take it from, and the same goes for what a subtitle covers.
    float hasA = inside(from) * step(a.a * whole.g, 0.02);
    float hasB = inside(to) * step(b.a * whole.g, 0.02);
    float share = hasA > hasB ? 0.0 : (hasB > hasA ? 1.0 : TIME);
    vec3 off = abs(a.rgb - b.rgb);
    float apart = max(off.r, max(off.g, off.b));
    // Where the two disagree a mix would be a ghost of both: the nearer one it is.
    vec3 moved = mix(mix(a.rgb, b.rgb, step(0.5, share)), mix(a.rgb, b.rgb, share), smoothstep(0.30, 0.10, apart));
    float lost = hasA + hasB < 1.5 ? step(hasA + hasB, 0.5) : smoothstep(0.09, 0.18, guess.z);
    float cut = smoothstep(0.030, 0.045, whole.r);
    float words = smoothstep(0.0, 0.1, still.a * whole.g);
    color = vec4(mix(moved, still.rgb, max(max(cut, lost), words)), 1.0);
}
