#version 300 es
// The quad over the whole eye; each corner's direction through the inverse turn and projection, at the head's pose at
// the top and the bottom row (the per-row pose, blended like every other draw).
uniform mat4 uInvTop;
uniform mat4 uInvBottom;
uniform float uRowBlend;
layout(location = 0) in vec2 aPos;
out vec3 vTop;
out vec3 vBottom;
out float vRow;
void main() {
  vec2 ndc = aPos * 2.0;
  vec4 a = uInvTop * vec4(ndc, 1.0, 1.0);
  vec4 b = uInvBottom * vec4(ndc, 1.0, 1.0);
  vTop = a.xyz / a.w;
  vBottom = b.xyz / b.w;
  vRow = clamp((1.0 - ndc.y) * 0.5, 0.0, 1.0) * uRowBlend;
  gl_Position = vec4(ndc, 0.0, 1.0);
}
