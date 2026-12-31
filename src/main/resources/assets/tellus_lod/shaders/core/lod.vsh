#version 150

// Steps from the place of the square; the fourth is the number of that place.
in vec4 Position;
// The colour, and in the fourth byte the material; 128 is added to it for a face of a tree.
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
// The places of the squares: corner and foot, and in the fourth the length of a step sideways.
uniform sampler2D Sampler4;
uniform vec3 LodEyeBig;
uniform vec3 LodEye;
uniform vec3 LodRange;
uniform float LodCurve;

out vec4 vertexColor;
// (The same over a whole face.)
flat out int material;
// Where in the world the square begins, as far as the grain needs it.
flat out vec2 corner;
// 0: plain colour; 1: a picture; 2: a picture with holes, of a plant; 3: the side of grass.
flat out int kind;
flat out int tree;
out vec3 place;
out float flatDistance;

void main() {
    int code = int(Color.a * 255.0 + 0.5);
    tree = code >= 128 ? 1 : 0;
    material = code >= 128 ? code - 128 : code;
    // (The numbers are those of Materials.)
    kind = material == 0 || material == 70 ? 0 : material >= 47 && material <= 57 ? 2 : material == 44 || material == 69 ? 3 : 1;
    int slot = int(Position.w);
    vec4 square = texelFetch(Sampler4, ivec2(slot & 127, slot >> 7), 0);
    // (From the square's corner, which lies on whole blocks: a block is one unit.)
    place = vec3(Position.x * square.w, (Position.y + 32768.0) * 0.125, Position.z * square.w);
    corner = mod(square.xz, 65536.0);
    vec3 pos = (square.xyz - LodEyeBig) - LodEye + place;
    // Near the camera the game's own chunks come over this. Under them it lies a little lower, so that it does not stick
    // out, and where a chunk is not there yet there is land and no hole. It comes up again while still under them: where
    // it shows, a ramp here tilts every top, and the land looks like roof tiles.
    pos.y -= 12.0 * (1.0 - smoothstep(LodRange.x * 0.6, LodRange.x * 0.9, length(pos.xz)));
    flatDistance = length(pos.xz);
    // The land bends away as on a globe: LodCurve is one over twice its radius.
    pos.y -= flatDistance * flatDistance * LodCurve;
    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);
    vertexColor = vec4(Color.rgb, 1.0);
}
