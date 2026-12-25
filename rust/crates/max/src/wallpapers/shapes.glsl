uniform vec4 parts[5];
uniform vec3 forms[5];
// Soft cookies that turn, raised a little and lit from above. Where each is, its size and turn come from [parts]; its bumps, how
// deep they are and how it breathes from [forms].
vec4 scene(vec2 p) {
    vec3 light = vec3(0.0);
    float shove = push(p) * 9.0 * density;
    for (int i = 0; i < 5; i++) {
        float n = float(i);
        vec2 to = p - parts[i].xy;
        float size = parts[i].z;
        float far = length(to);
        if (far > size * (1.02 + forms[i].y) + shove + 140.0 * density) continue;
        float angle = atan(to.y, to.x) + parts[i].w;
        float outline = size * (forms[i].z + forms[i].y * cos(angle * forms[i].x)) + shove;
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
