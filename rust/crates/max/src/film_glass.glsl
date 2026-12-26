#if __VERSION__ >= 130
#define PICK texture
#else
#define PICK texture2D
#endif
// A small, already softened copy of the film's picture.
uniform sampler2D uFilm;
// The part of the window that the copy holds.
uniform vec2 uCopied;
uniform vec2 uMiddle;
uniform vec2 uHalf;
uniform float uHeight;
uniform float uRadius;
uniform float uUnit;
uniform float uShown;

const vec3 EYE = vec3(0.299, 0.587, 0.114);

// How far a point is outside the pane.
float outside(vec2 p) {
    vec2 q = abs(p) - uHalf + uRadius;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - uRadius;
}

vec3 film(vec2 at) {
    vec3 sum = vec3(0.0);
    float all = 0.0;
    for (int i = 0; i < 16; i++) {
        float share = (float(i) + 0.5) / 16.0;
        float turn = float(i) * 2.39996;
        float weight = exp(-2.0 * share);
        vec2 from = at + vec2(cos(turn), sin(turn)) * sqrt(share) * 26.0 * uUnit;
        sum += weight * PICK(uFilm, vec2(from.x, uHeight - from.y) / uCopied).rgb;
        all += weight;
    }
    return sum / all;
}

void main() {
    vec2 at = vec2(gl_FragCoord.x, uHeight - gl_FragCoord.y);
    vec2 p = at - uMiddle;
    float d = outside(p);
    float shadow = 0.34 * (1.0 - smoothstep(-10.0 * uUnit, 26.0 * uUnit, outside(p - vec2(0.0, 7.0 * uUnit))));
    float inside = clamp(0.5 - d, 0.0, 1.0);
    vec3 c = vec3(0.0);
    if (inside > 0.0) {
        vec2 slope = vec2(outside(p + vec2(1.0, 0.0)) - outside(p - vec2(1.0, 0.0)),
                          outside(p + vec2(0.0, 1.0)) - outside(p - vec2(0.0, 1.0)));
        vec2 n = slope / max(length(slope), 0.001);
        // The round edge bends what lies behind it, as a thick pane does.
        float edge = 1.0 - clamp(-d / (15.0 * uUnit), 0.0, 1.0);
        c = film(at + n * edge * edge * 30.0 * uUnit);
        float l = dot(c, EYE);
        c = max(mix(vec3(l), c, 1.45), 0.0);
        // Never so bright that white signs on it get lost, and dark scenes stay dark.
        c *= 0.40 * (1.0 - exp(-l * 3.4)) / max(l, 0.02);
        c = mix(c, vec3(0.075, 0.068, 0.10), 0.26);
        c += 0.035 * (1.0 - smoothstep(-uHalf.y, uHalf.y, p.y));
        // The rim takes its light from the film, most of it from the top left.
        float rim = smoothstep(-2.2 * uUnit, -0.5 * uUnit, d);
        float lit = dot(n, vec2(-0.47, -0.88));
        float strength = 0.13 + 0.50 * pow(max(lit, 0.0), 2.0) + 0.20 * pow(max(-lit, 0.0), 3.0);
        vec3 glow = c / max(max(c.r, max(c.g, c.b)), 0.05);
        c += rim * strength * mix(vec3(1.0), glow, 0.45);
    }
    float a = max(inside, shadow * (1.0 - inside));
    color = vec4(c * inside, a) * uShown;
}
