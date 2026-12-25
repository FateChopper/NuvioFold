uniform vec3 sky;
uniform vec3 ground;
// Mountains at dusk, range behind range, with mist in the valleys and a lake that mirrors the sun.
float range(float x, float n) {
    x = x * (1.0 + 0.10 * n) + n * 3.7;
    float a = sin(x * 2.3) + 0.5 * sin(x * 5.1 + 1.0) ;
    float b = abs(sin(x * 4.3 + 0.7 * sin(x * 2.0))) + 0.45 * abs(sin(x * 11.0 + 2.0)) + 0.20 * abs(sin(x * 23.0)) + 0.08 * sin(x * 61.0);
    return 0.45 * a - b;
}

vec4 scene(vec2 p) {
    float small = min(window.x, window.y);
    vec2 q = vec2(p.x / small, p.y / window.y);
    vec2 sun = vec2(0.66 * window.x / small + tilt.x * 0.02, 0.30);
    float shore = 0.80;
    float deep = (q.y - shore) / (1.0 - shore);
    vec3 hue = vec3(0.0);
    // How much of what is behind can still be seen. From the nearest range back, so that nothing hidden is worked out.
    float open = 1.0;
    if (deep < 0.03) {
        for (int i = 0; i < 4; i++) {
            float n = 3.0 - float(i);
            float lift = 0.47 + 0.085 * n + tilt.y * 0.005 * (n + 1.0);
            float high = 0.040 + 0.004 * n;
            if (q.y < lift - 2.41 * high - 0.001) continue;
            float x = q.x + tilt.x * 0.022 * (n + 1.0) + time * 0.0016 * (n + 1.0);
            float under = q.y - lift - high * range(x, n);
            float inside = smoothstep(-0.7 / window.y, 0.7 / window.y, under);
            if (inside <= 0.0) continue;
            float near = (n + 1.0) / 4.0;
            vec3 rock = mix(mix(sky, other, 0.34 - 0.20 * near), ground, 0.30 + 0.55 * near);
            float mist = smoothstep(0.02, 0.17, under) * (0.5 + 0.5 * sin(q.x * 2.4 + time * 0.09 * (n + 1.0) + n * 2.0 + sin(q.x * 5.0 - time * 0.07)));
            rock += other * 0.16 * fades(-under * 90.0) * fades(-abs(q.x - sun.x) * 1.6);
            rock = mix(rock, mix(sky, other, 0.35), mist * 0.32 * (1.15 - near * 0.7));
            hue += rock * inside * open;
            open *= 1.0 - inside;
            if (open <= 0.0) break;
        }
    }
    float disc = 0.0;
    if (deep < 0.03 && open > 0.0) {
        float far = length(vec2(q.x - sun.x, (q.y - sun.y) * window.y / small));
        disc = 1.0 - smoothstep(0.0720, 0.0720 + 1.4 / small, far);
        vec3 dusk = mix(sky, mix(sky, other, 0.55), smoothstep(0.0, 0.46, q.y));
        dusk += other * (0.40 * fades(-far * 3.6) + 0.10 * fades(-far * 1.2));
        if (q.y < 0.45) {
            float streak = sin(q.x * 3.0 + time * 0.05 + 2.0 * sin(q.y * 9.0)) * sin(q.y * 34.0 + 2.0 * sin(q.x * 2.2 - time * 0.04));
            dusk += other * 0.07 * smoothstep(0.2, 1.0, streak) * (1.0 - smoothstep(0.2, 0.45, q.y));
        }
        hue += dusk * open;
    }
    if (deep > 0.0) {
        float wave = sin(q.y * 150.0 / (0.35 + deep) + time * 1.3 + 3.0 * sin(q.x * 6.0 + time * 0.5)) * sin(q.x * 14.0 / (0.3 + deep) - time * 0.7 + q.y * 60.0);
        vec3 lake = mix(mix(sky, other, 0.22), ground, 0.35 + 0.65 * deep);
        float path = fades(-abs(q.x - sun.x + 0.02 * wave) / (0.05 + 0.16 * deep));
        lake += mix(other, vec3(1.0), 0.3) * path * (0.10 + 0.26 * smoothstep(0.1, 0.9, wave)) * (1.0 - 0.5 * deep);
        lake += other * 0.035 * wave;
        lake += accent * 0.10 * abs(push(p));
        hue = mix(hue, lake, smoothstep(0.0, 0.03, deep));
    }
    // Dark enough for white words all over, but for the sun itself.
    hue *= 0.54 - 0.12 * smoothstep(0.35, 0.0, abs(q.y - 0.42));
    hue = mix(hue, mix(other, vec3(1.0), 0.35) * 0.62, 0.8 * disc * open);
    float grain = fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715)))) - 0.5;
    return vec4(vec3(clamp(hue + grain / 255.0, 0.0, 1.0)), 1.0);
}
