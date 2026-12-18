// Studio: a quiet dark studio for films. A round room with one smooth curve from floor to wall, two warm pools of light
// on the wall ahead and a cool one behind, a glossy floor holding their reflections, and a soft beam from above with
// dust drifting through it.

vec4 bakeRidges(float az) { return vec4(0.0); }

const float EYE = 1.6;      // your eyes above the floor, metres
const float ROOM = 7.0;     // the wall's distance
const vec3 SPOT = vec3(0.0, 0.55, -0.835);
const vec3 POOL = vec3(0.0, -0.5, -0.866);

// The light on the wall at azimuth az and height h above the floor (metres).
vec3 wallLight(float az, float h) {
  vec3 o = vec3(0.0);
  for (int i = 0; i < 3; i++) {
    float a = i == 0 ? -0.42 : (i == 1 ? 0.42 : 3.14159);
    vec3 c = i == 2 ? vec3(0.05, 0.12, 0.14) : vec3(0.36, 0.22, 0.11);
    float da = atan(sin(az - a), cos(az - a));
    // A soft cone of light thrown up the wall from a lamp on the floor: wide at the top, bright at the bottom.
    float spread = 0.1 + 0.05 * h;
    o += c * exp(-da * da / (spread * spread)) * exp(-max(h - 0.2, 0.0) * 0.45) * sm(0.0, 0.3, h);
  }
  return o;
}

// How strong the beam from above is toward d.
float beam(vec3 d) {
  vec3 n = normalize(cross(SPOT, POOL));
  float off = abs(dot(d, n));
  float along = dot(d - SPOT, POOL - SPOT) / dot(POOL - SPOT, POOL - SPOT);
  if (along < 0.0 || along > 1.0 || dot(d, vec3(0.0, 0.0, -1.0)) < 0.3) return 0.0;
  float width = mix(0.025, 0.16, along);
  return exp(-off * off / (width * width)) * (0.4 + 0.6 * (1.0 - along));
}

// The wall toward d (d above the floor's horizon line where it meets the wall).
vec3 wall(vec3 d) {
  float hz = max(length(d.xz), 1e-4);
  float h = max(EYE + d.y * ROOM / hz, 0.0);         // where d meets the wall, above the floor
  float front = 0.5 + 0.5 * cos(azOf(d));
  vec3 o = vec3(0.023, 0.022, 0.021) + wallLight(azOf(d), h) + vec3(0.03, 0.025, 0.02) * exp(-h * 0.9)
    + vec3(0.035, 0.03, 0.026) * front * front * exp(-pow((h - 2.2) / 2.0, 2.0));   // a soft wash on the wall ahead
  return o * (1.0 - 0.6 * sm(4.0, 9.0, h));           // the ceiling dark
}

vec3 room(vec3 d) {
  float hz = max(length(d.xz), 1e-4);
  if (EYE + d.y * ROOM / hz > 0.0) return wall(d);
  // The floor: lit near the wall, and glossy, holding the wall's light mirrored, softer, fading close to you.
  float dist = EYE / max(-d.y, 1e-4);
  float toWall = ROOM - dist * hz;
  vec3 o = vec3(0.022, 0.021, 0.02) + wallLight(azOf(d), 0.3) * exp(-toWall * 0.5) * 0.7;
  vec3 m = vec3(d.x, -d.y - 2.0 * EYE * hz / ROOM, d.z);   // the mirror image of the wall seen in the floor
  o += wall(normalize(m)) * 0.3 * sm(0.0, 0.7, toWall / ROOM);
  // The cove: near the wall the floor turns up into it, so its light meets the wall's with no corner line.
  vec3 foot = wall(normalize(vec3(d.x, -EYE * hz / ROOM, d.z)));
  return mix(o, foot, exp(-toWall * 2.5));
}

// The room's light, and in alpha the beam's strength for the drifting dust.
vec4 bakeSky(vec3 d) {
  vec3 o = room(d);
  float b = beam(d);
  o += vec3(0.11, 0.085, 0.055) * b;
  o += vec3(0.25, 0.19, 0.12) * exp(-(1.0 - dot(d, SPOT)) / 0.002);       // the lamp itself
  o += vec3(0.08, 0.06, 0.04) * exp(-(1.0 - dot(d, POOL)) / 0.02);        // its pool on the floor
  o *= 0.96 + 0.08 * fbmH(d * 60.0, 3);
  return vec4(o, b);
}

vec3 live(vec3 d, float pix) {
  vec4 b = sky(d);
  vec3 o = b.rgb;
  // Dust in the beam: fine specks turning slowly round you, twinkling as they catch the light.
  float a = uTime * turnsPerLoop(2.0);
  vec3 q = vec3(d.x * cos(a) - d.z * sin(a), d.y, d.x * sin(a) + d.z * cos(a));
  o += stars(q, 220.0, 0.12, 1.2, pix, 0.7) * vec3(1.0, 0.85, 0.62) * b.a;
  return o;
}
