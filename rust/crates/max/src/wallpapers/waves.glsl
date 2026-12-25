// Living water: swells with a bright crest, light that sinks into them, brighter on the side that faces it.
vec4 scene(vec2 p) {
    float across = p.x / window.x;
    float shove = push(p) * 22.0 * density;
    vec3 light = accent * 0.05 * (1.0 - p.y / window.y);
    for (int i = 0; i < 5; i++) {
        float n = float(i);
        float way = mod(n, 2.0) < 0.5 ? 1.0 : -1.0;
        float t = time * (0.30 + 0.07 * n) * way;
        float top = window.y * (0.24 + 0.145 * n);
        float high = window.y * (0.020 + 0.006 * n);
        float level = top + tilt.x * (across - 0.5) * window.y * (0.10 + 0.02 * n) + shove;
        // Above the highest swell there is nothing of this one.
        if (p.y < level - 1.6 * high - 8.0 * density) continue;
        float a = across * (4.2 + n * 0.9) + t * 2.0 + n * 1.4;
        float b = across * (9.0 - n) - t * 1.3 + n;
        float under = p.y - level - high * sin(a) - high * 0.6 * sin(b);
        if (under < -8.0 * density) continue;
        // The side of a swell that faces the light is brighter.
        float face = 0.5 - 0.5 * (cos(a) * 0.7 + cos(b) * 0.5);
        float inside = smoothstep(-0.7, 0.7, under);
        float sink = fades(-max(under, 0.0) / (0.11 * window.y));
        vec3 hue = mix(accent, other, 0.16 * n);
        light = light * (1.0 - 0.55 * inside) + hue * inside * (0.025 + sink * (0.07 + 0.14 * face));
        if (under > 70.0 * density) continue;
        float crest = fades(-abs(under) / (1.1 * density));
        light += mix(hue, vec3(1.0), 0.6) * crest * (0.18 + 0.40 * face);
        light += hue * 0.10 * inside * fades(-max(under, 0.0) / (10.0 * density));
    }
    return page(light, p);
}
