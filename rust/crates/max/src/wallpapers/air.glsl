// A theme's own light: two broad ones that fold into each other, one far and one near. Nothing in it has an edge, so it
// never competes with the posters over it. The phone app has the same one (SkinWallpaper.kt), so a change belongs in both.
uniform vec2 size;
uniform vec2 window;
uniform float density;
uniform float time;
uniform vec2 tilt;
uniform vec2 touched;
uniform float ripple;
uniform vec3 accent;
uniform vec3 other;
// Which way the light lies, how much of it fits on the page, and where it begins.
uniform vec4 lie;

vec2 folded(vec2 q, float t) {
    q += 0.34 * sin(q.yx * vec2(1.7, 1.3) + vec2(t, -0.8 * t));
    return q + 0.20 * sin(q.yx * vec2(2.9, 2.3) + vec2(-1.3 * t, t) + 1.7);
}

float swell(vec2 q, vec2 way, float t) {
    float s = 0.5 + 0.5 * sin(dot(q, way) + t);
    return s * s;
}

void main() {
    vec2 p = gl_FragCoord.xy * window / size;
    vec2 q = p / min(window.x, window.y);
    if (ripple < 1.0) {
        // A click sends one soft wave through it.
        float away = distance(p, touched) / density;
        q += 0.06 * (1.0 - ripple) * exp(-min(away / 220.0, 60.0)) * sin(13.5 * ripple - away / 60.0);
    }
    float t = time * 0.30;
    vec2 far = folded(q * lie.z + tilt * vec2(0.03, -0.03) + lie.w, t * 0.7);
    vec2 near = folded(q * lie.z * 0.8 + tilt * vec2(0.10, -0.10) - lie.w, -t);
    vec3 light = accent * 0.55 * swell(far, lie.xy, t) + other * 0.45 * swell(near, vec2(-lie.y, lie.x) * 0.8 + lie.xy * 0.4, 2.0 - 1.2 * t);
    // Most of it is at the top, where there are few words.
    light *= 1.0 - 0.45 * smoothstep(0.1, 0.9, p.y / window.y);
    color = vec4(min(light, 1.0), 1.0);
}
