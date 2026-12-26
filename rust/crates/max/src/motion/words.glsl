//!HOOK OUTPUT
//!BIND HOOKED
//!DESC NUVIO MAX: leaves the alpha to the subtitles that mpv draws next
vec4 hook() {
    return vec4(HOOKED_texOff(0).rgb, 0.0);
}
