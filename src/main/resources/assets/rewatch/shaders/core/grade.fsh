#version 150

// ReWatch colour grade, applied to the finished picture: exposure and white balance, the three colour wheels
// (lift for shadows, gamma for midtones, gain for highlights), contrast, saturation, up to two LUTs and a vignette.

uniform sampler2D SceneSampler;
uniform sampler2D LutA;
uniform sampler2D LutB;
uniform float Exposure;      // a multiplier: 2 ^ stops
uniform vec3 WhiteBalance;   // per-channel multipliers, overall brightness kept
uniform vec3 Lift;
uniform vec3 Gamma;          // per-channel exponents' inverses (1 = unchanged)
uniform vec3 Gain;
uniform float Contrast;
uniform float Saturation;
uniform float Vignette;
uniform float Aspect;
uniform float LutSizeA;
uniform float LutSizeB;
uniform float LutWeightA;
uniform float LutWeightB;

in vec2 texCoord;

out vec4 fragColor;

const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);

/** Looks a colour up in a LUT laid out as a strip of blue slices, each slice red across and green down. */
vec3 lut(sampler2D table, float size, vec3 c) {
    vec3 p = clamp(c, 0.0, 1.0) * (size - 1.0);
    float slice = floor(p.b);
    float next = min(slice + 1.0, size - 1.0);
    float f = p.b - slice;
    vec2 inSlice = vec2(p.r + 0.5, p.g + 0.5);
    vec2 a = vec2((slice * size + inSlice.x) / (size * size), inSlice.y / size);
    vec2 b = vec2((next * size + inSlice.x) / (size * size), inSlice.y / size);
    return mix(texture(table, a).rgb, texture(table, b).rgb, f);
}

void main() {
    vec3 c = texture(SceneSampler, texCoord).rgb;
    c *= Exposure * WhiteBalance;
    c *= Gain;
    c += Lift * (1.0 - c);
    c = pow(max(c, vec3(0.0)), Gamma);
    c = (c - 0.45) * Contrast + 0.45;
    float l = dot(c, LUMA);
    c = mix(vec3(l), c, Saturation);
    c = clamp(c, 0.0, 1.0);
    if (LutWeightA > 0.0) {
        c = mix(c, lut(LutA, LutSizeA, c), LutWeightA);
    }
    if (LutWeightB > 0.0) {
        c = mix(c, lut(LutB, LutSizeB, c), LutWeightB);
    }
    if (Vignette > 0.0) {
        vec2 d = (texCoord - 0.5) * vec2(Aspect, 1.0);
        float v = length(d) / length(vec2(Aspect, 1.0) * 0.5);
        c *= 1.0 - Vignette * smoothstep(0.35, 1.05, v) * 0.85;
    }
    fragColor = vec4(c, 1.0);
}
