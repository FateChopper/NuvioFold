#if __VERSION__ >= 130
#define PICK texture
#else
#define PICK texture2D
#endif
uniform sampler2D uFrame;
uniform vec2 uSize;
uniform vec3 uRows[3];

vec3 light(vec3 c) {
    return mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(0.04045, c));
}

vec3 stored(vec3 c) {
    c = clamp(c, 0.0, 1.0);
    return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(0.0031308, c));
}

void main() {
    vec3 c = light(PICK(uFrame, gl_FragCoord.xy / uSize).rgb);
    c = stored(vec3(dot(uRows[0], c), dot(uRows[1], c), dot(uRows[2], c)));
    color = vec4(c, 1.0);
}
