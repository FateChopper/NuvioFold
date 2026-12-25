// Before every wallpaper. Rust puts the first lines and a scene after them. The scenes are the phone app's
// (SkinWallpaper.kt), so a change to one belongs in both.
uniform vec2 window;
uniform float density;
uniform float time;
uniform vec2 tilt;
uniform vec2 touched;
uniform float ripple;
uniform float since;
uniform vec3 accent;
uniform vec3 other;

vec2 hash(float n) { return fract(sin(vec2(n * 127.1, n * 311.7) + 0.7) * 43758.5453); }

// exp(x), which some drivers get wrong far below zero.
float fades(float x) { return exp(max(x, -60.0)); }

// How far a touch pushes what is at p, dying away with distance and time.
float push(vec2 p) {
    if (ripple >= 1.0) return 0.0;
    float away = distance(p, touched) / density;
    return (1.0 - ripple) * fades(-1.8 * since - away / 220.0) * sin(9.0 * since - away / 60.0);
}

// Light on the page: never so bright that white words are hard to read, with a grain finer than one step of colour against bands.
vec4 page(vec3 light, vec2 p) {
    float most = max(light.r, max(light.g, light.b)) + 0.0001;
    light *= 0.62 * (1.0 - fades(-most / 0.62)) / most;
    float grain = fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715)))) - 0.5;
    light = clamp(light + grain / 255.0, 0.0, 1.0);
    return vec4(vec3(light), float(max(light.r, max(light.g, light.b))));
}
