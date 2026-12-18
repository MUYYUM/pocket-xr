// Renders Pocket XR's wallpaper scenes on a PC exactly as the app draws them (the same shader files, the same bake and
// live passes), for reviewing art and for the phone's preview tiles.
//
//   node tools/wallpaper-preview/render.js <jobs.json>
//
// Each job: { scene, out, kind: "glasses" | "sphere", w, h, yaw, pitch, hfov, vfov, time, gain, lift }
// "glasses" is a view through a camera (one eye of the Aura is about 61 by 36 degrees at 1920 by 1080); "sphere" the
// whole 360 picture. lift (for the phone's tiles) raises dark values by that power, as a phone in daylight is far
// brighter than the glasses' dark-adapted view. An out ending .jpg is written as JPEG (quality 0.9), else PNG.
// Needs Playwright with Chromium (WebGL 2 in software is fine, just slow).
//
// The phone's tiles (assets/wallpaper/previews): node tools/wallpaper-preview/render.js tools/wallpaper-preview/previews.json
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');

const dir = path.join(__dirname, '..', '..', 'app', 'src', 'main', 'assets', 'wallpaper');
const read = (f) => fs.readFileSync(path.join(dir, f), 'utf8');

function program(scene, main) {
  return '#version 300 es\n' + read('common.glsl') + '\n' + read(scene + '.glsl') + '\n' + read(main);
}

async function main() {
  const jobs = JSON.parse(fs.readFileSync(process.argv[2], 'utf8'));
  const browser = await chromium.launch({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'] });
  const page = await browser.newPage();
  page.on('console', (m) => { if (!/GPU stall|Driver Message/.test(m.text())) console.log('page:', m.text()); });
  await page.setContent('<canvas id=c></canvas>');
  for (const job of jobs) {
    const src = {
      liveVs: read('live.vert'), bakeVs: read('bake.vert'),
      live: program(job.scene, 'main_live.glsl'), sky: program(job.scene, 'main_bake_sky.glsl'), ridges: program(job.scene, 'main_bake_ridges.glsl'),
    };
    const png = await page.evaluate(draw, { src, job });
    fs.mkdirSync(path.dirname(job.out), { recursive: true });
    fs.writeFileSync(job.out, Buffer.from(png.split(',')[1], 'base64'));
    console.log('wrote', job.out);
  }
  await browser.close();
}

// In the page: the same passes as WallpaperGl.
function draw({ src, job }) {
  const c = document.getElementById('c');
  c.width = job.w; c.height = job.h;
  const gl = c.getContext('webgl2', { preserveDrawingBuffer: true, antialias: false });
  gl.getExtension('EXT_color_buffer_float');
  const compile = (type, s) => { const o = gl.createShader(type); gl.shaderSource(o, s); gl.compileShader(o); if (!gl.getShaderParameter(o, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(o)); return o; };
  const link = (vs, fs) => { const p = gl.createProgram(); gl.attachShader(p, compile(gl.VERTEX_SHADER, vs)); gl.attachShader(p, compile(gl.FRAGMENT_SHADER, fs)); gl.bindAttribLocation(p, 0, 'aPos'); gl.linkProgram(p); if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p)); return p; };
  const quad = gl.createBuffer();
  gl.bindBuffer(gl.ARRAY_BUFFER, quad);
  gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-0.5, -0.5, 0.5, -0.5, -0.5, 0.5, 0.5, 0.5]), gl.STATIC_DRAW);
  gl.enableVertexAttribArray(0);
  gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);

  // The noise texture: the hash's lattice, 64 a side, as WallpaperGl.noiseTexture makes it.
  const N = 64;
  const vals = new Float32Array(N * N * N);
  for (let z = 0; z < N; z++) for (let y = 0; y < N; y++) for (let x = 0; x < N; x++) {
    let h = (Math.imul(x, 374761393) + Math.imul(y, 668265263) + Math.imul(z, 1274126177)) >>> 0;
    h = Math.imul((h ^ (h >>> 13)) >>> 0, 1274126177) >>> 0;
    h = (h ^ (h >>> 16)) >>> 0;
    vals[(z * N + y) * N + x] = (h & 0xFFFFFF) / 16777216;
  }
  const tex = (unit, target) => { const t = gl.createTexture(); gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(target, t); return t; };
  tex(2, gl.TEXTURE_3D);
  gl.texImage3D(gl.TEXTURE_3D, 0, gl.R32F, N, N, N, 0, gl.RED, gl.FLOAT, vals);
  // R32F is not filterable in WebGL without an extension; R16F is: convert.
  gl.texImage3D(gl.TEXTURE_3D, 0, gl.R16F, N, N, N, 0, gl.RED, gl.FLOAT, vals);
  for (const [k, v] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.REPEAT], [gl.TEXTURE_WRAP_T, gl.REPEAT], [gl.TEXTURE_WRAP_R, gl.REPEAT]]) gl.texParameteri(gl.TEXTURE_3D, k, v);

  const bake = (fs, w, h, unit, wrapT) => {
    const t = tex(unit, gl.TEXTURE_2D);
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA16F, w, h, 0, gl.RGBA, gl.HALF_FLOAT, null);
    for (const [k, v] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.REPEAT], [gl.TEXTURE_WRAP_T, wrapT]]) gl.texParameteri(gl.TEXTURE_2D, k, v);
    const fb = gl.createFramebuffer();
    gl.bindFramebuffer(gl.FRAMEBUFFER, fb);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, t, 0);
    gl.activeTexture(gl.TEXTURE0 + 5); // nothing bound where the target is sampled
    const p = link(src.bakeVs, fs);
    gl.useProgram(p);
    gl.uniform2f(gl.getUniformLocation(p, 'uSize'), w, h);
    gl.uniform1i(gl.getUniformLocation(p, 'uNoise'), 2);
    gl.uniform1i(gl.getUniformLocation(p, 'uSky'), 6);
    gl.uniform1i(gl.getUniformLocation(p, 'uRidges'), 7);
    gl.uniform1f(gl.getUniformLocation(p, 'uTime'), 0);
    gl.viewport(0, 0, w, h);
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
    gl.bindFramebuffer(gl.FRAMEBUFFER, null);
  };
  bake(src.ridges, 8192, 1, 1, gl.CLAMP_TO_EDGE);
  bake(src.sky, 4096, 2048, 0, gl.CLAMP_TO_EDGE);

  // The eye: a projection and the head's turn, inverted, as SpaceRenderer gives WallpaperGl.
  const rad = Math.PI / 180;
  let invVp;
  if (job.kind === 'sphere') invVp = null;
  else {
    const tx = Math.tan(job.hfov * rad / 2), ty = Math.tan(job.vfov * rad / 2);
    const yaw = (job.yaw || 0) * rad, pitch = (job.pitch || 0) * rad;
    // Camera to world: pitch about x, then yaw about y (positive yaw looks right).
    const cy = Math.cos(yaw), sy = Math.sin(yaw), cp = Math.cos(pitch), sp = Math.sin(pitch);
    const R = (v) => { const y1 = v[1] * cp - v[2] * sp, z1 = v[1] * sp + v[2] * cp; return [v[0] * cy - z1 * sy, y1, v[0] * sy + z1 * cy]; };
    // inverse(P * V) maps ndc (x, y, 1, 1) to a point on the ray: build it directly, column major.
    const ex = R([tx, 0, 0]), ey = R([0, ty, 0]), ez = R([0, 0, -1]);
    invVp = [ex[0], ex[1], ex[2], 0, ey[0], ey[1], ey[2], 0, 0, 0, 0, 0, ez[0], ez[1], ez[2], 1];
    // ndc.z is 1 and w 1: (x*ex + y*ey + 0 + ez) / 1.
    invVp[8] = 0; invVp[11] = 0;
  }
  let p;
  if (invVp) {
    p = link(src.liveVs, src.live);
    gl.useProgram(p);
    gl.uniformMatrix4fv(gl.getUniformLocation(p, 'uInvTop'), false, invVp);
    gl.uniformMatrix4fv(gl.getUniformLocation(p, 'uInvBottom'), false, invVp);
    gl.uniform1f(gl.getUniformLocation(p, 'uRowBlend'), 0);
  } else {
    // The whole sphere: the live pass with a direction from each pixel's place in the picture.
    const vs = '#version 300 es\nlayout(location = 0) in vec2 aPos; out vec3 vTop; out vec3 vBottom; out float vRow; out vec2 vUv;\nvoid main(){ vUv = aPos + 0.5; vTop = vec3(0); vBottom = vec3(0); vRow = 0.0; gl_Position = vec4(aPos * 2.0, 0.0, 1.0); }';
    const fs = src.live.replace('vec3 d = normalize(mix(vTop, vBottom, vRow));', 'vec3 d = dirOf((vUv.x - 0.5) * TAU, (vUv.y - 0.5) * PI);').replace('in float vRow;', 'in float vRow;\nin vec2 vUv;');
    p = link(vs, fs);
    gl.useProgram(p);
  }
  gl.uniform1i(gl.getUniformLocation(p, 'uSky'), 0);
  gl.uniform1i(gl.getUniformLocation(p, 'uRidges'), 1);
  gl.uniform1i(gl.getUniformLocation(p, 'uNoise'), 2);
  gl.uniform1f(gl.getUniformLocation(p, 'uTime'), job.time || 0);
  gl.uniform1f(gl.getUniformLocation(p, 'uGain'), job.gain == null ? 1 : job.gain);
  gl.viewport(0, 0, job.w, job.h);
  gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
  const jpeg = /\.jpe?g$/i.test(job.out);
  if (!job.lift && !jpeg) return c.toDataURL('image/png');
  // Read back (bottom row first), lifted, into a 2D canvas the right way up.
  const px = new Uint8Array(job.w * job.h * 4);
  gl.readPixels(0, 0, job.w, job.h, gl.RGBA, gl.UNSIGNED_BYTE, px);
  const out = document.createElement('canvas');
  out.width = job.w; out.height = job.h;
  const g = out.getContext('2d');
  const img = g.createImageData(job.w, job.h);
  const k = job.lift || 1;
  for (let y = 0; y < job.h; y++) for (let x = 0; x < job.w; x++) {
    const i = ((job.h - 1 - y) * job.w + x) * 4, o = (y * job.w + x) * 4;
    for (let ch = 0; ch < 3; ch++) img.data[o + ch] = Math.round(255 * Math.pow(px[i + ch] / 255, k));
    img.data[o + 3] = 255;
  }
  g.putImageData(img, 0, 0);
  return out.toDataURL(jpeg ? 'image/jpeg' : 'image/png', 0.9);
}

main().catch((e) => { console.error(e.message); process.exit(1); });
