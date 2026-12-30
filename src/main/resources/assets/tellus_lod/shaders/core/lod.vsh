#version 150

in vec3 Position;
// The colour, and in the fourth byte the material; 128 is added to it for a face of a tree.
in vec4 Color;

uniform sampler2D Sampler2;
// Where on the sheet the picture of each material lies, in 32768ths of it: x in red and green, y in blue and alpha.
uniform sampler2D Sampler3;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 TileOffset;
uniform vec3 LodRange;
uniform float LodCurve;

out vec4 vertexColor;
out vec3 bare;
// (The same over a whole face.)
flat out vec2 sprite;
// 0: plain colour; 1: a picture; 2: a picture with holes, of a plant; 3: the side of grass.
flat out int kind;
flat out int tree;
out vec3 place;
out float flatDistance;
out float depthW;

void main() {
    int code = int(Color.a * 255.0 + 0.5);
    tree = code >= 128 ? 1 : 0;
    int material = code >= 128 ? code - 128 : code;
    // (The numbers are those of Materials.)
    kind = material == 0 ? 0 : material >= 47 && material <= 57 ? 2 : material == 44 || material == 69 ? 3 : 1;
    vec4 spot = floor(texelFetch(Sampler3, ivec2(material, 0), 0) * 255.0 + 0.5);
    sprite = vec2(spot.r * 256.0 + spot.g, spot.b * 256.0 + spot.a) / 32768.0;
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
    // (The side of grass comes unlit: lit here by the way it is turned, as TileMesh lights the other sides.)
    bare = (material == 69 ? 0.72 : 0.55) * light;
    if (kind == 3) vertexColor.rgb *= bare / max(light, vec3(0.001));
}
