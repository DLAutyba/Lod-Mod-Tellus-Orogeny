#version 150

uniform vec3 LodRange;
uniform vec4 LodFogColor;

in vec4 vertexColor;
in float flatDistance;

out vec4 fragColor;

void main() {
    // Near the camera the game's own chunks are.
    if (flatDistance < LodRange.x) discard;
    float fog = smoothstep(LodRange.y, LodRange.z, flatDistance);
    fragColor = vec4(mix(vertexColor.rgb, LodFogColor.rgb, fog), 1.0);
}
