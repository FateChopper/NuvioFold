// Soft cookies that turn, raised a little and lit from above.
vec4 scene(vec2 p) {
    float small = min(window.x, window.y);
    vec3 light = vec3(0.0);
    for (int i = 0; i < 5; i++) {
        float n = float(i);
        vec2 place = i == 0 ? vec2(0.92, 0.10) : i == 1 ? vec2(0.04, 0.40) : i == 2 ? vec2(0.86, 0.84) : i == 3 ? vec2(0.44, 0.66) : vec2(0.34, 0.06);
        float size = small * (i == 0 ? 0.36 : i == 1 ? 0.25 : i == 2 ? 0.34 : i == 3 ? 0.14 : 0.12);
        float bumps = i == 0 ? 9.0 : i == 1 ? 4.0 : i == 2 ? 12.0 : i == 3 ? 6.0 : 8.0;
        vec2 to = p - place * window - vec2(tilt.x, -tilt.y) * size * 0.16 - vec2(0.0, sin(time * (0.33 - 0.04 * n) + n * 2.0) * 14.0 * density);
        float turn = time * (mod(n, 2.0) < 0.5 ? 0.085 : -0.065);
        float far = length(to);
        float angle = atan(to.y, to.x) + turn;
        float outline = size * (1.0 + (0.30 / (bumps + 1.0) + 0.035) * cos(angle * bumps) + 0.02 * sin(time * 0.9 + n)) + push(p) * 9.0 * density;
        float in_ = outline - far;
        float inside = smoothstep(-0.7 * density, 0.7 * density, in_);
        vec2 out_ = to / max(far, 1.0);
        float lit = dot(out_, vec2(-0.55, -0.83));
        float edge = fades(-max(in_, 0.0) / (16.0 * density));
        vec3 hue = mix(other, accent, 0.16 + 0.10 * n / 4.0);
        vec3 face = hue * (0.30 - 0.16 * dot(to, vec2(0.4, 0.9)) / size) + mix(hue, accent, 0.6) * edge * (0.07 + 0.34 * max(lit, 0.0));
        float shade = fades(-max(-in_, 0.0) / (22.0 * density)) * 0.35 * (1.0 - inside);
        light = light * (1.0 - max(inside, shade)) + face * inside;
    }
    return page(light, p);
}
