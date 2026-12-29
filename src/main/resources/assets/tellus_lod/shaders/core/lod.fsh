#version 150

uniform sampler2D Sampler0;
uniform vec2 LodSprite;
uniform vec4 LodGrass;
uniform vec3 LodRange;
uniform vec4 LodFogColor;
uniform vec2 LodHaze;

in vec4 vertexColor;
in vec3 bare;
in vec2 sprite;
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
    if (sprite.x >= 0.0) {
        // Which way the face looks tells which two of the three run across its picture.
        vec3 n = abs(cross(dFdx(place), dFdy(place)));
        vec2 p = n.y > max(n.x, n.z) ? place.xz : n.x > n.z ? vec2(place.z, -place.y) : vec2(place.x, -place.y);
        // (The slopes are of the unbroken coordinate: far off a small copy of the picture is taken, down to its one
        // mean colour, and there is no line where one block ends and the next begins.)
        vec4 texel = textureGrad(Sampler0, sprite + fract(p) * LodSprite, dFdx(p) * LodSprite, dFdy(p) * LodSprite);
        // (Holes in leaves look into the shade of the crown.)
        colour *= texel.a < 0.5 ? vertexColor.rgb * 0.6 : texel.rgb;
        if (all(lessThan(abs(sprite - LodGrass.xy), vec2(0.00001)))) {
            vec4 fringe = textureGrad(Sampler0, LodGrass.zw + fract(p) * LodSprite, dFdx(p) * LodSprite, dFdy(p) * LodSprite);
            colour = mix(bare * texel.rgb, vertexColor.rgb * fringe.rgb, fringe.a);
        }
    }
    fragColor = vec4(mix(colour, LodFogColor.rgb, max(fog, air)), 1.0);
}
