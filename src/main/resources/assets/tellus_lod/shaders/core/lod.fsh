#version 150

uniform sampler2D Sampler0;
uniform vec2 LodSprite;
uniform vec2 LodGrass;
uniform vec3 LodRange;
uniform vec4 LodFogColor;
uniform vec2 LodHaze;
uniform float LodRich;
uniform float LodTrees;

in vec4 vertexColor;
in vec3 bare;
flat in vec2 sprite;
flat in int kind;
flat in int tree;
in vec3 place;
in float flatDistance;
in float depthW;

out vec4 fragColor;

void main() {
    // 2^24 blocks is past the farthest corner there is.
    gl_FragDepth = clamp(log2(max(depthW, 1.0)) / 24.0, 0.0, 1.0);
    float fog = smoothstep(LodRange.y, LodRange.z, flatDistance);
    // The air between: far land pales and turns to the colour of the horizon. LodHaze: how far to most of it, how much.
    float air = LodHaze.y * (1.0 - exp(-flatDistance / LodHaze.x));
    vec3 colour = vertexColor.rgb;
    // (A tree of the far land stands aside where the game has chunks: there it has its own, in other places.)
    if (tree == 1 && flatDistance < LodTrees) discard;
    // Which way the face looks.
    vec3 n = abs(cross(dFdx(place), dFdy(place)));
    n /= max(length(n), 1e-9);
    // Where a block is only a few pixels, the dark sides of the steps make stripes and dirt of a slope: there they are
    // lit more like the tops. (Close by they stay as the game has them.) Blocks to a pixel: 0.3 begins, 1.5 is full.
    float small = smoothstep(0.3, 1.5, min(length(dFdx(place)), length(dFdy(place))));
    float lift = n.y > max(n.x, n.z) || kind == 2 ? 1.0 : mix(1.0, n.x > n.z ? 1.3 : 1.1, small);
    if (kind > 0) {
        // Which way the face looks tells which two of the three run across its picture.
        // (A plant is two faces from corner to corner: along both, x runs across the picture.)
        bool plant = kind == 2;
        vec2 p = plant ? vec2(place.x, -place.y) : n.y > max(n.x, n.z) ? place.xz : n.x > n.z ? vec2(place.z, -place.y) : vec2(place.x, -place.y);
        // (The slopes are of the unbroken coordinate: far off a small copy of the picture is taken, down to its one
        // mean colour, and there is no line where one block ends and the next begins.)
        vec4 texel = textureGrad(Sampler0, sprite + fract(p) * LodSprite, dFdx(p) * LodSprite, dFdy(p) * LodSprite);
        if (plant && texel.a < 0.5) discard;
        // (Holes in leaves look into the shade of the crown: the same leaves, darker. The colour is in already.)
        colour *= texel.a < 0.5 ? vec3(0.42) : texel.rgb;
        if (kind == 3) {
            vec4 fringe = textureGrad(Sampler0, LodGrass + fract(p) * LodSprite, dFdx(p) * LodSprite, dFdy(p) * LodSprite);
            colour = mix(bare * texel.rgb, vertexColor.rgb * fringe.rgb, fringe.a);
        }
    }
    colour *= lift;
    // Far land in richer colours; by the chunks as the game has them, so that no seam shows.
    float rich = mix(1.0, LodRich, smoothstep(LodRange.x, 2.0 * LodRange.x + 64.0, flatDistance));
    colour = clamp(mix(vec3(dot(colour, vec3(0.299, 0.587, 0.114))), colour, rich), 0.0, 1.0);
    fragColor = vec4(mix(colour, LodFogColor.rgb, max(fog, air)), 1.0);
}
