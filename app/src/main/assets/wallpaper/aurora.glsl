// Aurora: the northern lights over snowy mountains and a still lake that mirrors them.

vec4 bakeRidges(float az) {
  float far = 0.012 + 0.16 * ridgedH(ring(az, 3.0, 3.0), 9);
  float near = -0.035 + 0.115 * ridgedH(ring(az, 5.0, 11.0), 9);
  return vec4(far, near, 0.0, 0.0);
}

// The far range's face (snow in gullies, dark rock, lit a little by the aurora) everywhere, and the near range's shade in
// alpha: drawn past their skylines so the live pass can cut them sharp.
vec4 bakeSky(vec3 d) {
  float az = azOf(d);
  vec4 r = bakeRidges(az);
  float y = max(d.y, 0.0);
  float rel = clamp(y / max(r.x, 1e-3), 0.0, 1.2);          // 0 at the foot, 1 at the crest
  vec3 rock = mix(vec3(0.04, 0.055, 0.07), vec3(0.06, 0.08, 0.095), rel);
  // Gullies: streaks down the slopes, snow lying in them, more of it higher up.
  float gully = fbmH(vec3(cos(az) * 120.0, sin(az) * 120.0, y * 70.0), 6);
  float patchy = fbmH(vec3(cos(az) * 70.0, sin(az) * 70.0, y * 60.0), 4);
  float snow = sm(0.46, 0.5, rel * 0.55 + patchy * 0.25 + (gully - 0.5) * 0.3 + 0.02);
  vec3 face = mix(rock, mix(vec3(0.11, 0.18, 0.18), vec3(0.17, 0.27, 0.25), rel), snow * sm(0.2, 0.45, rel));
  face *= (0.75 + 0.25 * sm(0.3, 0.7, fbmH(vec3(cos(az) * 20.0, sin(az) * 20.0, y * 8.0), 3))) * (0.85 + 0.3 * (gully - 0.5));   // light, shade, gullies
  float near = 0.03 + 0.012 * fbmH(vec3(cos(az) * 300.0, sin(az) * 300.0, y * 40.0), 5);
  return vec4(face, near);
}

float curtainBase(float az, float t, float lift) {
  return lift + 0.05 * sin(az * 2.0 + 1.3 + t * turnsPerLoop(9.0)) + 0.06 * fbmT(ring(az, 3.0, 2.0 + lift * 7.0 + t * cellsPerLoop(4.0)), 3)
    + 0.03 * fbmT(ring(az, 9.0, 5.0 + lift * 3.0 + t * cellsPerLoop(16.0)), 2) + 0.008 * fbmT(ring(az, 30.0, 1.0 + t * cellsPerLoop(32.0)), 2);
}

// One curtain: a bright, sharp lower edge that wavers, fine rays rising from it, green into violet at the top.
vec3 curtain(float az, float y, float t, float lift, float strength) {
  float h = y - curtainBase(az, t, lift);
  if (h < -0.1 || h > 1.2) return vec3(0.0);
  float edge = sm(-0.0025, 0.001, h) * (1.0 + 0.8 * exp(-h * 60.0)) + (h < 0.0 ? 0.15 * exp(h * 50.0) : 0.0);
  float body = exp(-max(h, 0.0) * 2.4);
  float rr = fbmT(ring(az, 70.0, lift * 31.0 + t * cellsPerLoop(640.0)), 4);
  float rays = 0.15 + 1.7 * rr * rr;
  float fold = 0.3 + 0.7 * sm(0.3, 0.75, fbmT(ring(az, 4.5, 9.0 + lift * 13.0 + t * cellsPerLoop(64.0)), 3));
  float a = edge * body * rays * fold * strength;
  vec3 c = mix(vec3(0.30, 1.0, 0.56), vec3(0.58, 0.26, 0.80), sm(0.04, 0.45, h));
  c = mix(c, vec3(1.0, 0.40, 0.60), (1.0 - sm(-0.01, 0.002, h)) * 0.7);   // a pink lower fringe
  return c * a;
}

// The sky above the mountains: night, the aurora and stars.
vec3 auroraSky(vec3 d, float pix, float starGain) {
  float y = d.y;
  float az = azOf(d);
  float t = uTime;
  vec3 o = mix(vec3(0.075, 0.12, 0.15), vec3(0.02, 0.032, 0.075), sm(0.0, 0.6, y));
  float facing = sm(-0.8, 0.3, cos(az - 0.25));
  o += vec3(0.05, 0.16, 0.10) * facing * exp(-max(y, 0.0) * 5.0) * 0.6;   // the aurora's glow low in the sky
  vec3 a = curtain(az, y, t, 0.13, 0.85 * facing) + curtain(az + 0.7, y, t, 0.24, 0.5 * facing);
  o += a * 0.85;
  float lum = dot(a, vec3(0.3, 0.6, 0.1));
  o += stars(d, 300.0, 0.05, starGain, pix, 0.25) * sm(0.0, 0.2, y) * (1.0 - 0.8 * min(lum * 2.0, 1.0));
  return o;
}

vec3 auroraAbove(vec3 d, float pix, float starGain) {
  vec3 o = auroraSky(d, pix, starGain);
  vec4 r = ridges(azOf(d));
  vec4 b = sky(d);
  o = mix(o, b.rgb, below(d.y, r.x, pix));
  // The near range, with a thin green rim of aurora light along its crest.
  vec3 near = vec3(b.a * 0.95, b.a * 1.2, b.a * 1.5) + vec3(0.03, 0.10, 0.06) * exp(-max(r.y - d.y, 0.0) / 0.0025);
  o = mix(o, near, below(d.y, r.y, pix));
  return o;
}

vec3 live(vec3 d, float pix) {
  if (d.y >= 0.0) return auroraAbove(d, pix, 0.85);
  // The lake: the scene mirrored, darker, a slow ripple; a dark line of shore at the far edge.
  float dist = 1.6 / max(-d.y, 1e-3);
  vec2 p = d.xz * dist;
  float rip = (noiseT(vec3(p * 1.5, uTime * cellsPerLoop(1600.0))) - 0.5) * 0.004 * sm(0.0, 0.25, -d.y);
  vec3 m = normalize(vec3(d.x, -d.y + rip, d.z));
  vec3 o = auroraAbove(m, pix, 0.5) * 0.62 + vec3(0.008, 0.012, 0.016);
  return mix(vec3(0.02, 0.026, 0.032), o, 1.0 - sm(-0.004, -0.0005, d.y));
}
