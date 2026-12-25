// A sheet of beads that swell where slow waves pass, and around a touch.
vec4 scene(vec2 p) {
    float gap = 26.0 * density;
    vec2 at = p - vec2(tilt.x, -tilt.y) * 8.0 * density;
    float row = floor(at.y / gap);
    float shift = mod(row, 2.0) * 0.5;
    vec2 middle = vec2((floor(at.x / gap - shift) + 0.5 + shift) * gap, (row + 0.5) * gap);
    vec2 u = middle / min(window.x, window.y);
    float wave = 0.5 + 0.25 * (sin(u.x * 5.2 + u.y * 3.1 - time * 0.62) + sin(u.y * 6.4 - u.x * 2.3 + time * 0.47 + 1.8 * sin(u.x * 2.0 + time * 0.2)));
    float swell = wave * wave * wave;
    if (ripple < 1.0) {
        float ring = (distance(middle, touched) - since * 420.0 * density) / (46.0 * density);
        swell = min(swell + (1.0 - ripple) * fades(-ring * ring), 1.25);
    }
    float size = (1.3 + 8.6 * swell) * density;
    vec2 to = (at - middle) / size;
    float far = length(to);
    vec3 light = other * 0.10 * wave * wave;
    if (far >= 1.0) return page(light, p);
    float inside = 1.0 - smoothstep(1.0 - 1.2 * density / size, 1.0, far);
    float high = sqrt(max(1.0 - far * far, 0.0));
    float lit = max(dot(vec3(to, high), normalize(vec3(-0.5 + 0.3 * tilt.x, -0.7, 0.6))), 0.0);
    vec3 hue = mix(other, accent, clamp(swell * 1.1, 0.0, 1.0));
    float shine = lit * lit * lit * lit;
    light += hue * inside * (0.10 + (0.10 + 0.34 * lit) * min(swell * 1.6 + 0.25, 1.0)) + vec3(1.0) * inside * 0.30 * shine * shine * shine * swell;
    return page(light, p);
}
