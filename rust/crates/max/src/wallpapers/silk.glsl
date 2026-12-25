// A sheet of silk that fills the page, folded and lit from the top left.
float fold(vec2 q, float t) {
    q += 0.42 * sin(q.yx * vec2(1.9, 1.5) + vec2(t, -t * 0.8));
    q += 0.20 * sin(q.yx * vec2(3.7, 3.1) + vec2(-t * 1.2, t * 0.9) + 1.7);
    q += 0.13 * sin(q.yx * vec2(6.1, 5.3) + vec2(t * 1.5, -t) + 0.6);
    return sin(q.x * 1.9 + q.y * 3.4) + 0.46 * sin(q.x * 4.6 - q.y * 2.6 + t * 0.6) + 0.12 * sin(q.x * 8.0 + q.y * 9.5);
}

vec4 scene(vec2 p) {
    float small = min(window.x, window.y);
    vec2 q = (p - 0.5 * window) / small * 2.1 + tilt * vec2(0.16, -0.16);
    float t = time * 0.17;
    float deep = push(p) * 0.22;
    float e = 0.012;
    float h = fold(q, t);
    vec2 slope = vec2(fold(q + vec2(e, 0.0), t) - h, fold(q + vec2(0.0, e), t) - h) / e + deep;
    vec3 normal = normalize(vec3(-slope * 0.42, 1.0));
    float diffuse = max(dot(normal, normalize(vec3(-0.55 + 0.3 * tilt.x, -0.62, 0.55))), 0.0);
    float back = max(dot(normal, normalize(vec3(0.70, 0.55, 0.45))), 0.0);
    float shine = diffuse * diffuse * diffuse;
    shine *= shine * shine;
    vec3 light = mix(other, accent, 0.5 + 0.35 * h / 1.58) * (0.02 + 0.20 * diffuse) + other * 0.13 * back * back
        + mix(accent, vec3(1.0), 0.5) * 0.30 * shine;
    return page(light * (0.60 + 0.22 * smoothstep(-1.4, 0.6, h)), p);
}
