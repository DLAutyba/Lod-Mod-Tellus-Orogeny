#version 150

uniform vec3 LodRange;
uniform vec4 LodFogColor;
uniform vec2 LodHaze;

in vec4 vertexColor;
in float flatDistance;
in float depthW;

out vec4 fragColor;

void main() {
    // 2^24 blocks is past the farthest corner there is.
    gl_FragDepth = clamp(log2(max(depthW, 1.0)) / 24.0, 0.0, 1.0);
    float fog = smoothstep(LodRange.y, LodRange.z, flatDistance);
    // The air between: far land pales and turns to the colour of the horizon. LodHaze: how far to most of it, how much.
    float air = LodHaze.y * (1.0 - exp(-flatDistance / LodHaze.x));
    fragColor = vec4(mix(vertexColor.rgb, LodFogColor.rgb, max(fog, air)), 1.0);
}
