// Night sky: the Milky Way rising over a mountain ridge, far from any town, a shooting star now and then.

vec4 bakeRidges(float az) {
  float far = 0.01 + 0.075 * ridgedH(ring(az, 2.4, 5.0), 9) + 0.02 * sm(-0.2, 0.8, cos(az + 2.4));
  float near = -0.02 + 0.05 * fbmH(ring(az, 3.6, 17.0), 6);
  return vec4(far, near, 0.0, 0.0);
}

// The Milky Way's plane: it rises from low on the left, crosses the sky ahead high on the right, and sets behind.
const vec3 MW_A = vec3(-0.837, 0.0998, -0.537);
const vec3 MW_B = vec3(0.481, 0.523, -0.704);
const vec3 MW_CORE = vec3(-0.770, 0.179, -0.612);

// The Milky Way's light (its luminance, 0 to about 0.5), returned in light.
vec3 milkyWay(vec3 d, out float lightOut) {
  vec3 n = normalize(cross(MW_A, MW_B));
  float lat = dot(d, n);
  float toCore = dot(d, normalize(MW_CORE));
  float core = exp(-(1.0 - toCore) * 5.0);
  float width = 0.13 + 0.08 * core;
  float band = exp(-lat * lat / (width * width));
  // Star clouds: lumpy light along the band; dust: dark lanes, the Great Rift splitting it near the core.
  float clouds = fbmH(d * 14.0 + vec3(3.1), 7);
  float fine = fbmH(d * 55.0, 5);
  float light = band * (0.15 + 0.85 * sm(0.4, 0.75, clouds)) * (0.4 + 1.2 * fine);
  float rift = exp(-pow((lat - 0.02 * sin(toCore * 7.0) - 0.01) / (0.018 + 0.022 * core), 2.0)) * sm(-0.2, 0.7, toCore) * (0.6 + 0.4 * fbmH(d * 30.0, 4));
  float dust = sm(0.5, 0.66, fbmH(d * 22.0 + vec3(9.0), 6));
  light *= 1.0 - 0.9 * max(rift, dust * band * 0.6);
  lightOut = light * (0.6 + core);
  vec3 cool = mix(vec3(0.55, 0.65, 0.95), vec3(0.85, 0.6, 0.85), sm(0.4, 0.7, fbmH(d * 6.0 + vec3(4.0), 3)));
  vec3 warm = vec3(1.0, 0.76, 0.48);
  return mix(cool, warm, core) * light * (0.22 + 0.25 * core) + warm * core * band * 0.04;
}

// The sky with the Milky Way and the far ridge's face; in alpha, the Milky Way's light, for its live star dust.
vec4 bakeSky(vec3 d) {
  float y = d.y;
  vec3 o = mix(vec3(0.05, 0.075, 0.11), vec3(0.016, 0.022, 0.055), sm(0.0, 0.7, y));
  o += vec3(0.035, 0.05, 0.03) * exp(-pow((y - 0.09) / 0.07, 2.0));   // airglow: a faint green band low in the sky
  float mw;
  o += milkyWay(d, mw);
  if (y < 0.25) {
    vec4 r = bakeRidges(azOf(d));
    float rel = clamp(max(y, 0.0) / max(r.x, 1e-3), 0.0, 1.0);
    vec3 face = mix(vec3(0.035, 0.045, 0.07), vec3(0.055, 0.07, 0.10), rel);
    face *= 0.85 + 0.3 * fbmH(vec3(d.x * 90.0, y * 90.0, d.z * 90.0), 5);
    o = mix(o, face, 1.0 - sm(r.x, r.x + 0.004, y));
  }
  return vec4(o, mw);
}

// A shooting star every 23 seconds or so, somewhere ahead and up, for less than a second.
vec3 meteor(vec3 d, float pix) {
  if (uTime <= 0.0) return vec3(0.0);
  float period = 23.0;
  float k = floor(uTime / period);
  float t = uTime - k * period;
  if (t > 0.9) return vec3(0.0);
  float az = (hash(vec3(k, 1.0, 7.0)) - 0.5) * 2.2;
  float el = 0.35 + 0.5 * hash(vec3(k, 2.0, 7.0));
  vec3 s = dirOf(az, el);
  vec3 v = normalize(cross(s, normalize(vec3(hash(vec3(k, 3.0, 7.0)) - 0.5, -1.0, hash(vec3(k, 4.0, 7.0)) - 0.5))));
  vec3 n = cross(s, v);
  float off = dot(d, n);
  float along = atan(dot(d, v), dot(d, s));
  float head = t * 0.35;
  float tail = 0.09;
  if (along > head || along < head - tail || dot(d, s) < 0.0) return vec3(0.0);
  float w = max(pix * 0.7, 0.0004);
  float fade = sm(0.0, 0.1, t) * (1.0 - sm(0.6, 0.9, t));
  return vec3(0.9, 0.95, 1.0) * exp(-off * off / (w * w)) * pow((along - head + tail) / tail, 2.0) * fade;
}

// Everything above the water: sky, stars, the meteor, the far ridge and the near hills, cut sharp at every pixel.
vec3 nightAbove(vec3 d, float pix) {
  vec4 b = sky(d);
  vec3 o = b.rgb;
  float az = azOf(d);
  vec4 r = ridges(az);
  float open = 1.0 - below(d.y, r.x, pix);
  // Stars, and the Milky Way's dust of countless faint ones where its light is.
  vec3 st = stars(d, 300.0, 0.06, 1.0, pix, 0.2) + stars(d * vec3(1.0, -1.0, 1.0), 700.0, 0.025 + 0.3 * b.a, 0.45, pix, 0.0)
    + stars(d.zxy, 1400.0, min(0.7 * b.a, 0.4), 0.3, pix, 0.0);
  o += (st + meteor(d, pix)) * open * sm(0.0, 0.12, d.y);
  // The near hills in front of the far ridge, smooth and a little darker toward their crest, a faint skyglow rim on it.
  vec3 hills = vec3(0.028, 0.034, 0.048) * (0.9 + 0.1 * sm(r.y - 0.05, r.y, d.y));
  hills += vec3(0.02, 0.025, 0.035) * exp(-max(r.y - d.y, 0.0) / 0.004);
  return mix(o, hills, below(d.y, r.y, pix));
}

vec3 live(vec3 d, float pix) {
  vec4 r = ridges(azOf(d));
  float shore = min(r.y, 0.0) - 0.002;
  if (d.y >= shore) return nightAbove(d, pix);
  // A still lake from the hills' foot to yours: the sky and its stars mirrored, a slow faint ripple, a dark shore line.
  float dist = 1.7 / max(-d.y, 1e-3);
  vec2 p = d.xz * dist;
  float calm = sm(0.0, 0.3, -d.y);
  float rip = (noiseT(vec3(p * 0.9, uTime * cellsPerLoop(1200.0))) - 0.5) * 0.003 * calm
    + (noiseT(vec3(p * 3.1 + 17.0, uTime * cellsPerLoop(2600.0))) - 0.5) * 0.0015 * calm;
  vec3 m = normalize(vec3(d.x, -d.y + rip, d.z));
  vec3 o = nightAbove(m, pix) * 0.6 + vec3(0.01, 0.013, 0.018);
  return mix(vec3(0.02, 0.024, 0.032), o, sm(0.0, 0.004, shore - d.y));
}
