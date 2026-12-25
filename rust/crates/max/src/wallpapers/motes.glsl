// Specks of light that rise. Drawn over some of the scenes.
vec3 motes(vec2 p) {
    float sum = 0.0;
    for (int i = 0; i < 18; i++) {
        float n = float(i);
        vec2 h = hash(n + 41.0);
        float near = fract(h.x * 9.7 + h.y * 3.1);
        float climb = window.y;
        vec2 at = vec2(h.x * window.x + sin(time * 0.6 + n) * 9.0 * density, climb - mod(h.y * climb + time * (5.0 + 12.0 * near) * density, climb));
        float size = (0.8 + near * 1.8) * density;
        float shown = (0.6 + 0.4 * sin(time * (1.1 + near) + n * 2.0)) * smoothstep(0.0, 0.1, at.y / climb) * smoothstep(1.0, 0.9, at.y / climb);
        sum += (0.16 + 0.34 * near) * shown * (1.0 - smoothstep(size - 0.7, size + 0.7, distance(p, at)));
    }
    return vec3(sum);
}
