// Every frame: the scene at each glasses pixel, the brightness, and a little noise to break the 8 bit steps.
uniform float uGain;
in vec3 vTop;
in vec3 vBottom;
in float vRow;
out vec4 fragColor;
void main() {
  vec3 d = normalize(mix(vTop, vBottom, vRow));
  float pix = max(length(fwidth(d)), 1e-5);
  vec3 c = live(d, pix);
  float n = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
  fragColor = vec4(max(c * uGain + (n - 0.5) / 255.0, 0.0), 1.0);
}
