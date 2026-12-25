// Lights far out of focus, that rise slowly.
vec4 scene(vec2 p) {
    float small = min(window.x, window.y);
    vec3 light = other * 0.10 * (0.5 + 0.5 * sin(p.x / window.x * 3.0 + time * 0.13)) * p.y / window.y;
    for (int i = 0; i < 16; i++) {
        float n = float(i);
        vec2 h = hash(n + 3.0);
        float near = fract(h.x * 7.31 + h.y);
        float size = small * (0.035 + 0.115 * near);
        float climb = window.y + size * 2.4;
        vec2 at = vec2(
            h.x * window.x + sin(time * (0.23 + 0.11 * h.y) + n) * 16.0 * density + tilt.x * size * 0.6,
            climb - mod(h.y * climb + time * (7.0 + 15.0 * near) * density, climb) - size * 1.2 - tilt.y * size * 0.4);
        float far = distance(p, at) / size;
        if (far > 1.25) continue;
        float edge = (1.0 + 26.0 * near * near) * density / size;
        float inside = 1.0 - smoothstep(1.0 - edge, 1.0, far);
        float shown = (0.55 + 0.45 * sin(time * (0.4 + 0.3 * h.x) + n * 2.0)) * smoothstep(-size, size, window.y - at.y);
        light += mix(accent, other, h.y) * inside * (0.055 + 0.075 * far * far * far * far) * (0.5 + shown);
    }
    return page(light, p);
}
