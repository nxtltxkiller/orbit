#version 330

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

in float sphericalVertexDistance;
in float cylindricalVertexDistance;
in vec3 skyDir;

out vec4 fragColor;

// NTx Dark Emo sky: a gradient dome instead of one flat colour. Deep violet-blue overhead, a rose glow at the horizon,
// following the game's own sky colour (bright by day, deep violet at night), then the game's horizon fog on top.
void main() {
    vec3 base = ColorModulator.rgb;
    float lum = clamp(dot(base, vec3(0.30, 0.59, 0.11)) * 1.6, 0.0, 1.0);
    float h = clamp(normalize(skyDir).y, 0.0, 1.0);
    vec3 zenith  = mix(vec3(0.05, 0.03, 0.12), vec3(0.16, 0.22, 0.55), lum);
    vec3 horizon = mix(vec3(0.24, 0.10, 0.28), vec3(0.92, 0.58, 0.68), lum);
    vec3 col = mix(horizon, zenith, pow(h, 0.55));
    col = mix(col, base, 0.20);
    fragColor = apply_fog(vec4(col, ColorModulator.a), sphericalVertexDistance, cylindricalVertexDistance, 0.0, FogSkyEnd, FogSkyEnd, FogSkyEnd, FogColor);
}
