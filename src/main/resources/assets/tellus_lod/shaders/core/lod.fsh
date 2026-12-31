#version 150

uniform sampler2D Sampler0;
uniform sampler2D Sampler2;
// Where on the sheet the picture of each material lies, in 32768ths of it: x in red and green, y in blue and alpha.
uniform sampler2D Sampler3;
uniform vec2 LodSprite;
uniform vec2 LodGrass;
uniform vec3 LodRange;
uniform vec4 LodFogColor;
uniform vec2 LodHaze;
uniform float LodRich;
uniform float LodTrees;

in vec4 vertexColor;
flat in int material;
flat in vec2 corner;
flat in int kind;
flat in int tree;
in vec3 place;
in float flatDistance;

out vec4 fragColor;

// A steady number from 0 to 1 for a block of the world.
float speck(vec2 at) {
    ivec2 i = ivec2(floor(at));
    uint h = uint(i.x) * 0x27D4EB2Du ^ uint(i.y) * 0x165667B1u;
    h = (h ^ h >> 15) * 0x2C1B3C6Du;
    return float((h >> 12) & 1023u) / 1023.0;
}

void main() {
    float fog = smoothstep(LodRange.y, LodRange.z, flatDistance);
    // The air between: far land pales and turns to the colour of the horizon. LodHaze: how far to most of it, how much.
    // Toward the horizon it goes over into the sky, or the land ends there as if cut out.
    float air = max(LodHaze.y * (1.0 - exp(-flatDistance / LodHaze.x)),
            min(1.0, 2.0 * LodHaze.y) * smoothstep(20000.0, 160000.0, flatDistance));
    // The light of the game for land under the open sky: night, storms, lightning and night vision, as its own blocks.
    vec3 light = texelFetch(Sampler2, ivec2(0, 15), 0).rgb;
    vec3 colour = vertexColor.rgb * light;
    // (A tree of the far land stands aside where the game has chunks: there it has its own, in other places.)
    if (tree == 1 && flatDistance < LodTrees) discard;
    // Which way the face looks.
    vec3 n = abs(cross(dFdx(place), dFdy(place)));
    n /= max(length(n), 1e-9);
    // Where a block is only a few pixels, the dark sides of the steps make stripes and dirt of a slope: there they are
    // lit more like the tops. (Close by they stay as the game has them.) Blocks to a pixel: 0.3 begins, 1.5 is full.
    float small = smoothstep(0.3, 1.5, min(length(dFdx(place)), length(dFdy(place))));
    float lift = n.y > max(n.x, n.z) || kind == 2 ? 1.0 : mix(1.0, n.x > n.z ? 1.3 : 1.1, small);
    // Which way the face looks tells which two of the three run across its picture. (A plant is two faces from corner to
    // corner: along both, x runs across it.)
    bool plant = kind == 2, level = n.y > max(n.x, n.z);
    vec2 p = plant ? vec2(place.x, -place.y) : level ? place.xz : n.x > n.z ? vec2(place.z, -place.y) : vec2(place.x, -place.y);
    if (kind > 0) {
        vec4 spot = floor(texelFetch(Sampler3, ivec2(material, 0), 0) * 255.0 + 0.5);
        vec2 sprite = vec2(spot.r * 256.0 + spot.g, spot.b * 256.0 + spot.a) / 32768.0;
        // (Taken a little sharper than the pixels ask for. The slopes are of the unbroken coordinate: far off a small copy of the picture is taken, down to its one
        // mean colour, and there is no line where one block ends and the next begins.)
        // (Plants are taken in full, as the game does: in their small copies the black of the holes is mixed in.)
        vec4 texel = plant ? textureLod(Sampler0, sprite + fract(p) * LodSprite, 0.0)
                : textureGrad(Sampler0, sprite + fract(p) * LodSprite, dFdx(p) * LodSprite * 0.7, dFdy(p) * LodSprite * 0.7);
        if (plant && texel.a < 0.5) discard;
        // (Holes in leaves look into the shade of the crown: the same leaves, darker. The colour is in already.)
        colour *= texel.a < 0.5 ? vec3(0.42) : texel.rgb;
        if (kind == 3) {
            vec4 fringe = textureGrad(Sampler0, LodGrass + fract(p) * LodSprite, dFdx(p) * LodSprite * 0.7, dFdy(p) * LodSprite * 0.7);
            // (The side of grass comes unlit: lit here by the way it is turned, as TileMesh lights the other sides.)
            colour = (material == 69 ? 0.72 : 0.55) * light * mix(texel.rgb, vertexColor.rgb * fringe.rgb, fringe.a);
        }
    }
    colour *= lift;
    // (The crowns of the game are darker than the pictures of their leaves: one looks into them, as was measured.)
    if ((material >= 40 && material <= 42) || (material >= 58 && material <= 60)) colour *= 0.83;
    // (Its water lets the bed show through, which takes the blue down to this.)
    if (material == 43 || material == 70) {
        // (Close by only: farther off its depths would turn to mud.)
        float near = 1.0 - smoothstep(300.0, 1500.0, flatDistance);
        colour = mix(colour, mix(colour, vec3(dot(colour, vec3(0.299, 0.587, 0.114))), 0.3) * vec3(1.08, 0.93, 0.83), near);
    }
    // Far off a picture is down to its mean colour, and land of that alone looks smeared. In its place comes a grain:
    // every block of the world a little lighter or darker, and where blocks are less than a pixel, every two by two of
    // them, four by four and so on, so that it is always as fine as the screen shows.
    if (!plant && material != 43 && material != 70) {
        float pixel = max(length(dFdx(p)), length(dFdy(p)));
        float size = max(0.0, log2(pixel * 1.5)), step = exp2(floor(size));
        vec2 at = p + (level ? corner : n.x > n.z ? vec2(corner.y, 0.0) : vec2(corner.x, 0.0));
        float grain = mix(speck(at / step), speck(at / (2.0 * step)), fract(size)) - 0.5;
        colour *= 1.0 + 0.11 * grain * smoothstep(0.1, 0.5, pixel);
    }
    // Far land in richer colours; by the chunks as the game has them, so that no seam shows.
    float rich = mix(1.0, LodRich, smoothstep(LodRange.x, 2.0 * LodRange.x + 64.0, flatDistance));
    colour = clamp(mix(vec3(dot(colour, vec3(0.299, 0.587, 0.114))), colour, rich), 0.0, 1.0);
    fragColor = vec4(mix(colour, LodFogColor.rgb, max(fog, air)), 1.0);
}
