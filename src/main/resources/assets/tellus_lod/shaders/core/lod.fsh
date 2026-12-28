#version 150

uniform vec3 LodRange;
uniform vec4 LodFogColor;

in vec4 vertexColor;
in float flatDistance;
in float depthW;

out vec4 fragColor;

void main() {
    // Near the camera the game's own chunks are.
    if (flatDistance < LodRange.x) discard;
    // 2^24 blocks is past the farthest corner there is.
    gl_FragDepth = clamp(log2(max(depthW, 1.0)) / 24.0, 0.0, 1.0);
    float fog = smoothstep(LodRange.y, LodRange.z, flatDistance);
    fragColor = vec4(mix(vertexColor.rgb, LodFogColor.rgb, fog), 1.0);
}
