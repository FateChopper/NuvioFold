// A sheet of silk that fills the page, folded and lit from the top left.
vec4 scene(vec2 p) {
    float small = min(window.x, window.y);
    vec2 q = (p - 0.5 * window) / small * 2.1 + tilt * vec2(0.16, -0.16);
    float t = time * 0.17;
    // How q changes with a step right and with a step down is worked out along with it, for the slope of the cloth.
    vec2 right = vec2(1.0, 0.0);
    vec2 below = vec2(0.0, 1.0);
    vec2 a = q.yx * vec2(1.9, 1.5) + vec2(t, -t * 0.8);
    vec2 b = 0.42 * vec2(1.9, 1.5) * cos(a);
    q += 0.42 * sin(a);
    right += b * right.yx;
    below += b * below.yx;
    a = q.yx * vec2(3.7, 3.1) + vec2(-t * 1.2, t * 0.9) + 1.7;
    b = 0.20 * vec2(3.7, 3.1) * cos(a);
    q += 0.20 * sin(a);
    right += b * right.yx;
    below += b * below.yx;
    a = q.yx * vec2(6.1, 5.3) + vec2(t * 1.5, -t) + 0.6;
    b = 0.13 * vec2(6.1, 5.3) * cos(a);
    q += 0.13 * sin(a);
    right += b * right.yx;
    below += b * below.yx;
    vec3 folds = vec3(q.x * 1.9 + q.y * 3.4, q.x * 4.6 - q.y * 2.6 + t * 0.6, q.x * 8.0 + q.y * 9.5);
    float h = dot(sin(folds), vec3(1.0, 0.46, 0.12));
    vec3 turn = cos(folds) * vec3(1.0, 0.46, 0.12);
    vec2 rise = vec2(dot(turn, vec3(1.9, 4.6, 8.0)), dot(turn, vec3(3.4, -2.6, 9.5)));
    vec2 slope = vec2(dot(rise, right), dot(rise, below)) + push(p) * 0.22;
    vec3 normal = normalize(vec3(-slope * 0.42, 1.0));
    float diffuse = max(dot(normal, normalize(vec3(-0.55 + 0.3 * tilt.x, -0.62, 0.55))), 0.0);
    float back = max(dot(normal, normalize(vec3(0.70, 0.55, 0.45))), 0.0);
    float shine = diffuse * diffuse * diffuse;
    shine *= shine * shine;
    vec3 light = mix(other, accent, 0.5 + 0.35 * h / 1.58) * (0.02 + 0.20 * diffuse) + other * 0.13 * back * back
        + mix(accent, vec3(1.0), 0.5) * 0.30 * shine;
    return page(light * (0.60 + 0.22 * smoothstep(-1.4, 0.6, h)), p);
}
