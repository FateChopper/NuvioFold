// Ray-traced glass and the light that posters throw on what is around them.
// Every position is in window pixels, from the top left. Rust puts `PASS` and the first lines before this.

#define PI 3.14159265
#define MOST 10

uniform vec2 uWindow;
// The size of the picture this pass draws.
uniform vec2 uOut;
uniform float uUnit;
uniform float uFrame;
uniform sampler2D uSceneA;
uniform sampler2D uSceneB;
uniform sampler2D uSoftA;
uniform sampler2D uSoftB;
uniform float uShown;
uniform float uPlain;
uniform vec3 uBack;
uniform vec3 uBackEnd;
uniform float uVeil;
uniform float uLight;
uniform vec3 uTintA;
uniform vec3 uTintB;
uniform float uLiving;
uniform float uDrift;
// The moving wallpaper, and how much of it shows.
uniform sampler2D uWall;
uniform float uWallShare;
// The frame before this one, from the bottom left.
uniform sampler2D uLast;
uniform sampler2D uEmit;
uniform sampler2D uGather;
// What this drew behind the content last time.
uniform sampler2D uGlow;
// The posters and covers on the page, as they lie: 1 where one is.
uniform sampler2D uCards;
// How far the art behind everything leans, as in main.slint.
uniform vec2 uLean;
uniform float uKeep;
// Higher while the scene changes, when its own difference would look like light.
uniform float uCalm;
uniform float uBounce;
// Reflections and shadows on the page, 0 where the graphics card is too slow for them.
uniform float uPolish;
uniform float uPanes;
uniform vec4 uPane[MOST];
uniform vec4 uPaneMore[MOST];

float noise(vec2 at) {
    return fract(52.9829189 * fract(dot(at + 5.588238 * mod(uFrame, 64.0), vec2(0.06711056, 0.00583715))));
}

float box(vec2 at, vec4 pane, float radius) {
    vec2 half_size = pane.zw * 0.5;
    vec2 q = abs(at - pane.xy - half_size) - half_size + radius;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
}

vec2 cover(vec2 at) {
    // The scenes are 16 to 9 and fill the window from its middle.
    vec2 scale = uWindow / vec2(16.0, 9.0);
    vec2 size = vec2(16.0, 9.0) * max(scale.x, scale.y);
    // main.slint draws them a little larger than the window, and moves them.
    at = (at + uWindow * 0.012 * vec2(1.0 + uLean.x, 1.0 - uLean.y)) / 1.024;
    return (at - (uWindow - size) * 0.5) / size;
}

vec3 blob(vec3 under, vec2 at, vec2 middle, float size, vec3 tint, float strength) {
    float far = length(at - middle) / (size * uWindow.y * 0.5);
    float glow = far < 1.0 ? 0.5 + 0.5 * cos(PI * pow(far, 0.92 - 0.14 * far)) : 0.0;
    return mix(under, tint, glow * strength);
}

/// What lies behind the panes at a place. `soft` is 0 for the sharp picture and 1 for the blurred one.
vec3 behind(vec2 at, float soft) {
    vec2 uv = clamp(cover(at), 0.002, 0.998);
    vec3 sharp = soft < 0.99 ? mix(LOD(uSceneA, uv, soft * 5.0).rgb, LOD(uSceneB, uv, soft * 5.0).rgb, uShown) : vec3(0.0);
    vec3 blurred = mix(LOD(uSoftA, uv, 0.0).rgb, LOD(uSoftB, uv, 0.0).rgb, uShown);
    vec3 scene = mix(sharp, blurred, soft);
    scene = mix(scene, mix(uBack, uBackEnd, clamp(at.y / uWindow.y, 0.0, 1.0)), uPlain);
    if (uLiving > 0.0) {
        float d = radians(uDrift);
        vec2 w = uWindow;
        scene = blob(scene, at, w * vec2(0.10 + 0.09 * sin(d), 0.86 + 0.10 * cos(d * 0.8)), 1.10, uTintA, uLiving * (0.8 + 0.2 * sin(d * 1.7)));
        scene = blob(scene, at, w * vec2(0.88 + 0.09 * sin(d * 0.7 + 1.745), 0.72 + 0.10 * cos(d * 0.56 + 1.222)), 0.95, uTintB, uLiving * (0.8 + 0.2 * sin(d * 1.7 + 2.094)));
        scene = blob(scene, at, w * vec2(0.62 + 0.09 * sin(d * 1.4 + 3.49), 1.02 + 0.10 * cos(d * 1.12 + 2.443)), 0.80, uTintA, uLiving * (0.8 + 0.2 * sin(d * 1.7 + 4.189)));
    }
    if (uWallShare > 0.0) {
        vec4 wall = LOD(uWall, at / uWindow, soft * 5.0);
        scene = mix(scene, wall.rgb, wall.a * uWallShare);
    }
    return mix(scene, uBack, uVeil);
}

vec3 last(vec2 at, float lod) {
    vec2 uv = at / uWindow;
    return LOD(uLast, vec2(uv.x, 1.0 - uv.y), lod).rgb;
}

float inside_any(vec2 at) {
    float in_pane = 0.0;
    for (int i = 0; i < MOST; i++) {
        if (float(i) >= uPanes) break;
        in_pane = max(in_pane, 1.0 - smoothstep(-2.0 * uUnit, 0.0, box(at, uPane[i], uPaneMore[i].x)));
    }
    return in_pane;
}

vec3 light_at(vec2 at) {
    vec3 stored = LOD(uGather, at / uWindow, 0.0).rgb;
    return stored * stored;
}

/// As it is, or darker where white words on it would be hard to read.
vec3 readable(vec3 tint, float most) {
    float bright = dot(tint * tint, vec3(0.2126, 0.7152, 0.0722));
    return uLight > 0.5 ? tint : tint * min(1.0, sqrt(most / max(bright, 0.001)));
}

/// The light on the background as a colour and how much of it covers what is there.
vec4 glow_at(vec2 at) {
    vec3 light = light_at(at) * mix(2.3, 1.2, uLight) * uBounce;
    float strong = max(light.r, max(light.g, light.b));
    return vec4(readable(light / max(strong, 0.001), 0.30), clamp(strong / (strong + 0.55), 0.0, mix(0.72, 0.5, uLight)));
}

#if PASS == 0
// One poster in the picture of what is solid.
uniform vec4 uRect;
uniform vec4 uMore;
void main() {
    vec2 at = gl_FragCoord.xy / uOut * uWindow;
    float there = clamp(0.5 - box(at, uRect, uMore.x) * uOut.x / uWindow.x, 0.0, 1.0);
    if (there <= 0.0) discard;
    color = vec4(there);
}
#elif PASS == 1
// What shines: posters, covers and lit buttons are whatever is brighter than the empty background.
void main() {
    vec2 at = gl_FragCoord.xy / uOut * uWindow;
    vec2 step_ = uWindow / uOut * 0.25;
    vec3 c = (last(at - step_, 1.0) + last(at + step_, 1.0) + last(at + vec2(step_.x, -step_.y), 1.0) + last(at + vec2(-step_.x, step_.y), 1.0)) * 0.25;
    // Without what was added here before, or the light would light itself.
    vec4 glow = LOD(uGlow, at / uWindow, 0.0);
    vec3 base = mix(behind(at, 0.6), glow.rgb, glow.a);
    vec3 more = c - base;
    float top = max(c.r, max(c.g, c.b));
    float low = min(c.r, min(c.g, c.b));
    float vivid = (top - low) / max(top, 0.05);
    // Where much light lies already, a small mistake in that sum would feed on itself until the whole page glows.
    float sure = uCalm + glow.a * 0.28;
    float other = uLight > 0.5 ? max(abs(more.r), max(abs(more.g), abs(more.b))) : max(more.r, max(more.g, more.b));
    float there = smoothstep(0.05 + sure, 0.20 + sure, other);
    // On white, only what has a colour shines.
    if (uLight > 0.5) there *= smoothstep(0.12, 0.34, vivid);
    // A poster is solid, also where it is dark.
    float poster = LOD(uCards, at / uWindow, 1.0).r;
    there = max(there, poster);
    there *= 1.0 - inside_any(at);
    // White letters would wash everything out. Colour is what should travel.
    vec3 shine = c * c * (0.30 + 0.95 * vivid) * (0.45 + 0.55 * poster);
    // What it catches from the others goes on from here, so light bounces again with every frame.
    shine += c * light_at(at) * 0.55 * uBounce;
    color = vec4(shine * there, there);
}
#elif PASS == 2
// Rays in every direction through the picture. Each gathers the light it meets and stops at what is solid.
void main() {
    vec2 here = gl_FragCoord.xy / uOut;
    vec3 sum = vec3(0.0);
    float turn = noise(gl_FragCoord.xy);
    float start = noise(gl_FragCoord.yx + 17.0);
    for (int i = 0; i < RAYS; i++) {
        float angle = (float(i) + turn) / float(RAYS) * 2.0 * PI;
        vec2 way = vec2(cos(angle), sin(angle)) / uOut;
        float far = 0.8 + start;
        float open = 1.0;
        for (int s = 0; s < 9; s++) {
            vec2 at = here + way * far;
            if (at.x < 0.0 || at.y < 0.0 || at.x > 1.0 || at.y > 1.0 || open < 0.04) break;
            vec4 met = LOD(uEmit, at, clamp(log2(far * 0.42), 0.0, 4.0));
            sum += open * met.rgb / (1.0 + far * 0.035);
            open *= 1.0 - met.a;
            far *= 1.55;
        }
    }
    vec3 light = sqrt(sum / float(RAYS));
    vec3 before = LOD(uGather, here, 0.0).rgb;
    light = mix(light, before, uKeep) + (noise(gl_FragCoord.xy + 3.1) - 0.5) / 700.0;
    color = vec4(light, 1.0);
}
#elif PASS == 3
// The light on the background, the shadows on it and what it mirrors. Drawn over the scene, below everything else.

/// How much of a poster lies here.
float solid(vec2 at, float lod) {
    vec2 uv = at / uWindow;
    if (uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0) return 0.0;
    return LOD(uCards, uv, lod).r;
}

/// The share of the lamp that posters hide from here. The ray widens on its way, so shadows are softer farther out.
float shadow(vec2 at) {
    vec2 way = normalize(vec2(-0.42 + 0.16 * sin(radians(uDrift) * 1.3), -1.0));
    float far = (3.0 + 2.0 * noise(gl_FragCoord.xy)) * uUnit;
    float hidden = 0.0;
    for (int i = 0; i < 4; i++) {
        hidden = max(hidden, solid(at + way * far, float(i) * 0.9) * (1.0 - far / (58.0 * uUnit)));
        far *= 2.0;
    }
    return hidden;
}

/// The page is polished: a ray goes up from here until it meets a poster, and brings back what it sees there.
vec4 polished(vec2 at) {
    float far = 0.0;
    float step_ = 12.0 * uUnit;
    for (int i = 0; i < 6; i++) {
        far += step_;
        float met = solid(at - vec2(0.0, far), 0.0);
        if (met > 0.5) {
            // Half the way, again and again, to find its edge.
            float less = far - step_;
            for (int k = 0; k < 3; k++) {
                float middle = (less + far) * 0.5;
                if (solid(at - vec2(0.0, middle), 0.0) > 0.5) far = middle; else less = middle;
            }
            // The farther from the poster, the rougher the page.
            float d = max(far, 0.0) / uUnit;
            float wave = sin(at.y / uUnit * 0.21 + radians(uDrift) * 9.0) * d * 0.05;
            vec2 there = vec2(at.x + wave * uUnit, at.y - far * 2.5 - 3.0 * uUnit);
            if (there.y < 0.0) return vec4(0.0);
            return vec4(last(there, 1.0 + d * 0.045), (0.70 - 0.42 * uLight) * exp(-d / 34.0) * clamp(1.0 - d / 70.0, 0.0, 1.0));
        }
    }
    return vec4(0.0);
}

void main() {
    vec2 at = gl_FragCoord.xy / uOut * uWindow;
    // Nobody sees what lies under a poster.
    if (solid(at, 0.0) > 0.995) { color = vec4(0.0); return; }
    vec4 glow = glow_at(at);
    // Most of the page has no poster above it within reach, which these few places tell.
    bool near = uPolish > 0.0 && solid(at - vec2(0.0, 12.0) * uUnit, 3.0) + solid(at - vec2(0.0, 34.0) * uUnit, 4.0) + solid(at - vec2(0.0, 62.0) * uUnit, 4.0) > 0.01;
    float dark = near ? 0.46 * shadow(at) : 0.0;
    for (int i = 0; i < MOST; i++) {
        if (float(i) >= uPanes) break;
        float far = box(at - vec2(4.0, 9.0) * uUnit, uPane[i], uPaneMore[i].x);
        dark = max(dark, 0.34 * exp(-max(far, 0.0) / (13.0 * uUnit)) * uPaneMore[i].z);
    }
    dark *= 1.0 - 0.75 * uLight;
    float all = glow.a + dark * (1.0 - glow.a);
    vec3 sum = glow.rgb * glow.a;
    if (near) {
        vec4 seen = polished(at);
        sum = mix(sum, readable(seen.rgb, 0.22), seen.a);
        all += (1.0 - all) * seen.a;
    }
    color = vec4(sum / max(all, 0.001), all + (noise(gl_FragCoord.xy) - 0.5) / 255.0);
}
#else
// One pane. A ray goes down into its curved surface, bends, crosses the glass, bends again and lands on what is behind.
uniform vec4 uRect;
uniform vec4 uMore;
uniform vec3 uSurface;
uniform float uClear;

float edge;

/// The height of the glass over its lower face, for a distance inside the outline.
float height(float inside) {
    float t = 1.0 - clamp(inside / edge, 0.0, 1.0);
    return sqrt(max(1.0 - t * t, 0.0)) * edge * 0.85 + 2.0 * uUnit;
}

/// Where a ray lands behind the glass, for one colour of light. The third part is the share that gets through.
vec3 through(vec2 at, vec3 normal, float high, float index) {
    vec3 ray = refract(vec3(0.0, 0.0, -1.0), normal, 1.0 / index);
    float path = 0.0;
    for (int i = 0; i < 3; i++) {
        path = high / max(-ray.z, 0.05);
        at += ray.xy * path;
        vec3 out_ray = refract(ray, vec3(0.0, 0.0, 1.0), index);
        if (dot(out_ray, out_ray) > 0.0) {
            // Free air between the glass and the picture.
            return vec3(at + out_ray.xy * (26.0 * uUnit) / max(-out_ray.z, 0.12), 1.0);
        }
        // All of it is thrown back, up to the top face and down again.
        at += ray.xy * path;
        ray = normalize(vec3(ray.xy * 0.82, ray.z));
    }
    return vec3(at, 0.8);
}

/// What the edge mirrors: the ray runs along the page until it meets something that shines.
vec3 mirrored(vec2 at, vec2 way, float blur) {
    vec3 sum = vec3(0.0);
    float open = 1.0;
    float far = (6.0 + 5.0 * noise(gl_FragCoord.xy)) * uUnit;
    for (int i = 0; i < 7; i++) {
        vec2 place = at + way * far;
        vec2 uv = place / uWindow;
        if (uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0) break;
        if (box(place, uRect, uMore.x) > 1.0) {
            vec4 met = LOD(uEmit, uv, blur);
            float solid = met.a;
            sum += open * solid * last(place, blur + 1.0);
            open *= 1.0 - solid;
        }
        far *= 1.6;
    }
    return sum + open * behind(at + way * 90.0 * uUnit, 1.0) * 0.8;
}

void main() {
    vec2 at = gl_FragCoord.xy / uOut * uWindow;
    float radius = uMore.x;
    float inside = -box(at, uRect, radius);
    float cover_ = clamp(inside + 0.5, 0.0, 1.0);
    if (cover_ <= 0.0) { color = vec4(0.0); return; }
    edge = min(min(uRect.z, uRect.w) * 0.32, (uClear > 0.5 ? 26.0 : 17.0) * uUnit);
    vec2 e = vec2(0.75, 0.0);
    vec2 slope = vec2(0.0);
    float high = height(inside);
    bool flat_ = inside > edge;
    if (!flat_) {
        slope = vec2(height(-box(at + e.xy, uRect, radius)) - height(-box(at - e.xy, uRect, radius)),
                     height(-box(at + e.yx, uRect, radius)) - height(-box(at - e.yx, uRect, radius))) / 1.5;
        slope = clamp(slope, -6.0, 6.0);
    }
    vec3 normal = normalize(vec3(-slope, 1.0));
    float rim = 1.0 - clamp(inside / edge, 0.0, 1.0);
    // Ground glass in the middle, so words stay easy to read, and clear at the edge.
    float soft = uClear > 0.5 ? mix(0.72, 0.0, smoothstep(0.0, 0.5, rim)) : mix(1.0, 0.12, smoothstep(0.0, 0.75, rim));
    vec3 seen;
    if (flat_) {
        seen = behind(at, soft);
    } else {
        // Red, green and blue bend a little differently, which gives the edge its colours.
        vec3 r = through(at, normal, high, 1.46);
        vec3 g = through(at, normal, high, 1.51);
        vec3 b = through(at, normal, high, 1.57);
        seen = vec3(behind(r.xy, soft).r * r.z, behind(g.xy, soft).g * g.z, behind(b.xy, soft).b * b.z);
    }
    // The glass itself holds some light back, less at the thin edge.
    vec3 lit = uLight > 0.5 ? vec3(1.0) : uSurface;
    vec3 result = mix(seen, lit, uMore.y * (1.0 - 0.55 * rim * rim));
    // Light that comes through the page spreads in the glass.
    vec3 near = light_at(at) * uBounce;
    result += near * (0.42 + 0.9 * rim) * (1.0 - 0.7 * uLight);
    if (!flat_) {
        vec3 back = reflect(vec3(0.0, 0.0, -1.0), normal);
        float facing = clamp(normal.z, 0.0, 1.0);
        float fresnel = 0.04 + 0.96 * pow(1.0 - facing, 3.2);
        vec2 way = back.xy / max(length(back.xy), 0.001);
        vec3 mirror = mirrored(at, way, 1.2);
        result = mix(result, mirror * 1.25 + 0.03, clamp(fresnel, 0.0, 0.85));
        // A lamp above the top left corner, that wanders slowly with the lights, and its weaker answer from below.
        float d = radians(uDrift);
        vec3 lamp = normalize(vec3(-0.62 + 0.22 * sin(d * 1.3), -0.70 + 0.12 * cos(d), 0.62));
        vec3 answer = normalize(vec3(0.70 - 0.2 * sin(d * 1.3), 0.66, 0.55));
        float shine = pow(max(dot(back, lamp), 0.0), 14.0) * 0.85 + pow(max(dot(back, answer), 0.0), 18.0) * 0.38;
        result += shine * mix(vec3(1.0), normalize(near + 0.05) * 1.4, 0.35);
    }
    // A hair of light on the very edge, and a sheen from the top left.
    float line = 1.0 - smoothstep(0.0, 1.5 * uUnit, inside);
    vec2 middle = (at - uRect.xy) / uRect.zw;
    result += line * (0.16 + 0.42 * clamp(1.0 - middle.x * 0.6 - middle.y, 0.0, 1.0));
    result += 0.10 * pow(clamp(1.0 - (middle.x * 0.35 + middle.y * 0.9), 0.0, 1.0), 3.0) * (1.0 - uLight);
    result += (noise(gl_FragCoord.xy) - 0.5) / 255.0;
    color = vec4(clamp(result, 0.0, 1.0), cover_);
}
#endif
