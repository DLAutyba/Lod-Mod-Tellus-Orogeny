#version 150

in vec3 Position;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 TileOffset;
uniform vec3 LodRange;
uniform float LodCurve;

out vec4 vertexColor;
out float flatDistance;
out float depthW;

void main() {
    vec3 pos = Position + TileOffset;
    // Near the camera the game's own chunks come over this. Under them it lies a little lower, so that it does not stick
    // out, and where a chunk is not there yet there is land and no hole.
    pos.y -= 12.0 * (1.0 - smoothstep(LodRange.x, LodRange.x * 2.0 + 1.0, length(pos.xz)));
    flatDistance = length(pos.xz);
    // The land bends away as on a globe: LodCurve is one over twice its radius.
    pos.y -= flatDistance * flatDistance * LodCurve;
    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);
    // Depth is written by its logarithm (hundreds of kilometres do not fit the usual way), so nothing is cut here.
    depthW = 1.0 + gl_Position.w;
    gl_Position.z = 0.0;
    vertexColor = Color;
}
