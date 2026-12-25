// A nebula with three depths of stars before it.
float cloud(vec2 q) {
    float sum = 0.0;
    float size = 0.5;
    for (int i = 0; i < 4; i++) {
        q = vec2(0.8 * q.x - 0.6 * q.y, 0.6 * q.x + 0.8 * q.y) * 1.9;
        q += 0.55 * sin(q.yx * 1.3 + float(i) * 1.7);
        sum += size * sin(q.x) * sin(q.y);
        size *= 0.56;
    }
    return sum;
}

vec4 scene(vec2 p) {
    float small = min(window.x, window.y);
    vec2 q = p / small + tilt * vec2(0.03, -0.03);
    float t = time * 0.022;
    float a = cloud(q * 0.8 + vec2(t, -t * 0.6));
    float b = cloud(q * 1.1 + vec2(-t * 0.7, t) + 4.0 + a * 0.35);
    float river = fades(-pow((q.y - 0.25 - 0.45 * q.x + 0.25 * a) * 1.7, 2.0));
    vec3 light = accent * 0.34 * smoothstep(-0.25, 0.75, a) * (0.25 + river) + other * 0.42 * smoothstep(-0.1, 0.8, b) * (0.35 + river);
    // Where the sky is black, its finest cloud changes nothing.
    if (max(light.r, max(light.g, light.b)) > 0.001) light *= 0.50 * smoothstep(-0.55, 0.35, a - b * 0.7) * (0.45 + 0.55 * smoothstep(-0.2, 0.4, cloud(q * 2.3 + a * 0.6 - t)));
    for (int i = 0; i < 3; i++) {
        float n = float(i);
        float gap = (30.0 + 26.0 * n) * density;
        vec2 at = (p + vec2(tilt.x, -tilt.y) * density * (5.0 + 9.0 * n) + vec2(time * density * (0.7 + 0.9 * n), 0.0)) / gap;
        vec2 cell = floor(at);
        vec2 h = hash(dot(mod(cell, 91.0), vec2(1.0, 57.0)) + n * 13.0);
        if (h.x < 0.42) continue;
        vec2 away = (fract(at) - 0.2 - 0.6 * h) * gap / density;
        float far = dot(away, away);
        float big = (0.55 + 0.30 * n) * (0.45 + h.y * h.y);
        if (far > 72.0 * big * big) continue;
        float twinkle = 0.62 + 0.38 * sin(time * (0.9 + 2.1 * h.x) + h.y * 40.0);
        light += twinkle * mix(vec3(1.0), accent, 0.35 * h.y) * (1.1 * fades(-far / (big * big)) + 0.05 * fades(-far / (12.0 * big * big)));
    }
    return page(light, p);
}
