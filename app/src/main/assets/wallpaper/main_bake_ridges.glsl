// Once: bakeRidges into the skyline strip (u: azimuth from behind, left to right).
uniform vec2 uSize;
out vec4 fragColor;
void main() {
  fragColor = bakeRidges((gl_FragCoord.x / uSize.x - 0.5) * TAU);
}
