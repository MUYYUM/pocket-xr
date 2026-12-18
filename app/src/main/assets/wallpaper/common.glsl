// Pocket XR wallpaper scenes: shared code (GLSL ES 3.00). Pocket XR's own, GPL-3.0 like the app.
//
// Each scene file gives three functions, drawn in three passes (WallpaperGl):
//   vec4 bakeSky(vec3 d)      once, into a 4096 x 2048 picture round the sphere: the soft, still parts.
//   vec4 bakeRidges(float az) once, into an 8192 x 1 strip: up to four skylines, heights in radians.
//   vec3 live(vec3 d, float pix) every frame, at the glasses' own pixels: the sharp and moving parts.
// d is a unit direction: x right, y up, z back (ahead is -z). pix is a glasses pixel's size, radians.
// Colours are sRGB, 0 to 1, before the brightness.

precision highp float;
precision highp int;
precision highp sampler3D;

uniform float uTime;        // seconds, looping every LOOP (0 when Motion is off)
uniform sampler2D uSky;     // bakeSky's picture
uniform sampler2D uRidges;  // bakeRidges' strip
uniform sampler3D uNoise;   // value noise, 64 a side, wrapping (WallpaperGl.noiseTexture)

const float PI = 3.14159265;
const float TAU = 6.2831853;
// Time loops so it never grows past float precision. Moving noise moves a whole number of its 64 lattice cells a loop,
// and waves a whole number of turns a loop, so nothing jumps where it starts again.
const float LOOP = 4096.0;
// A speed of n noise cells a loop, in cells a second.
float cellsPerLoop(float n) { return n / LOOP; }
float turnsPerLoop(float n) { return n * TAU / LOOP; }

// ---- hash and noise: the same lattice in the hash (bake) and the texture (live) ----

uint hash3u(ivec3 p) {
  uint h = uint(p.x) * 374761393u + uint(p.y) * 668265263u + uint(p.z) * 1274126177u;
  h = (h ^ (h >> 13u)) * 1274126177u;
  h ^= h >> 16u;
  return h;
}
float hash(vec3 p) { return float(hash3u(ivec3(floor(p))) & 0xFFFFFFu) / 16777216.0; }
float hashW(vec3 p) { return hash(mod(floor(p), 64.0)); }

// Smooth value noise from the hash: for the bakes.
float noiseH(vec3 p) {
  vec3 i = floor(p);
  vec3 f = p - i;
  vec3 u = f * f * (3.0 - 2.0 * f);
  return mix(mix(mix(hashW(i), hashW(i + vec3(1, 0, 0)), u.x), mix(hashW(i + vec3(0, 1, 0)), hashW(i + vec3(1, 1, 0)), u.x), u.y),
             mix(mix(hashW(i + vec3(0, 0, 1)), hashW(i + vec3(1, 0, 1)), u.x), mix(hashW(i + vec3(0, 1, 1)), hashW(i + vec3(1, 1, 1)), u.x), u.y), u.z);
}
// The same noise in one texture read: the lattice values in the texture, the smooth step done on the coordinate.
float noiseT(vec3 p) {
  vec3 i = floor(p);
  vec3 f = p - i;
  vec3 u = f * f * (3.0 - 2.0 * f);
  return textureLod(uNoise, (i + u + 0.5) / 64.0, 0.0).r;
}
float fbmH(vec3 p, int oct) {
  float s = 0.0, a = 0.5, n = 0.0, f = 1.0;
  for (int k = 0; k < 10; k++) { if (k >= oct) break; s += a * noiseH(p * f); n += a; a *= 0.5; f *= 2.03; }
  return s / n;
}
float fbmT(vec3 p, int oct) {
  float s = 0.0, a = 0.5, n = 0.0, f = 1.0;
  for (int k = 0; k < 6; k++) { if (k >= oct) break; s += a * noiseT(p * f); n += a; a *= 0.5; f *= 2.03; }
  return s / n;
}
// Ridged noise: sharp crests, for mountains.
float ridgedH(vec3 p, int oct) {
  float s = 0.0, a = 0.5, n = 0.0, f = 1.0;
  for (int k = 0; k < 10; k++) { if (k >= oct) break; float v = 1.0 - abs(2.0 * noiseH(p * f) - 1.0); s += a * v * v; n += a; a *= 0.5; f *= 2.07; }
  return s / n;
}

// ---- small helpers ----

float sm(float a, float b, float v) { return smoothstep(a, b, v); }
float azOf(vec3 d) { return atan(d.x, -d.z); }
vec3 dirOf(float az, float el) { float c = cos(el); return vec3(sin(az) * c, sin(el), -cos(az) * c); }
// A point on the horizon circle, for noise that wraps round without a seam.
vec3 ring(float az, float scale, float z) { return vec3(cos(az) * scale, sin(az) * scale, z); }
float dotn(vec3 d, vec3 a) { return dot(d, normalize(a)); }

// The baked picture toward d, and the skylines at azimuth az.
vec4 sky(vec3 d) { return textureLod(uSky, vec2(azOf(d) / TAU + 0.5, 0.5 + asin(clamp(d.y, -1.0, 1.0)) / PI), 0.0); }
vec4 ridges(float az) { return textureLod(uRidges, vec2(az / TAU + 0.5, 0.5), 0.0); }

// The ground below you, seen as a real plane: the point toward d (looking down, d.y < 0) on ground h metres below the
// eye. Noise laid on it shrinks toward the horizon as real ground does, instead of a grid of patches on the sphere.
vec2 groundAt(vec3 d, float h) { return d.xz * (h / max(-d.y, 0.002)); }
// Ground texture, 0 to 1, a cell `cell` metres across: octaves turned against each other (no grid), each faded to its
// mean where one of the glasses' pixels covers more ground than its cells (no shimmer near the horizon).
float groundTex(vec3 d, float h, float cell, float pix, int oct) {
  vec2 g = groundAt(d, h) / cell;
  float foot = pix * h / max(d.y * d.y, 4e-6) / cell;   // ground under one pixel, in cells
  float s = 0.0, a = 0.5, n = 0.0, f = 1.0;
  mat2 turn = mat2(0.8, -0.6, 0.6, 0.8);
  for (int k = 0; k < 6; k++) {
    if (k >= oct) break;
    float w = 1.0 - sm(0.25, 0.9, foot * f);
    s += a * mix(0.5, noiseT(vec3(g, 3.7 * float(k))), w);
    n += a;
    g = turn * g * 2.03;
    f *= 2.03;
    a *= 0.5;
  }
  return s / n;
}

// How much of a point at height y a skyline at edge covers: 1 below, 0 above, over about a pixel.
float below(float y, float edge, float pix) { float w = max(pix * 0.6, 1e-5); return 1.0 - smoothstep(-w, w, y - edge); }

// Stars at the glasses' own pixels: one candidate star in each cell of a grid `density` cells to a radian, `fill` of
// them lit. A star is about a pixel wide; seen with bigger pixels (a phone preview) its light spreads and dims.
vec3 stars(vec3 d, float density, float fill, float gain, float pix, float twinkle) {
  vec3 c = floor(d * density);
  float h = hash(c + vec3(17.0));
  if (h >= fill) return vec3(0.0);
  vec3 sd = normalize(c + 0.25 + 0.5 * vec3(hash(c + vec3(101, 0, 0)), hash(c + vec3(0, 211, 0)), hash(c + vec3(0, 0, 307))));
  vec3 off = d - sd;
  float r = min(max(pix * 0.7, 0.00035), 0.2 / density);
  float b = pow(1.0 - h / fill, 3.0) * 0.9 + 0.1;
  b *= gain * clamp(0.0005 * 0.0005 / (r * r), 0.25, 1.0);
  float t = hash(c + vec3(9.0));
  b *= 1.0 + twinkle * sin(uTime * (1.0 + 2.0 * hash(c + vec3(5.0))) + TAU * t);
  vec3 col = t < 0.25 ? vec3(1.0, 0.8, 0.62) : (t < 0.55 ? vec3(0.72, 0.84, 1.0) : vec3(1.0, 0.97, 0.94));
  return col * b * exp(-dot(off, off) / (r * r));
}
