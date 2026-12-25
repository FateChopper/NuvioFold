// Curtains of northern light. The motes are drawn over them.
vec4 scene(vec2 p) {
    float across = p.x / min(window.x, window.y) + tilt.x * 0.05;
    float down = p.y / window.y - tilt.y * 0.02;
    vec3 light = vec3(0.0);
    float shove = push(p) * 0.05;
    for (int i = 0; i < 4; i++) {
        float n = float(i);
        float t = time * (0.11 + 0.025 * n);
        float x = across * (1.0 + 0.18 * n) + n * 1.37;
        x += 0.16 * sin(x * 2.3 + t * 1.6) + 0.07 * sin(x * 5.1 - t * 2.1) + shove;
        float foot = 0.40 + 0.15 * n + 0.10 * sin(x * 2.1 + t) + 0.045 * sin(x * 4.7 - t * 1.3);
        float up = foot - down;
        float strong = 0.5 + 0.5 * sin(x * 1.6 + t * 1.3 + n * 2.0);
        float curtain = 0.22 * fades(-abs(up) / 0.10);
        float tall = 0.16 + 0.10 * sin(x * 3.1 - t * 1.1);
        if (up > -0.012 && up < 8.0 * tall) {
            float rays = 0.55 + 0.25 * sin(x * 31.0 + t * 3.0 + 2.0 * sin(x * 7.0 - t)) + 0.20 * sin(x * 73.0 - t * 4.0 + 1.5 * sin(x * 11.0 + t));
            curtain += smoothstep(-0.012, 0.018, up) * fades(-max(up, 0.0) / tall) * rays;
        }
        light += mix(accent, other, clamp(up / 0.30 + 0.15 * n, 0.0, 1.0)) * curtain * (0.10 + 0.24 * strong);
    }
    return page(light, p);
}
