// The finished background: the art with depth, seen by an eye that never quite stands still, under one soft light.
// Positions run from the top left, from 0 to 1.
uniform vec2 size;
uniform vec2 window;
uniform float time;
// Where the eye is. It wanders by itself, and leans after the mouse or the focus.
uniform vec2 eye;
uniform sampler2D artA;
uniform sampler2D artB;
// The art out of focus. Its alpha says how near a place is.
uniform sampler2D softA;
uniform sampler2D softB;
uniform float shown;
// 1 on a slow card: the art glides as one, without depth.
uniform float flat_;
// The theme's own moving light, small and out of focus.
uniform sampler2D air;
uniform float airy;
// 0 where the art is the page, 1 behind posters and words.
uniform float calm;
uniform float plain;
uniform float bright;
uniform vec3 sky;
uniform vec3 ground;

vec2 fill(vec2 at) {
    vec2 scale = window / vec2(16.0, 9.0);
    vec2 whole = vec2(16.0, 9.0) * max(scale.x, scale.y);
    return (at * window - (window - whole) * 0.5) / whole;
}

// The lower part lies under the shelves, so it is out of focus even where the art is the page.
float focus(vec2 at) {
    return clamp(max(calm, smoothstep(0.46, 0.80, at.y)), 0.0, 1.0);
}

vec3 seen(sampler2D art, sampler2D soft, vec2 at, float out_of_focus) {
    vec2 to = at - eye * 0.5;
    if (flat_ < 0.5) {
        float near = TEX(soft, at).a;
        // All of it glides, and what is near glides furthest.
        to = at - eye * (0.25 + 0.65 * near);
        near = TEX(soft, to).a;
        to = at - eye * (0.25 + 0.65 * near);
        // What is far away, such as sky, smoke and water, flows a little.
        float far = 1.0 - near;
        to += far * far * 0.0052 * vec2(sin(to.y * 11.0 + time * 0.62) + sin(to.x * 7.0 - time * 0.44), sin(to.x * 9.0 + time * 0.53));
    }
    vec3 blurred = TEX(soft, to).rgb;
    if (out_of_focus > 0.97) return blurred;
    return mix(TEX_SOFT(art, to, out_of_focus * 3.0).rgb, blurred, out_of_focus * out_of_focus);
}

void main() {
    vec2 at = gl_FragCoord.xy / size;
    vec3 page = mix(sky, ground, at.y);
    if (plain < 0.5) {
        // Enlarged enough that its edges never come into view, and breathing.
        vec2 uv = (fill(at) - 0.5) / (1.157 + 0.020 * sin(time * 0.19)) + 0.5;
        float out_of_focus = focus(at);
        page = shown < 0.999 ? seen(artA, softA, uv, out_of_focus) : vec3(0.0);
        if (shown > 0.001) page = mix(page, seen(artB, softB, uv, out_of_focus), shown);
    }
    // One light passes slowly over the picture, as from a window or a fire.
    vec2 from = vec2(0.66 + 0.26 * sin(time * 0.30) + eye.x * 2.0, 0.30 + 0.17 * cos(time * 0.37) + eye.y * 2.0);
    vec2 to = (at - from) * vec2(window.x / window.y, 1.0);
    float lit = exp(-2.6 * dot(to, to));
    if (bright < 0.5) {
        page *= mix(0.72 + 0.46 * lit, 0.50 + 0.22 * lit, calm);
        vec3 haze = TEX_SOFT(air, at, 1.5).rgb * airy;
        page += haze * (1.0 - page);
    } else {
        page = mix(page, vec3(1.0), 0.10 * lit);
    }
    // A grain finer than one step of colour, against bands.
    float grain = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) - 0.5;
    color = vec4(clamp(page + grain / 255.0, 0.0, 1.0), 1.0);
}
