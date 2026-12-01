#version 150

// ReWatch depth of field. A single-pass "scatter as gather" blur: every pixel gathers samples on a golden-angle
// spiral, and a sample counts if its own blur circle is big enough to reach this pixel. Samples behind the pixel may
// not spread further than twice the pixel's own blur, so a sharp subject keeps its edges while a blurry foreground
// still spills over what is behind it.

uniform sampler2D SceneSampler;
uniform sampler2D DepthSampler;
uniform mat4 InvProj;
uniform vec2 TexelSize;
uniform float FocusFixed;   // the focus known ahead, 1 / blocks
uniform float FocusCentre;  // how much of the focus comes from the middle of the picture (autofocus)
uniform float BlurScale;    // blur radius in pixels per dioptre of focus error
uniform float MaxBlur;      // largest blur radius, in pixels
uniform float RadiusStep;   // spiral spacing: smaller is smoother and slower

in vec2 texCoord;

out vec4 fragColor;

const float GOLDEN_ANGLE = 2.39996323;

/** 1 / distance from the camera, in blocks; 0 for the sky. */
float inverseDistance(vec2 uv) {
    float z = texture(DepthSampler, uv).r;
    if (z >= 0.999999) {
        return 0.0;
    }
    vec4 v = InvProj * vec4(uv * 2.0 - 1.0, z * 2.0 - 1.0, 1.0);
    return abs(v.w) / max(length(v.xyz), 1e-6);
}

float focusInverse() {
    if (FocusCentre <= 0.0) {
        return FocusFixed;
    }
    // A few samples around the middle, so one thin thing (a fence post) does not throw the focus.
    float c = inverseDistance(vec2(0.5, 0.5)) * 2.0
        + inverseDistance(vec2(0.47, 0.5)) + inverseDistance(vec2(0.53, 0.5))
        + inverseDistance(vec2(0.5, 0.47)) + inverseDistance(vec2(0.5, 0.53));
    return FocusFixed + FocusCentre * c / 6.0;
}

float blurRadius(float inv, float focus) {
    return min(MaxBlur, BlurScale * abs(focus - inv));
}

void main() {
    float focus = focusInverse();
    float centreInv = inverseDistance(texCoord);
    float centreSize = blurRadius(centreInv, focus);
    vec3 color = texture(SceneSampler, texCoord).rgb;
    float total = 1.0;
    float radius = RadiusStep;
    float angle = 0.0;
    for (int i = 0; i < 1024; i++) {
        if (radius >= MaxBlur) {
            break;
        }
        vec2 uv = texCoord + vec2(cos(angle), sin(angle)) * TexelSize * radius;
        vec3 sampleColor = texture(SceneSampler, uv).rgb;
        float sampleInv = inverseDistance(uv);
        float sampleSize = blurRadius(sampleInv, focus);
        if (sampleInv < centreInv) {
            // Further away than this pixel: it cannot spread over it much.
            sampleSize = clamp(sampleSize, 0.0, centreSize * 2.0);
        }
        float m = smoothstep(radius - 0.5, radius + 0.5, sampleSize);
        color += mix(color / total, sampleColor, m);
        total += 1.0;
        radius += RadiusStep / radius;
        angle += GOLDEN_ANGLE;
    }
    fragColor = vec4(color / total, 1.0);
}
