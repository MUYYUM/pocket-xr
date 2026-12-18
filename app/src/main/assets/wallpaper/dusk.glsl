// Dusk: the last light after sunset over layered hills in haze, thin clouds drifting, the first stars.

const float SUN_AZ = -0.85;

vec4 bakeRidges(float az) {
  float far = 0.028 + 0.075 * fbmH(ring(az, 2.4, 2.0), 7);
  float mid = 0.008 + 0.06 * fbmH(ring(az, 3.6, 7.0), 7);
  float near = -0.03 + 0.065 * fbmH(ring(az, 5.3, 11.0), 6);
  return vec4(far, mid, near, 0.0);
}

// The sky's light: amber at the horizon by the sun, rose above it, violet, then night overhead.
vec3 duskSky(vec3 d) {
  float y = d.y;
  float toSun = cos(azOf(d) - SUN_AZ);
  float near = 0.5 + 0.5 * toSun;                         // 1 toward the sun, 0 away
  vec3 o;
  if (y < 0.07) o = mix(vec3(0.75, 0.40, 0.18), vec3(0.55, 0.25, 0.24), sm(0.0, 0.07, y));
  else if (y < 0.28) o = mix(vec3(0.55, 0.25, 0.24), vec3(0.20, 0.13, 0.28), sm(0.07, 0.28, y));
  else o = mix(vec3(0.20, 0.13, 0.28), vec3(0.03, 0.035, 0.09), sm(0.28, 0.9, y));
  // Away from the sun the warm bands fade into blue grey (the Earth's shadow rising opposite it).
  float low = 1.0 - sm(0.0, 0.5, y);
  o = mix(o, mix(vec3(0.10, 0.10, 0.18), o, 0.35), low * (1.0 - near) * 0.85);
  o *= 0.55 + 0.45 * near;
  float glow = exp(-(1.0 - toSun) * 6.0) * exp(-max(y, 0.0) * 5.0);
  o += vec3(0.45, 0.22, 0.07) * glow;
  return o;
}

// The sky without clouds, and in alpha the clouds' cover: the live pass moves them.
vec4 bakeSky(vec3 d) {
  float az = azOf(d);
  float y = d.y;
  float c = fbmH(vec3(cos(az) * 3.0, y * 26.0, sin(az) * 3.0), 7);
  float wisps = fbmH(vec3(cos(az) * 14.0, y * 90.0, sin(az) * 14.0), 5);
  float cloud = sm(0.5, 0.72, c * 0.8 + wisps * 0.3) * sm(0.02, 0.07, y) * (1.0 - sm(0.2, 0.36, y));
  return vec4(duskSky(d), cloud);
}

vec3 live(vec3 d, float pix) {
  float az = azOf(d);
  float y = d.y;
  vec3 o = sky(d).rgb;
  float toSun = cos(az - SUN_AZ);
  float lit = 0.5 + 0.5 * toSun;
  // Clouds drift slowly to the right, lit warm from below on the sun's side.
  float drift = uTime * turnsPerLoop(1.0);
  float cloud = sky(dirOf(az - drift, asin(clamp(y, -1.0, 1.0)))).a;
  vec3 cc = mix(vec3(0.16, 0.11, 0.17), vec3(0.85, 0.42, 0.25), lit * lit) * (0.6 + 0.4 * (1.0 - sm(0.05, 0.3, y)));
  o = mix(o, cc, cloud * 0.75);
  o += stars(d, 300.0, 0.025, 0.7, pix, 0.2) * sm(0.3, 0.8, y) * (1.0 - cloud);
  // The hills, sharp at every pixel: the far ones in haze, the middle ones lit along their tops, the near ones dark.
  vec4 r = ridges(az);
  float away = max(lit, 0.6);
  vec3 far = mix(vec3(0.30, 0.17, 0.22), vec3(0.20, 0.12, 0.20), 1.0 - lit) * mix(0.75, 1.0, sm(r.x - 0.06, r.x, y));
  o = mix(o, far * away, below(y, r.x, pix));
  vec3 mid = vec3(0.12, 0.07, 0.13) + vec3(0.25, 0.10, 0.03) * exp(-max(r.y - y, 0.0) / 0.003) * lit * lit;
  o = mix(o, mid * away, below(y, r.y, pix));
  // The near ground as a real plane, warmer far off toward the sun where the last light lies along it.
  // The near ground as a real plane: broad soft patches of grass that shrink toward the horizon, warmer far off toward
  // the sun where the last light lies along it.
  float patches = groundTex(d, 1.7, 9.0, pix, 4);
  float distant = sm(-0.3, 0.0, y);
  vec3 grass = vec3(0.05, 0.035, 0.065) * (0.6 + 0.8 * sm(0.3, 0.7, patches));
  vec3 near = mix(grass, vec3(0.05, 0.035, 0.07), sm(-0.01, 0.01, y))
    + vec3(0.05, 0.025, 0.02) * distant * lit * lit;
  o = mix(o, near, below(y, r.z, pix));
  return o;
}
