#version 150

in vec3 Position;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 TileOffset;

out vec4 vertexColor;
out float flatDistance;

void main() {
    vec3 pos = Position + TileOffset;
    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);
    flatDistance = length(pos.xz);
    vertexColor = Color;
}
