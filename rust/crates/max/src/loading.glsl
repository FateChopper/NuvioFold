// The loading animations. One shader draws them all: `uKind` says which.
// 1 pane, 2 glass ring, 3 liquid, 4 tiles, 5 bars, 6 orbit, 7 film reel, 8 thin line. boot.rs adds the first lines, which differ between versions of OpenGL.
// Premultiplied, and transparent around the shape. Everything stays within one unit of the centre.
uniform vec2 uCenter;  // in pixels, from the top left
uniform float uHeight; // of the window, in pixels: OpenGL counts from the bottom
uniform float uUnit;   // pixels per unit
uniform float uTime;   // seconds since it appeared
uniform float uKind;
uniform float uShow;   // 0 hidden, 1 fully there
uniform vec3 uA;       // the two colours, sRGB
uniform vec3 uB;

const float Turn = 6.2831853;

float sat(float x) { return clamp(x, 0.0, 1.0); }
// A light that runs, `after` radians ago: it comes softly and fades slowly.
float trail(float after, float fading) { return max(exp(-after * fading), smoothstep(Turn - 0.35, Turn, after)); }
float bell(float x, float width) { return exp(-x * x / (width * width)); }
vec2 rotate(vec2 p, float by) { float s = sin(by), c = cos(by); return vec2(c * p.x - s * p.y, s * p.x + c * p.y); }

// The logo's rounded play shape.
float play(vec2 p) {
    p = vec2(p.x + 0.12, abs(p.y));
    const float Corner = 0.13;
    const float H = 0.315;
    float inside = max(-p.x - H, p.x * 0.5 + p.y * 0.8660254 - H);
    if (inside < 0.0) return inside - Corner;
    vec2 a = vec2(-H, H * 1.7320508);
    vec2 e = vec2(3.0 * H, -a.y);
    vec2 w = p - a;
    vec2 slope = w - e * sat(dot(w, e) / dot(e, e));
    vec2 back = vec2(p.x + H, max(w.y, 0.0));
    return min(length(slope), length(back)) - Corner;
}

// Turns fast, then gathers itself, over and over.
float winding() { return uTime * 1.7 + 0.75 * sin(uTime * 1.7); }

float reel(vec2 p) {
    float r = length(p);
    p = rotate(p, -winding());
    float a = atan(p.y, p.x);
    a = (fract(a / Turn * 5.0) - 0.5) * Turn / 5.0;
    float hole = length(vec2(cos(a), sin(a)) * r - vec2(0.47, 0.0)) - 0.175;
    return max(max(r - 0.80, 0.085 - r), -hole);
}

float tall(float i) {
    float s = sin(uTime * 4.3 - i * 0.95) * 0.62 + sin(uTime * 2.7 + i * 1.7) * 0.38;
    return 0.10 + 0.50 * (0.5 + 0.5 * s) * (1.0 - 0.10 * (i - 2.0) * (i - 2.0));
}

// How high each of the nine tiles jumps. The jump runs from corner to corner.
float jump(vec2 cell) {
    float order = cell.x + cell.y;
    float beat = fract(uTime * 0.62 - order * 0.085);
    return bell(beat - 0.22, 0.13);
}

float tile(vec2 p, vec2 cell) {
    float up = jump(cell);
    vec2 q = p - (cell - 1.0) * 0.46 + vec2(0.0, up * 0.13);
    vec2 side = abs(q) - 0.115 + 0.03 * up;
    return length(max(side, 0.0)) + min(max(side.x, side.y), 0.0) - 0.07;
}

float tiles(vec2 p) {
    vec2 cell = clamp(floor(p / 0.46 + 1.5), 0.0, 2.0);
    // One that jumped reaches into the place above its own.
    return min(tile(p, cell), tile(p, min(cell + vec2(0.0, 1.0), 2.0)));
}

float bars(vec2 p) {
    float d = 9.0;
    for (int n = 0; n < 5; n++) {
        float i = float(n);
        vec2 q = vec2(p.x - (i - 2.0) * 0.31, abs(p.y));
        q.y = max(q.y - tall(i), 0.0);
        d = min(d, length(q) - 0.105);
    }
    return d;
}

// Signed distance to the glass, negative inside.
float solid(vec2 p) {
    if (uKind < 1.5) return play(p);
    if (uKind < 2.5) return abs(length(p) - 0.66) - 0.085;
    if (uKind < 3.5) return length(p) - 0.70;
    if (uKind < 4.5) return tiles(p);
    if (uKind < 5.5) return bars(p);
    return reel(p);
}

vec3 tone(float u) {
    vec3 a = uA * uA, b = uB * uB;
    return mix(a, b, 0.5 - 0.5 * cos(u * Turn * 0.5));
}

// The coloured light behind the glass.
vec3 behind(vec2 p) {
    if (uKind < 1.5) {
        // Colour runs from the back to the tip and drains again, while a light runs around the edge.
        float along = p.x * 0.80 + 0.50 + p.y * 0.12;
        float level = 1.25 * (0.5 - 0.5 * cos(uTime * 1.5)) - 0.12;
        float front = along - level - 0.02 * sin(p.y * 9.0 + uTime * 4.0);
        vec3 light = tone(p.x * 0.7 + p.y * 0.35 + 0.55);
        vec3 c = light * (0.08 + 1.05 * smoothstep(0.05, -0.05, front)) + (light + 0.4) * bell(front, 0.05) * 0.6;
        float after = mod(uTime * 2.6 - atan(p.y, p.x + 0.12), Turn);
        return c + (light + 0.7) * trail(after, 2.2) * bell(play(p) + 0.03, 0.05) * 1.6;
    }
    if (uKind < 2.5) {
        vec3 light = tone(0.5) * 0.10;
        float a = atan(p.y, p.x);
        for (int n = 0; n < 2; n++) {
            float i = float(n);
            float head = uTime * 2.6 + 0.9 * sin(uTime * 1.6 + i) + i * 3.1;
            float after = mod(head - a, Turn);
            light += tone(i) * trail(after, 1.2) * 1.25;
            light += (tone(i) + 0.6) * bell(length(p - 0.66 * vec2(cos(head), sin(head))), 0.085) * 1.5;
        }
        return light;
    }
    if (uKind < 3.5) {
        // The drop is carried along, so what is in it leans and waves.
        vec2 q = rotate(p, 0.42 * sin(uTime * 2.2));
        float level = 0.72 - 1.40 * (0.5 - 0.5 * cos(uTime * 1.1));
        float swell = 0.045 * sin(q.x * 6.0 + uTime * 5.0) + 0.028 * sin(q.x * 11.0 - uTime * 6.3);
        float depth = q.y - level - swell;
        vec3 light = tone(q.x * 0.5 + q.y * 0.5 + 0.5 + 0.12 * sin(uTime));
        vec3 far = light * 0.45 * smoothstep(-0.02, 0.02, q.y - level + swell * 1.4 + 0.05);
        return max(far, light * (0.07 + 1.05 * smoothstep(-0.015, 0.015, depth))) + (light + 0.35) * bell(depth, 0.03) * 0.8;
    }
    if (uKind < 4.5) {
        vec2 cell = clamp(floor(p / 0.46 + 1.5), 0.0, 2.0);
        vec2 below = min(cell + vec2(0.0, 1.0), 2.0);
        if (tile(p, below) < tile(p, cell)) cell = below;
        return tone((cell.x + cell.y) * 0.25) * (0.42 + 1.0 * jump(cell));
    }
    if (uKind < 5.5) {
        float bar = floor(p.x / 0.31 + 2.5);
        float full = sat(1.0 - abs(p.y) / (tall(bar) + 0.105));
        return tone(bar * 0.25) * (0.55 + 0.75 * full);
    }
    vec2 q = rotate(p, -winding());
    float sweep = 0.5 + 0.5 * sin(atan(q.y, q.x) * 2.0 + length(p) * 2.0);
    return tone(sweep) * (0.45 + 0.75 * sweep);
}

vec4 glass(vec2 p) {
    float d = solid(p);
    float cover = sat(0.5 - d * uUnit);
    vec2 dx = vec2(0.012, 0.0), dy = vec2(0.0, 0.012);
    vec2 out_ = normalize(vec2(solid(p + dx) - solid(p - dx), solid(p + dy) - solid(p - dy)) + 1e-6);
    float thick = uKind < 1.5 ? 0.16 : uKind > 2.5 && uKind < 3.5 ? 0.20 : 0.085;
    float lip = 1.0 - sat(-d / thick);
    vec2 bend = out_ * lip * lip * 0.16;
    vec3 c = vec3(behind(p - bend * 0.8).r, behind(p - bend).g, behind(p - bend * 1.2).b);
    float facing = dot(out_, vec2(-0.5547, -0.8321));
    float lit = sat(facing), far = sat(-facing);
    c *= 1.0 - 0.35 * lip * sat(0.4 - facing * 0.6) * (1.0 - lip * 0.5);
    c += c * lip * lip * far * 0.9;
    c += vec3(0.95, 0.98, 1.0) * smoothstep(0.45, 0.60, lip) * (1.0 - smoothstep(0.70, 0.86, lip)) * pow(lit, 2.5) * 0.55;
    float width = max(0.010, 0.9 / uUnit);
    float hair = (d + width * 1.2) / width;
    c += exp(-hair * hair) * (0.12 + 0.75 * pow(lit, 1.5) + 0.45 * pow(far, 2.5));
    // Clear glass where no light is behind it.
    float body = sat(0.30 + max(c.r, max(c.g, c.b)) * 1.3);
    c = c / (1.0 + max(c - 0.85, 0.0) * 0.7);
    vec4 made = vec4(sqrt(clamp(c, 0.0, 1.0)), 1.0) * body * cover;
    // Its light on what lies around it.
    vec3 halo = behind(p * min(1.0, 0.66 / max(length(p), 0.01))) * 0.20 * exp(-max(d, 0.0) * 9.0) * sat(1.35 - length(p));
    made.rgb += sqrt(clamp(halo, 0.0, 1.0)) * 0.55 * (1.0 - made.a);
    return made;
}

// Three lights on tilted paths around a small bright middle. They pass behind it and in front of it.
vec4 orbit(vec2 p) {
    vec3 c = (tone(0.5) + 0.35) * bell(length(p), 0.10 + 0.012 * sin(uTime * 3.0)) + tone(0.5) * bell(length(p), 0.30) * 0.35;
    for (int n = 0; n < 3; n++) {
        float i = float(n);
        vec2 q = rotate(p, i * Turn / 6.0 + 0.35 * uTime);
        q.y /= 0.36;
        float r = length(q), a = atan(q.y, q.x);
        float head = uTime * 3.0 + i * Turn / 3.0;
        // Distances across the path in the picture's own size, though it is seen from the side.
        float across = (r - 0.82) * mix(1.0, 0.36, abs(sin(a)));
        float near = 0.62 + 0.38 * sin(a);
        float after = mod(head - a, Turn);
        vec3 light = tone(i * 0.5);
        c += light * bell(across, 0.012) * 0.10;
        c += light * bell(across, 0.024) * exp(-after * 1.5) * near * 1.3;
        vec2 bead = 0.82 * vec2(cos(head), sin(head));
        float size = mix(0.045, 0.075, 0.5 + 0.5 * sin(head));
        vec2 off = (q - bead) * vec2(1.0, 0.36);
        c += (light + 0.9) * bell(length(off), size) * mix(0.55, 1.2, 0.5 + 0.5 * sin(head)) + light * bell(length(off), size * 3.0) * 0.35;
    }
    return vec4(sqrt(clamp(c, 0.0, 1.0)), sat(max(c.r, max(c.g, c.b)) * 1.2));
}

// One line of light that stretches while it runs from side to side.
vec4 thread(vec2 p) {
    float t = uTime * 2.1;
    float middle = 0.52 * sin(t), reach = 0.10 + 0.30 * cos(t) * cos(t);
    float x = max(abs(p.x - middle) - reach, 0.0);
    float line = max(0.016, 1.2 / uUnit);
    vec3 light = tone(p.x * 0.6 + 0.5);
    float core = bell(length(vec2(x, p.y)), line);
    float rail = bell(length(vec2(max(abs(p.x) - 0.92, 0.0), p.y)), line * 0.7);
    vec3 c = (light + 0.45) * core + light * bell(length(vec2(x * 0.6, p.y)), 0.09) * 0.40 + rail * 0.10;
    return vec4(sqrt(clamp(c, 0.0, 1.0)), sat(core + rail * 0.2 + bell(length(vec2(x * 0.6, p.y)), 0.09) * 0.3));
}

void main() {
    vec2 p = (vec2(gl_FragCoord.x, uHeight - gl_FragCoord.y) - uCenter) / uUnit;
    p /= mix(0.82, 1.0, uShow);
    vec4 made = uKind < 5.5 || (uKind > 6.5 && uKind < 7.5) ? glass(p) : uKind < 6.5 ? orbit(p) : thread(p);
    made *= uShow * smoothstep(1.25, 1.02, length(p));
    color = made + vec4(vec3((fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453) - 0.5) / 255.0) * made.a, 0.0);
}
