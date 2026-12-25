uniform vec4 parts[16];
uniform vec3 tints[16];
// Lights far out of focus, that rise slowly. Where each is, its size and edge come from [parts], its light from [tints].
vec4 scene(vec2 p) {
    vec3 light = other * 0.10 * (0.5 + 0.5 * sin(p.x / window.x * 3.0 + time * 0.13)) * p.y / window.y;
    for (int i = 0; i < 16; i++) {
        vec2 to = (p - parts[i].xy) / parts[i].z;
        float far = dot(to, to);
        if (far >= 1.0) continue;
        float inside = 1.0 - smoothstep(1.0 - parts[i].w, 1.0, sqrt(far));
        light += tints[i] * inside * (0.055 + 0.075 * far * far);
    }
    return page(light, p);
}
