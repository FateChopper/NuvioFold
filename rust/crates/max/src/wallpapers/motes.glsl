uniform vec4 specks[18];
// Specks of light that rise. Drawn over some of the scenes. Where each is, its size and its light come from [specks].
vec3 motes(vec2 p) {
    float sum = 0.0;
    for (int i = 0; i < 18; i++) {
        vec2 to = p - specks[i].xy;
        float reach = specks[i].z + 0.7;
        float far = dot(to, to);
        if (far >= reach * reach) continue;
        sum += specks[i].w * (1.0 - smoothstep(specks[i].z - 0.7, reach, sqrt(far)));
    }
    return vec3(sum);
}
