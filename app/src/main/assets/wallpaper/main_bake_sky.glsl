// Once: bakeSky into the picture round the sphere (u: azimuth from behind, left to right; v: elevation, bottom up).
uniform vec2 uSize;
out vec4 fragColor;
void main() {
  vec2 uv = gl_FragCoord.xy / uSize;
  fragColor = bakeSky(dirOf((uv.x - 0.5) * TAU, (uv.y - 0.5) * PI));
}
