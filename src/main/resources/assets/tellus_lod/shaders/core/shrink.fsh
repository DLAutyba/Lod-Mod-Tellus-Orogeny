#version 150

uniform sampler2D Sampler0;

in vec2 texCoord;

out vec4 fragColor;

void main() {
    // Twice the size of the screen: the middle of a pixel lies between four points, and linear reading takes all four.
    fragColor = texture(Sampler0, texCoord);
}
