// Drops of liquid glass that melt into each other, with light in them.
vec4 scene(vec2 p) {
    float small = min(window.x, window.y);
    float field = 0.0;
    vec2 slope = vec2(0.0);
    vec3 hue = vec3(0.0);
    vec3 light = vec3(0.0);
    vec2 way = push(p) * 18.0 * density * normalize(p - touched + 0.01);
    for (int i = 0; i < 6; i++) {
        float n = float(i);
        vec2 at = window * (0.5 + vec2(0.47, 0.44) * sin(time * vec2(0.19 - 0.018 * n, 0.15 + 0.012 * n) + vec2(n * 1.7, n * 2.6)))
            + vec2(tilt.x, -tilt.y) * small * (0.02 + 0.012 * n) + way;
        float size = small * (0.17 + 0.05 * mod(n * 3.0, 5.0) / 2.0);
        vec2 to = (p - at) / size;
        float far = dot(to, to) + 0.08;
        float part = 0.42 / (far * far);
        vec3 tone = mix(accent, other, mod(n, 2.0));
        field += part;
        slope -= to * part / far;
        hue += tone * part;
        light += tone * 0.035 * fades(-far * 0.7);
    }
    hue /= field;
    float inside = smoothstep(0.985, 1.015, field);
    float depth = clamp(1.0 - 1.0 / max(field, 0.001), 0.0, 1.0);
    float rim = 1.0 - depth;
    vec2 out_ = -slope / max(length(slope), 0.0001);
    float lamp = max(dot(out_, normalize(vec2(-0.6 + 0.4 * tilt.x, -0.8))), 0.0);
    float answer = max(dot(out_, normalize(vec2(0.6, 0.8))), 0.0);
    float fresnel = rim * rim * rim * rim;
    vec3 glass = hue * (0.05 + 0.30 * fresnel + 0.10 * depth) + mix(hue, vec3(1.0), 0.55) * fresnel * fresnel * (1.3 * lamp * lamp * lamp + 0.5 * answer * answer)
        + hue * 0.20 * answer * rim * depth * 2.0;
    return page(light + glass * inside, p);
}
