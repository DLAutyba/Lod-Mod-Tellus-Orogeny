#version 150

uniform sampler2D Sampler0;

in vec2 texCoord;

out vec4 fragColor;

void main() {
    // At twice the size of the screen the middle of a pixel lies between four points, and linear reading takes all four;
    // at half the size it spreads them evenly.
    fragColor = texture(Sampler0, texCoord);
}
