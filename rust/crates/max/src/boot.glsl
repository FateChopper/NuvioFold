// The NUVIO MAX mark: a play shape cut from one sheet of glass, and its start-up animation.
// boot.rs adds the first lines, which differ between versions of OpenGL. Premultiplied and transparent outside the glass.
uniform vec2 uCenter;  // the shape's origin, in pixels
uniform float uHeight;   // of the window, in pixels: OpenGL counts from the bottom
uniform float uUnit;      // pixels per unit; the glass is 1.916 units tall and 1.705 wide, from x = -0.805
uniform float uTime;     // seconds since the start; from 1.5 on it rests
uniform vec3 uColor[6]; // from the back to the tip, sRGB

const float Size = 1.08;
const float Corner = 0.17;
const vec2 Middle = vec2(-0.18, 0.0);

float sat(float x) { return clamp(x, 0.0, 1.0); }
float spring(float t) { return t <= 0.0 ? 0.0 : 1.0 - exp(-7.0 * t) * cos(9.0 * t); }
float quint(float a, float b, float t) { float x = sat((t - a) / (b - a)); return x * x * x * (x * (x * 6.0 - 15.0) + 10.0); }
float outQuart(float a, float b, float t) { float x = 1.0 - sat((t - a) / (b - a)); return 1.0 - x * x * x * x; }

// Signed distance to the rounded triangle, negative inside.
float shape(vec2 point) {
    vec2 p = vec2(point.x - Middle.x, abs(point.y));
    float h = (Size - Corner) * 0.5;
    float inside = max(-p.x - h, p.x * 0.5 + p.y * 0.8660254 - h);
    if (inside < 0.0) return inside - Corner;
    vec2 a = vec2(-h, h * 1.7320508);
    vec2 e = vec2(3.0 * h, -a.y);
    vec2 w = p - a;
    vec2 slope = w - e * sat(dot(w, e) / dot(e, e));
    vec2 back = vec2(p.x + h, max(w.y, 0.0));
    return min(length(slope), length(back)) - Corner;
}

vec3 linear(vec3 c) { return c * c; }

vec3 ramp(float u) {
    vec3 c = mix(linear(uColor[0]), linear(uColor[1]), smoothstep(0.0, 0.20, u));
    c = mix(c, linear(uColor[2]), smoothstep(0.16, 0.46, u));
    c = mix(c, linear(uColor[3]), smoothstep(0.42, 0.70, u));
    c = mix(c, linear(uColor[4]), smoothstep(0.66, 0.88, u));
    return mix(c, linear(uColor[5]), smoothstep(0.86, 1.02, u));
}

// The coloured light behind the glass.
vec3 behind(vec2 p) {
    float flow = 1.0 - quint(0.15, 1.05, uTime);
    float u = dot(p, vec2(0.93, 0.37)) * 0.60 + 0.50 + flow * 0.35;
    return ramp(u) * (1.0 - 0.25 * smoothstep(0.1, 1.1, length(p - vec2(-0.2, -0.25))));
}

void main() {
    vec2 pixel = vec2(gl_FragCoord.x, uHeight - gl_FragCoord.y);
    float scale = mix(0.86, 1.0, spring(uTime - 0.05));
    vec2 p = (pixel - uCenter) / uUnit / scale;
    float d = shape(p);
    float cover = sat(0.5 - d * scale * uUnit);
    if (cover <= 0.0) { color = vec4(0.0); return; }

    const vec2 Dx = vec2(0.028, 0.0);
    const vec2 Dy = vec2(0.0, 0.028);
    vec2 out_ = normalize(vec2(shape(p + Dx) - shape(p - Dx), shape(p + Dy) - shape(p - Dy)) + 1e-6);

    // The rounded lip bends what is behind it, each colour a little differently.
    float lip = 1.0 - sat(-d / (0.155 * mix(0.25, 1.0, outQuart(0.1, 0.9, uTime))));
    vec2 bend = out_ * lip * lip * 0.62;
    vec3 c = vec3(behind(p - bend * 0.88).r, behind(p - bend).g, behind(p - bend * 1.14).b);

    // Colour runs from the back to the tip behind a bright front.
    float along = p.x + 0.72;
    float fill = quint(0.0, 0.5, uTime - along * 0.38);
    float gap = (along - (uTime - 0.22) / 0.38) * 5.0;
    float front = uTime < 2.0 ? exp(-gap * gap) * sat(uTime * 5.0) : 0.0;
    c = c * fill + vec3(0.6, 0.8, 1.0) * front * 0.5;

    // Light from the top left: shade on the lip, light gathered on the far side, one crisp highlight, a hairline edge.
    float facing = dot(out_, vec2(-0.5547, -0.8321));
    float lit = sat(facing);
    float far = sat(-facing);
    c *= 1.0 - 0.42 * lip * sat(0.4 - facing * 0.6) * (1.0 - lip * 0.5);
    c += c * lip * lip * lip * far * 1.1;
    vec2 corner = p - vec2(-0.62, -0.72);
    float band = smoothstep(0.56, 0.62, lip) * (1.0 - smoothstep(0.74, 0.80, lip));
    c += vec3(0.95, 0.98, 1.0) * band * pow(lit, 1.5) * exp(-dot(corner, corner) * 3.2) * 0.95;
    float width = max(0.0055, 0.9 / uUnit);
    float hair = (d + width * 1.3) / width;
    c += vec3(1.0) * exp(-hair * hair) * (0.16 + 0.95 * pow(lit, 1.6) + 0.60 * pow(far, 2.6));

    // One pass of light once the glass is whole.
    float sweep = dot(p, vec2(0.8660, 0.5)) - mix(-1.6, 1.9, quint(0.45, 1.45, uTime));
    c += vec3(0.80, 0.90, 1.0) * 0.50 * exp(-sweep * sweep * 70.0) * (1.0 - lip * 0.5);

    // Before the colour arrives only the outline is there, drawn from the back to the tip.
    float turn = abs(atan(-p.y, Middle.x - p.x)) / 3.14159265;
    float drawn = quint(0.0, 0.55, uTime) * 1.15;
    float edge = exp(-(d + 0.010) * (d + 0.010) * 9000.0) * sat((drawn - turn) * 8.0);
    c = max(c, vec3(0.75, 0.88, 1.0) * edge * (1.0 - fill));
    float alpha = cover * max(edge, sat(fill + front * 0.6));

    c = c / (1.0 + max(c - 0.85, 0.0) * 0.7);
    vec3 srgb = sqrt(clamp(c, 0.0, 1.0));
    // A touch of noise, so the soft colours don't band.
    srgb = clamp(srgb + (fract(sin(dot(pixel, vec2(12.9898, 78.233))) * 43758.5453) - 0.5) / 255.0, 0.0, 1.0);
    color = vec4(srgb * alpha, alpha);
}
