// Searchlights through drifting haze.
vec4 scene(vec2 p) {
    vec2 q = p / window.y;
    float wide = window.x / window.y;
    float t = time * 0.16;
    float haze = 0.62 + 0.20 * sin(q.x * 6.0 + t * 2.0 + 1.8 * sin(q.y * 4.0 - t)) + 0.18 * sin(q.y * 9.0 - t * 3.0 + 2.2 * sin(q.x * 5.0 + t * 1.4));
    vec3 light = other * 0.10 * smoothstep(0.55, 1.05, q.y) * haze;
    for (int i = 0; i < 5; i++) {
        float n = float(i);
        vec2 foot = vec2(wide * (0.06 + 0.22 * n), 1.02);
        float lean = 0.40 * sin(time * (0.27 - 0.028 * n) + n * 2.1) + (n - 2.0) * 0.12 + tilt.x * 0.12;
        vec2 way = vec2(sin(lean), -cos(lean));
        vec2 to = q - foot;
        float along = dot(to, way);
        float side = abs(to.x * way.y - to.y * way.x);
        float spread = 0.008 + 0.085 * max(along, 0.0);
        float beam = fades(-side * side / (spread * spread)) * smoothstep(0.0, 0.05, along) * fades(-along * 0.7);
        float core = fades(-side / (0.18 * spread)) * 0.5;
        float dust = 0.90 + 0.10 * sin(along * 23.0 - time * 0.9 + 2.0 * sin(along * 9.0 + n));
        light += mix(accent, other, mod(n, 2.0)) * beam * (0.52 + core * 0.6) * haze * dust;
        light += accent * 0.20 * fades(-dot(to, to) / 0.004);
    }
    return page(light, p);
}
