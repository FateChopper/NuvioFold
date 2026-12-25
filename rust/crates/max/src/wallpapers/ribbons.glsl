uniform float mixed;
// Broad satin ribbons that turn over as they cross the page.
vec4 scene(vec2 p) {
    float across = p.x / window.x;
    float down = p.y / window.y;
    float bend = push(p) * 26.0 * density / window.y + tilt.x * (across - 0.5) * 0.10;
    vec3 light = accent * 0.10 * fades(-3.0 * length(vec2(across - 0.80 - 0.10 * sin(time * 0.21), (down - 0.05) * window.y / window.x)))
        + other * 0.07 * fades(-3.4 * length(vec2(across - 0.12 - 0.08 * sin(time * 0.17 + 2.0), (down - 0.92) * window.y / window.x)));
    for (int i = 0; i < 5; i++) {
        float n = float(i);
        float t = time * (0.20 + 0.035 * n);
        float middle = 0.16 + 0.17 * n
            + 0.085 * sin(across * (3.0 + 0.45 * n) + t + n * 1.9)
            + 0.035 * sin(across * (6.8 - 0.5 * n) - t * 1.4 + n * 2.6) + bend * (1.0 + 0.2 * n);
        // Nothing of a ribbon reaches further than this.
        if (abs(down - middle) > 0.32) continue;
        float turn = across * (3.7 - 0.35 * n) - t * 0.9 + n * 2.2 + 0.6 * sin(across * 2.0 + t * 0.7);
        float face = cos(turn);
        float wide = 0.012 + 0.075 * abs(face);
        float v = (down - middle) / wide;
        float far = abs(v);
        vec3 hue = mix(accent, other, clamp(mixed * mod(n, 2.0) + (0.25 + 0.25 * sin(across * 4.0 + n + t)) * (1.0 - mixed), 0.0, 1.0));
        float halo = fades(-max(far - 1.0, 0.0) * wide * 26.0) * 0.045;
        if ((far - 1.0) * wide * window.y > 9.0 * density) {
            light += hue * halo;
            continue;
        }
        float edge = 0.75 * density / (wide * window.y);
        float inside = 1.0 - smoothstep(1.0 - edge, 1.0 + edge, far);
        // Satin: a soft gleam that slides over the cloth as it turns, and threads along it.
        float gleam = fades(-7.0 * (v - 0.75 * sin(turn)) * (v - 0.75 * sin(turn)));
        float thread = 0.93 + 0.07 * sin(v * 46.0 * (0.3 + abs(face)));
        float body = (0.10 + 0.42 * gleam * (0.35 + 0.65 * abs(face))) * thread * (face > 0.0 ? 1.0 : 0.62);
        float rim = fades(-abs(far - 1.0) * wide * window.y / (1.1 * density)) * 0.36;
        light = light * (1.0 - 0.72 * inside) + hue * (inside * body + halo) + mix(hue, vec3(1.0), 0.45) * rim * (0.4 + 0.6 * gleam);
    }
    return page(light, p);
}
