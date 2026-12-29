#version 150

in vec3 Position;
in vec4 Color;
in vec2 UV0;

uniform sampler2D Sampler2;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 TileOffset;
uniform vec3 LodRange;
uniform float LodCurve;

out vec4 vertexColor;
out vec3 bare;
out vec2 sprite;
out vec3 place;
out float flatDistance;
out float depthW;

void main() {
    sprite = UV0;
    place = Position; // (from the square's corner, which lies on whole blocks: a block is one unit)
    vec3 pos = Position + TileOffset;
    // Near the camera the game's own chunks come over this. Under them it lies a little lower, so that it does not stick
    // out, and where a chunk is not there yet there is land and no hole. It comes up again while still under them: where
    // it shows, a ramp here tilts every top, and the land looks like roof tiles.
    pos.y -= 12.0 * (1.0 - smoothstep(LodRange.x * 0.6, LodRange.x * 0.9, length(pos.xz)));
    flatDistance = length(pos.xz);
    // The land bends away as on a globe: LodCurve is one over twice its radius.
    pos.y -= flatDistance * flatDistance * LodCurve;
    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);
    // Depth is written by its logarithm (hundreds of kilometres do not fit the usual way), so nothing is cut here.
    depthW = 1.0 + gl_Position.w;
    gl_Position.z = 0.0;
    // The light of the game for land under the open sky: night, storms, lightning and night vision, as its own blocks.
    vec3 light = texture(Sampler2, vec2(0.5 / 16.0, 15.0 / 16.0)).rgb;
    vertexColor = vec4(Color.rgb * light, 1.0);
    bare = Color.a * light; // (of use on the sides of grass alone)
}
