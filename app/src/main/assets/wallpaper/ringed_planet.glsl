// Ringed planet: standing on a small airless moon, a banded gas giant with wide rings fills the sky ahead,
// lit by a sun behind you. Its moon hangs beside it, the stars are steady (no air to make them twinkle), and the
// giant's clouds turn slowly.

// The giant: where it is, how big it looks (its angular radius), and the sun's direction (behind you, up to the left).
const vec3 GIANT = vec3(0.2744, 0.3709, -0.8872);
const float GIANT_R = 0.16;
const vec3 SUN = vec3(-0.762, 0.410, 0.500);
// Its small moon.
const vec3 MOON = vec3(-0.1143, 0.2955, -0.9484);
const float MOON_R = 0.008;

vec4 bakeRidges(float az) {
  // A crater's far rim, jagged, and a nearer low rise.
  float far = 0.006 + 0.05 * ridgedH(ring(az, 2.6, 23.0), 8) + 0.025 * sm(-0.3, 0.9, cos(az - 2.6));
  float near = -0.03 + 0.04 * fbmH(ring(az, 4.0, 31.0), 6);
  return vec4(far, near, 0.0, 0.0);
}

// The giant's pole: tilted toward you, so the rings open about 20 degrees, and leaning a little to the right.
vec3 giantAxis() {
  vec3 up = normalize(vec3(0.0, 1.0, 0.0) - GIANT * GIANT.y);
  vec3 side = cross(GIANT, up);
  up = up * cos(0.32) + side * sin(0.32);
  return normalize(up * cos(0.36) - GIANT * sin(0.36));
}

// The rings' thickness at r (in the giant's radii), 0 to 1: the faint inner ring, the broad bright one, the dark gap,
// the outer ring with its thin gap, and a narrow ring outside. fw is how much r changes across one pixel.
float ringDensity(float r, float fw) {
  float w = max(fw, 0.002);
  float d = 0.22 * sm(1.24 - w, 1.24 + w, r) * (1.0 - sm(1.52 - w, 1.52 + w, r));
  d += 0.92 * sm(1.52 - w, 1.56 + w, r) * (1.0 - sm(1.95 - w, 1.95 + w, r)) * (0.75 + 0.25 * sm(1.6, 1.85, r));
  d += 0.62 * sm(2.03 - w, 2.03 + w, r) * (1.0 - sm(2.27 - w, 2.27 + w, r)) * (1.0 - 0.85 * (1.0 - sm(0.0, 0.006 + w, abs(r - 2.2))));
  d += 0.35 * (1.0 - sm(0.0, 0.006 + w, abs(r - 2.34)));
  // Ringlets: fine light and dark lines, faded where a pixel spans several of them.
  float fine = 0.0;
  float f = 60.0, a = 0.5, n = 0.0;
  for (int k = 0; k < 4; k++) {
    float keep = 1.0 - sm(0.15, 0.5, fw * f);
    fine += a * keep * (noiseT(vec3(r * f, 0.5, 7.0 * float(k))) - 0.5);
    n += a;
    f *= 2.7;
    a *= 0.6;
  }
  return clamp(d * (1.0 + 1.6 * fine / n), 0.0, 1.0);
}

// Space: black, with faint glowing gas clouds across it; below the far crater rim, its sunlit rock face.
vec4 bakeSky(vec3 d) {
  float az = azOf(d);
  vec4 r = bakeRidges(az);
  float neb = fbmH(d * 2.6 + vec3(5.0), 7);
  float wisp = fbmH(d * 9.0 + vec3(1.0, 8.0, 3.0), 6);
  float band = exp(-pow(dot(d, normalize(vec3(0.35, 0.9, 0.25))) / 0.35, 2.0));
  vec3 o = (mix(vec3(0.20, 0.07, 0.26), vec3(0.03, 0.17, 0.22), sm(0.35, 0.65, wisp)) * sm(0.5, 0.8, neb) * 0.11
    + vec3(0.025, 0.022, 0.03) * band * sm(0.3, 0.7, wisp)) * sm(0.0, 0.08, d.y);
  // The rim's face: grey rock in strata, brighter on the slopes facing the sun behind you.
  float rock = fbmH(vec3(cos(az) * 30.0, d.y * 220.0, sin(az) * 30.0), 7);
  float strata = 0.5 + 0.5 * sin(d.y * 900.0 + 6.0 * fbmH(vec3(cos(az) * 8.0, d.y * 40.0, sin(az) * 8.0), 4));
  vec3 face = vec3(0.09, 0.086, 0.082) * (0.6 + 0.6 * rock) * (0.85 + 0.15 * strata);
  face *= 0.75 + 0.35 * sm(-0.6, 0.6, cos(az - 2.1));
  if (d.y < r.x + 0.002) o = face * mix(0.8, 1.0, sm(r.x - 0.04, r.x, d.y));
  return vec4(o, 0.0);
}

// A sphere at direction c (a unit vector: its centre 1 away) of angular radius ar: its cover, soft over about a pixel,
// and the surface normal and distance toward d. Worked from d's offset across the sphere rather than the usual square
// root of a tiny difference, which loses too much precision for a small moon.
float sphereHit(vec3 d, vec3 c, float ar, float pix, out vec3 n, out float t) {
  float rad = sin(ar);
  vec3 off = d - c * dot(d, c);
  float s2 = dot(off, off) / (rad * rad);
  float z = sqrt(max(1.0 - s2, 0.0));
  n = normalize(off / rad - c * z);
  t = dot(d, c) - rad * z;
  // The angle from its centre, from the chord (acos loses precision near 1 on some GPUs).
  float ang = 2.0 * asin(min(length(d - c) * 0.5, 1.0));
  return 1.0 - sm(ar - pix * 0.7, ar + pix * 0.7, ang);
}

vec3 live(vec3 d, float pix) {
  vec3 A = giantAxis();
  float rad = sin(GIANT_R);
  vec3 L = normalize(SUN);
  // The ring plane where this pixel's ray meets it, worked out for every pixel (fwidth needs it outside any branch).
  float denom = dot(d, A);
  float tr = dot(GIANT, A) / (abs(denom) < 1e-5 ? 1e-5 : denom);
  vec3 q = d * tr;
  float rr = length(q - GIANT) / rad;
  float fw = fwidth(rr);

  // Behind everything: space, the gas clouds, the steady stars.
  vec3 o = sky(d).rgb;
  vec3 st = stars(d, 320.0, 0.09, 1.1, pix, 0.0) + stars(d * vec3(1.0, -1.0, 1.0), 900.0, 0.05, 0.45, pix, 0.0);

  // The giant.
  vec3 n;
  float tp;
  float cover = sphereHit(d, GIANT, GIANT_R, pix, n, tp);
  vec3 planet = vec3(0.0);
  if (cover > 0.0) {
    vec3 B = normalize(cross(A, GIANT));
    vec3 C = cross(B, A);
    float lat = dot(n, A);
    float lon = atan(dot(n, B), dot(n, C)) + uTime * turnsPerLoop(3.0);
    vec3 s = vec3(cos(lon) * sqrt(1.0 - lat * lat), lat, sin(lon) * sqrt(1.0 - lat * lat));
    float warp = fbmT(s * 5.0 + vec3(0.0, lat * 9.0, 0.0), 4) - 0.5;
    float lw = lat + 0.045 * warp + 0.012 * sin(lon * 3.0 + lat * 20.0);
    float b1 = 0.5 + 0.5 * sin(lw * 31.0);
    float b2 = 0.5 + 0.5 * sin(lw * 87.0 + 1.3);
    vec3 col = mix(vec3(0.62, 0.47, 0.33), vec3(0.88, 0.80, 0.66), sm(0.25, 0.85, b1));
    col = mix(col, vec3(0.55, 0.33, 0.22), sm(0.65, 1.0, b2) * 0.45 * (1.0 - sm(0.2, 0.5, abs(lat))));
    col = mix(col, vec3(0.52, 0.60, 0.68), sm(0.55, 0.9, abs(lat)));
    // A pale storm in the southern belt, drawn out by the winds.
    vec2 so = vec2((mod(lon - 1.0 + PI, TAU) - PI) * 0.45, (lat + 0.33) * 1.6);
    col = mix(col, vec3(0.95, 0.90, 0.82), (1.0 - sm(0.03, 0.06, length(so) + 0.01 * warp)) * 0.85);
    // Sunlight: a soft terminator, limb darkening, the rings' shadow across it, and a thin bright haze at the lit edge.
    float sun = dot(n, L);
    float lit = sm(-0.08, 0.3, sun) * (0.35 + 0.65 * max(sun, 0.0));
    vec3 h = d * tp;
    float sd = dot(L, A);
    float ts = dot(GIANT - h, A) / (abs(sd) < 1e-4 ? 1e-4 : sd);
    float shadowR = length(h + L * ts - GIANT) / rad;
    if (ts > 0.0) lit *= 1.0 - 0.8 * ringDensity(shadowR, 0.004);
    float mu = max(dot(n, -d), 0.0);
    planet = col * lit * (0.5 + 0.5 * sqrt(mu)) * 0.62;
    planet += vec3(0.55, 0.62, 0.75) * pow(1.0 - mu, 4.0) * sm(-0.1, 0.4, sun) * 0.25;
    planet += col * 0.012;   // the night side, faint in the rings' light
  }
  o = mix(o + st, planet, cover);

  // The rings: in front of the giant, or beside it where the giant does not hide them.
  float dens = (tr > 0.0 && rr > 1.2 && rr < 2.4) ? ringDensity(rr, fw) : 0.0;
  if (dens > 0.0) {
    bool behind = cover > 0.5 && tr > tp;
    // The giant's shadow on the rings (behind it as the sun sees them).
    vec3 oc = q - GIANT;
    float along = dot(oc, L);
    float perp = length(oc - L * along);
    float shade = along < 0.0 ? sm(rad * 0.97, rad * 1.03, perp) : 1.0;
    // Sunlit face toward you: bright; the far face: only light through the ring, dimmer and warmer.
    bool litFace = sign(dot(-d, A)) == sign(dot(L, A));
    float grain = 0.85 + 0.3 * noiseT(vec3(rr * 23.0, 2.0, 5.0));
    vec3 rc = mix(vec3(0.70, 0.62, 0.50), vec3(0.86, 0.80, 0.70), sm(1.6, 1.9, rr)) * grain;
    rc *= litFace ? 0.6 : 0.3;
    rc *= shade;
    if (!behind) o = mix(o, rc, dens * 0.92);
  }

  // The giant's moon, small and sharp, lit the same way.
  vec3 mn;
  float tm;
  float mc = sphereHit(d, MOON, MOON_R, pix, mn, tm);
  if (mc > 0.0) {
    float ms = dot(mn, L);
    vec3 moon = vec3(0.62, 0.60, 0.58) * (0.85 + 0.3 * noiseT(mn * 6.0)) * sm(-0.05, 0.25, ms) * (0.3 + 0.7 * max(ms, 0.0)) * 0.6;
    o = mix(o, moon, mc);
  }

  // The crater's far rim (baked), cut sharp, and the ground: grey dust as a real plane, lit by the sun behind you.
  float az = azOf(d);
  vec4 r = ridges(az);
  o = mix(o, sky(d).rgb, below(d.y, r.x, pix));
  float dust = groundTex(d, 1.7, 7.0, pix, 4);
  float grain = groundTex(d, 1.7, 0.8, pix, 3);
  float distant = sm(-0.3, 0.0, d.y);
  vec3 ground = vec3(0.085, 0.082, 0.078) * (0.6 + 0.6 * sm(0.3, 0.7, dust)) * (0.9 + 0.2 * grain);
  ground = mix(ground, vec3(0.085, 0.082, 0.08), distant * 0.6);
  vec3 rise = vec3(0.06, 0.058, 0.056) * (0.85 + 0.15 * sm(r.y - 0.03, r.y, d.y));
  vec3 near = mix(ground, rise, sm(-0.006, 0.0, d.y));
  return mix(o, near, below(d.y, max(r.y, 0.0), pix));
}
