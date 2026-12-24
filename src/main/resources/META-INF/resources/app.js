const $ = id => document.getElementById(id), canvas = $('map'), calm = matchMedia('(prefers-reduced-motion: reduce)').matches;
const gl = canvas.getContext('webgl2', {antialias: false, powerPreference: 'high-performance'});
if (!gl) $('words').textContent = 'This page needs WebGL 2.';
const HDR = gl.getExtension('EXT_color_buffer_float'), ZONES = 264;
const zones = []; for (const z of await (await fetch('zones.json')).json()) zones[z.id] = z;

// ---- shaders ----
const COMMON = `#version 300 es
precision highp float; precision highp sampler2D;
uniform mat4 view; uniform sampler2D state; uniform float time;
vec3 ramp(float v) { // from the dark, over violet and red, to taxi yellow
  vec3 a = vec3(.014, .018, .055), b = vec3(.13, .04, .38), c = vec3(.86, .10, .32), d = vec3(1., .60, .06), e = vec3(1.25, 1.05, .55);
  return v < .3 ? mix(a, b, v / .3) : v < .6 ? mix(b, c, (v - .3) / .3) : v < .85 ? mix(c, d, (v - .6) / .25) : mix(d, e, (v - .85) / .15);
}`;
const program = (vertex, fragment) => {
  const p = gl.createProgram();
  for (const [type, text] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, fragment]]) {
    const s = gl.createShader(type); gl.shaderSource(s, COMMON + text); gl.compileShader(s);
    if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s)); gl.attachShader(p, s);
  }
  gl.linkProgram(p); if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p));
  const at = {}; for (let i = 0; i < gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS); i++) { const n = gl.getActiveUniform(p, i).name; at[n] = gl.getUniformLocation(p, n); }
  return {p, at};
};
const block = program(`
layout(location = 0) in vec4 a; layout(location = 1) in vec3 b; // place, height from 0 to 1, zone; direction, length along the wall
flat out vec4 s; flat out float id; out vec3 p; out vec3 n; out float along; out float up;
void main() { s = texelFetch(state, ivec2(int(a.w), 0), 0); id = a.w; float h = .03 + s.x; p = vec3(a.xy, a.z * h); n = vec3(b.xy, 0.); along = b.z; up = a.z; gl_Position = view * vec4(p, 1.); }`, `
flat in vec4 s; flat in float id; in vec3 p; in vec3 n; in float along; in float up; uniform vec3 eye; uniform float picking; out vec4 o;
float noise(vec2 v) { return fract(sin(dot(v, vec2(12.9898, 78.233))) * 43758.5453); }
void main() {
  if (picking > 0.) { o = vec4(mod(id, 256.) / 255., id > 255. ? 1. : 0., 0., 1.); return; }
  vec3 hot = ramp(s.y), c; float far = length(p - eye);
  if (dot(n, n) < .5) c = hot * (.34 + .5 * s.y) + vec3(.004, .005, .012);
  else {
    float light = .35 + .65 * max(0., dot(n, normalize(vec3(-.55, -.75, .3)))), rise = p.z / max(.03 + s.x, .001);
    c = hot * (.10 + .55 * rise * rise) * light;
    vec2 w = vec2(along * 7., p.z * 9.); vec2 g = fract(w); float on = step(.52, noise(floor(w) + id)) * smoothstep(.16, .28, g.x) * smoothstep(.9, .78, g.x) * smoothstep(.24, .36, g.y) * smoothstep(.86, .74, g.y);
    c += mix(hot, vec3(1., .82, .5), .55) * on * .5 * smoothstep(.12, .5, s.x) * smoothstep(62., 18., far) * (.75 + .25 * sin(time * .7 + 40. * noise(floor(w))));
  }
  c += vec3(1., .78, .16) * s.z * (dot(n, n) < .5 ? .28 : .14 * up);
  o = vec4(c * exp(-max(far - 45., 0.) * .012), 1.);
}`);
const edge = program(`
layout(location = 0) in vec4 a; flat out vec4 s; out vec3 p;
void main() { s = texelFetch(state, ivec2(int(a.w), 0), 0); p = vec3(a.xy, .035 + s.x); gl_Position = view * vec4(p, 1.); gl_Position.z -= .0004 * gl_Position.w; }`, `
flat in vec4 s; in vec3 p; uniform vec3 eye; out vec4 o;
void main() { o = vec4((ramp(min(1., s.y * 1.05 + .13)) * (.55 + 1.15 * s.y) + vec3(1., .85, .4) * s.z) * exp(-max(length(p - eye) - 45., 0.) * .012), .85); }`);
const ground = program(`
out vec2 p; void main() { p = (vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2. - 1.) * 190.; gl_Position = view * vec4(p, -.01, 1.); }`, `
in vec2 p; uniform vec3 eye; out vec4 o;
void main() { vec2 g = abs(fract(p / 2.) - .5), w = fwidth(p / 2.); float line = max(smoothstep(.5 - w.x * 1.2, .5, g.x), smoothstep(.5 - w.y * 1.2, .5, g.y)), far = length(p); o = vec4(vec3(.0035, .0045, .014) + vec3(.010, .014, .042) * line * exp(-far * .035), 1.) * exp(-max(far - 26., 0.) * .035); o.a = 1.; }`);
const trail = program(`
layout(location = 0) in vec4 a; layout(location = 1) in vec4 b; // from, to; zones, weight, phase
uniform vec2 size; out float s; out float side; flat out vec2 w;
vec3 at(float s) { float d = length(a.zw - a.xy); vec2 za = vec2(texelFetch(state, ivec2(int(b.x), 0), 0).x, texelFetch(state, ivec2(int(b.y), 0), 0).x); return vec3(mix(a.xy, a.zw, s), mix(za.x, za.y, s) + .05 + 4. * s * (1. - s) * (.35 + d * .26)); }
void main() {
  s = float(gl_VertexID >> 1) / 32.; side = float(gl_VertexID & 1) * 2. - 1.; w = b.zw;
  vec4 p = view * vec4(at(s), 1.), q = view * vec4(at(s + .01), 1.); vec2 d = normalize((q.xy / q.w - p.xy / p.w) * size + 1e-5);
  p.xy += vec2(-d.y, d.x) * side * (1.3 + 3.4 * sqrt(b.z)) / size * p.w * 1.6; gl_Position = p;
}`, `
in float s; in float side; flat in vec2 w; uniform float shown; out vec4 o;
void main() {
  float beats = 1. + floor(w.x * 2.5), run = fract(s * beats - time * (.22 + .1 * w.y) * beats + w.y * 7.), head = pow(run, 7.), soft = 1. - side * side;
  vec3 c = mix(vec3(.95, .28, .22), vec3(1., .80, .30), head) * (.10 + 1.7 * head) * (.25 + .9 * sqrt(w.x)) * soft * smoothstep(0., .05, s) * smoothstep(1., .96, s);
  o = vec4(c * shown, 0.);
}`);
const FULL = `out vec2 uv; void main() { uv = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.; gl_Position = vec4(uv * 2. - 1., 0., 1.); }`;
const blur = program(FULL, `in vec2 uv; uniform sampler2D image; uniform vec2 way; uniform float least; out vec4 o;
void main() { vec3 c = vec3(0.); float all = 0.; for (int i = -7; i <= 7; i++) { float w = exp(-float(i * i) / 18.); vec3 t = texture(image, uv + way * float(i)).rgb; c += w * max(t - least, 0.); all += w; } o = vec4(c / all, 1.); }`);
const finish = program(FULL, `in vec2 uv; uniform sampler2D image, glow, haze; uniform vec2 size; out vec4 o;
void main() { vec3 c = texture(image, uv).rgb + texture(glow, uv).rgb * .95 + texture(haze, uv).rgb * .8; vec2 v = uv - .5; c *= 1. - dot(v, v) * .75; c = 1. - exp(-c * 1.35); c = pow(c, vec3(1. / 2.1)); o = vec4(c + (fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453) - .5) / 255., 1.); }`);

// ---- the shape of the city ----
const mesh = (data, stride, layout) => {
  const vao = gl.createVertexArray(); gl.bindVertexArray(vao); gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer()); gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(data), gl.STATIC_DRAW);
  let offset = 0; layout.forEach((n, i) => { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, n, gl.FLOAT, false, stride * 4, offset * 4); offset += n; }); return {vao, count: data.length / stride};
};
const solid = [], lines = [];
for (const z of zones) if (z) {
  for (let i = 0; i < z.triangles.length; i += 2) solid.push(z.triangles[i], z.triangles[i + 1], 1, z.id, 0, 0, 0);
  for (const ring of z.rings) for (let i = 0, along = 0; i + 3 < ring.length; i += 2) {
    const [x, y, u, v] = ring.slice(i, i + 4), length = Math.hypot(u - x, v - y) || 1e-6, nx = (v - y) / length, ny = (x - u) / length, end = along + length;
    solid.push(x, y, 0, z.id, nx, ny, along, u, v, 0, z.id, nx, ny, end, u, v, 1, z.id, nx, ny, end, x, y, 0, z.id, nx, ny, along, u, v, 1, z.id, nx, ny, end, x, y, 1, z.id, nx, ny, along);
    lines.push(x, y, 1, z.id, u, v, 1, z.id); along = end;
  }
}
const city = mesh(solid, 7, [4, 3]), rims = mesh(lines, 4, [4]), nothing = gl.createVertexArray();
const flowVao = gl.createVertexArray(), flowBuffer = gl.createBuffer(); let flows = 0, shown = 0;
gl.bindVertexArray(flowVao); gl.bindBuffer(gl.ARRAY_BUFFER, flowBuffer);
for (const i of [0, 1]) { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, 4, gl.FLOAT, false, 32, i * 16); gl.vertexAttribDivisor(i, 1); }

// height, heat and light of each zone: now, and where they are going
const now = new Float32Array(ZONES * 4), goal = new Float32Array(ZONES * 4), stateTexture = gl.createTexture();
const texture = (t, inside, w, h, format, type, filter, data = null) => { gl.bindTexture(gl.TEXTURE_2D, t); gl.texImage2D(gl.TEXTURE_2D, 0, inside, w, h, 0, format, type, data); for (const k of [gl.TEXTURE_MIN_FILTER, gl.TEXTURE_MAG_FILTER]) gl.texParameteri(gl.TEXTURE_2D, k, filter); for (const k of [gl.TEXTURE_WRAP_S, gl.TEXTURE_WRAP_T]) gl.texParameteri(gl.TEXTURE_2D, k, gl.CLAMP_TO_EDGE); return t; };

// ---- where the light goes before it reaches the screen ----
let W = 0, H = 0, scene, small = [];
const target = (w, h) => { const t = texture(gl.createTexture(), HDR ? gl.RGBA16F : gl.RGBA8, w, h, gl.RGBA, HDR ? gl.HALF_FLOAT : gl.UNSIGNED_BYTE, gl.LINEAR), f = gl.createFramebuffer(); gl.bindFramebuffer(gl.FRAMEBUFFER, f); gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, t, 0); return {t, f, w, h}; };
const drop = o => { gl.deleteTexture(o.t); gl.deleteFramebuffer(o.f); };
const resize = () => {
  const ratio = Math.min(devicePixelRatio, 2), w = Math.round(innerWidth * ratio), h = Math.round(innerHeight * ratio); if (w === W && h === H) return; W = canvas.width = w; H = canvas.height = h;
  if (scene) { drop(scene); small.forEach(drop); scene.buffers.forEach(b => gl.deleteRenderbuffer(b)); gl.deleteFramebuffer(scene.many); }
  scene = target(W, H); small = [4, 4, 16, 16].map(k => target(Math.ceil(W / k), Math.ceil(H / k)));
  scene.many = gl.createFramebuffer(); gl.bindFramebuffer(gl.FRAMEBUFFER, scene.many);
  scene.buffers = [[gl.COLOR_ATTACHMENT0, HDR ? gl.RGBA16F : gl.RGBA8], [gl.DEPTH_ATTACHMENT, gl.DEPTH_COMPONENT24]].map(([where, what]) => { const b = gl.createRenderbuffer(); gl.bindRenderbuffer(gl.RENDERBUFFER, b); gl.renderbufferStorageMultisample(gl.RENDERBUFFER, 4, what, W, H); gl.framebufferRenderbuffer(gl.FRAMEBUFFER, where, gl.RENDERBUFFER, b); return b; });
};
const spot = target(1, 1); { const depth = gl.createRenderbuffer(); gl.bindRenderbuffer(gl.RENDERBUFFER, depth); gl.renderbufferStorage(gl.RENDERBUFFER, gl.DEPTH_COMPONENT24, 1, 1); gl.bindFramebuffer(gl.FRAMEBUFFER, spot.f); texture(spot.t, gl.RGBA8, 1, 1, gl.RGBA, gl.UNSIGNED_BYTE, gl.NEAREST); gl.framebufferRenderbuffer(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.RENDERBUFFER, depth); }

// ---- the camera ----
const camera = {x: 3, y: -1, far: 95, turn: -.75, tilt: 1.0}, aim = {x: 2, y: 1.5, far: 40, turn: -.32, tilt: .86}; let eye = [0, 0, 0], view, touched = -1e9;
const times = (a, b) => { const o = new Float32Array(16); for (let c = 0; c < 4; c++) for (let r = 0; r < 4; r++) for (let k = 0; k < 4; k++) o[c * 4 + r] += a[k * 4 + r] * b[c * 4 + k]; return o; };
const look = () => {
  const {x, y, far, turn, tilt} = camera, ct = Math.cos(tilt), st = Math.sin(tilt), cz = Math.cos(turn), sz = Math.sin(turn), back = [sz * ct, -cz * ct, st], right = [cz, sz, 0], up = [-sz * st, cz * st, ct];
  eye = [x + back[0] * far, y + back[1] * far, back[2] * far]; const f = 1 / Math.tan(.36), near = .5, end = 400, dot = v => -(v[0] * eye[0] + v[1] * eye[1] + v[2] * eye[2]);
  return times(new Float32Array([f * H / W, 0, 0, 0, 0, f, 0, 0, 0, 0, (end + near) / (near - end), -1, 0, 0, 2 * end * near / (near - end), 0]), new Float32Array([right[0], up[0], back[0], 0, right[1], up[1], back[1], 0, right[2], up[2], back[2], 0, dot(right), dot(up), dot(back), 1]));
};
const project = (x, y, z) => { const w = view[3] * x + view[7] * y + view[11] * z + view[15]; return [(.5 + .5 * (view[0] * x + view[4] * y + view[8] * z + view[12]) / w) * innerWidth, (.5 - .5 * (view[1] * x + view[5] * y + view[9] * z + view[13]) / w) * innerHeight]; };

// ---- one picture ----
const use = (q, more = {}) => { gl.useProgram(q.p); if (q.at.view) gl.uniformMatrix4fv(q.at.view, false, more.view ?? view); if (q.at.state) { gl.activeTexture(gl.TEXTURE0); gl.bindTexture(gl.TEXTURE_2D, stateTexture); gl.uniform1i(q.at.state, 0); } if (q.at.time) gl.uniform1f(q.at.time, clock); if (q.at.eye) gl.uniform3fv(q.at.eye, eye); if (q.at.size) gl.uniform2f(q.at.size, W, H); };
const into = o => { gl.bindFramebuffer(gl.FRAMEBUFFER, o?.f ?? null); gl.viewport(0, 0, o?.w ?? W, o?.h ?? H); };
const image = (q, name, slot, t) => { gl.activeTexture(gl.TEXTURE0 + slot); gl.bindTexture(gl.TEXTURE_2D, t); gl.uniform1i(q.at[name], slot); };
let clock = 0, before = 0;
const frame = ms => {
  const dt = Math.min(.05, (ms - before) / 1000); before = ms; clock += calm ? 0 : dt; resize();
  const ease = 1 - Math.exp(-dt * 4.2); for (let i = 0; i < now.length; i++) now[i] += (goal[i] - now[i]) * (i % 4 === 2 ? 1 - Math.exp(-dt * 16) : ease);
  if (ms - touched > 9000 && !calm) aim.turn += dt * .022; const slow = 1 - Math.exp(-dt * 1.9); for (const k in aim) camera[k] += (aim[k] - camera[k]) * (ms - touched < 9000 ? 1 - Math.exp(-dt * 11) : slow); shown += ((flows ? 1 : 0) - shown) * ease;
  view = look(); gl.activeTexture(gl.TEXTURE0); texture(stateTexture, gl.RGBA32F, ZONES, 1, gl.RGBA, gl.FLOAT, gl.NEAREST, now);
  gl.bindFramebuffer(gl.FRAMEBUFFER, scene.many); gl.viewport(0, 0, W, H); gl.clearColor(.0012, .0016, .005, 1); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); gl.enable(gl.DEPTH_TEST); gl.disable(gl.BLEND);
  use(ground); gl.bindVertexArray(nothing); gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
  use(block); gl.uniform1f(block.at.picking, 0); gl.bindVertexArray(city.vao); gl.drawArrays(gl.TRIANGLES, 0, city.count);
  gl.enable(gl.BLEND); gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA); use(edge); gl.bindVertexArray(rims.vao); gl.drawArrays(gl.LINES, 0, rims.count);
  if (flows) { gl.blendFunc(gl.ONE, gl.ONE); gl.depthMask(false); use(trail); gl.uniform1f(trail.at.shown, shown); gl.bindVertexArray(flowVao); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 66, flows); gl.depthMask(true); }
  gl.disable(gl.BLEND); gl.disable(gl.DEPTH_TEST); gl.bindFramebuffer(gl.READ_FRAMEBUFFER, scene.many); gl.bindFramebuffer(gl.DRAW_FRAMEBUFFER, scene.f); gl.blitFramebuffer(0, 0, W, H, 0, 0, W, H, gl.COLOR_BUFFER_BIT, gl.NEAREST);
  gl.bindVertexArray(nothing); let from = scene.t;
  small.forEach((o, i) => { into(o); use(blur); image(blur, 'image', 0, from); gl.uniform1f(blur.at.least, i ? 0 : .30); gl.uniform2f(blur.at.way, i % 2 ? 0 : 1.2 / o.w, i % 2 ? 1.2 / o.h : 0); gl.drawArrays(gl.TRIANGLES, 0, 3); from = o.t; });
  into(null); use(finish); image(finish, 'image', 0, scene.t); image(finish, 'glow', 1, small[1].t); image(finish, 'haze', 2, small[3].t); gl.drawArrays(gl.TRIANGLES, 0, 3);
  tags(); requestAnimationFrame(frame);
};

// ---- names on the map ----
const signs = Array.from({length: 7}, () => { const d = document.createElement('div'); d.style.opacity = 0; $('labels').append(d); return d; }); let named = [], over = 0;
const say = zone => answer?.values[zone] >= 0 && answer.counts[zone] ? text(answer.values[zone]) : 'too few trips';
const tags = () => {
  const taken = []; const list = [...(over ? [over] : []), ...named.filter(z => z !== over)].slice(0, signs.length);
  signs.forEach((d, i) => {
    const zone = list[i]; if (!zone) { d.style.opacity = 0; return; } const z = zones[zone];
    if (d.dataset.zone !== `${zone} ${answer?.serial}`) { d.dataset.zone = `${zone} ${answer?.serial}`; d.innerHTML = '<span></span><small></small>'; d.firstChild.textContent = z.name; d.lastChild.textContent = say(zone); d.wide = d.offsetWidth; }
    const [x, y] = project(z.at[0], z.at[1], .05 + now[zone * 4]), left = x - d.wide / 2, top = y - 46, box = [left - 6, top - 6, left + d.wide + 6, top + 36], words = $('answer').getBoundingClientRect(), side = $('side').getBoundingClientRect();
    const hit = b => box[0] < b[2] && box[2] > b[0] && box[1] < b[3] && box[3] > b[1], free = zone === over || !taken.some(hit) && !hit([words.left, words.top, words.right, words.bottom]) && !hit([side.left, side.top, side.right, side.bottom]) && top > 0 && top < innerHeight - 190;
    if (free) taken.push(box); d.className = zone === over ? 'over' : ''; d.style.opacity = free ? 1 : 0; d.style.transform = `translate(${left}px, ${top}px)`;
  });
};

// ---- what the server says ----
let answer, serial = 0, asked = '', socket, wish = {};
const SAY = {trips: v => `${Math.round(v).toLocaleString('en')} trips`, fare: v => `$${v.toFixed(2)}`, farePerMile: v => `$${v.toFixed(2)} a mile`, tipPercent: v => `${v.toFixed(1)}%`, miles: v => `${v.toFixed(1)} miles`, minutes: v => `${v.toFixed(0)} minutes`, speed: v => `${v.toFixed(1)} mph`}, text = v => SAY[answer.show](v);
const count = (el, to) => { const from = Number(el.dataset.n ?? 0), start = performance.now(); el.dataset.n = to; const step = t => { const k = calm ? 1 : Math.min(1, (t - start) / 700), e = 1 - (1 - k) ** 3; el.textContent = Math.round(from + (to - from) * e).toLocaleString('en'); if (k < 1 && Number(el.dataset.n) === to) requestAnimationFrame(step); }; requestAnimationFrame(step); };
const paint = m => {
  answer = {...m, serial: ++serial}; const real = m.values.map((v, i) => i && m.counts[i] && v >= 0 ? v : -1), good = real.filter(v => v >= 0), most = Math.max(...good, 1e-9), least = m.show === 'trips' || good.length < 3 ? 0 : Math.min(...good);
  real.forEach((v, i) => { const k = v < 0 ? 0 : (v - least) / (most - least || 1), heat = v < 0 ? 0 : m.show === 'trips' ? k ** .72 : .08 + .92 * k ** 1.3; goal[i * 4] = v < 0 ? 0 : m.show === 'trips' ? 5.2 * k ** .8 : .15 + 3.4 * k ** 1.6; goal[i * 4 + 1] = heat; });
  const top = Math.max(1, m.flows[2] ?? 1), data = []; for (let i = 0; i < m.flows.length; i += 3) { const [a, b, n] = m.flows.slice(i, i + 3); if (zones[a] && zones[b]) data.push(...zones[a].at, ...zones[b].at, a, b, n / top, (a * 37 + b * 91) % 101 / 101); }
  flows = data.length / 8; shown = 0; gl.bindBuffer(gl.ARRAY_BUFFER, flowBuffer); gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(data), gl.DYNAMIC_DRAW);
  named = m.best.map(b => b.zone); count($('looked'), m.looked); $('time').textContent = `searched in ${m.millis.toFixed(0)} ms on the GPU`; $('what').textContent = m.title; $('overall').textContent = m.trips ? m.overall : 'no trips';
  $('best').replaceChildren(...m.best.map(b => { const li = document.createElement('li'); li.innerHTML = '<span></span><span></span><i></i>'; li.children[0].textContent = zones[b.zone].name; li.children[1].textContent = text(m.values[b.zone]); li.children[2].style.width = `${100 * m.values[b.zone] / most}%`; li.onpointerenter = () => light(b.zone); li.onpointerleave = () => light(0); li.onclick = () => visit(b.zone); return li; }));
  week(m.hours); if (m.trips) fly(real);
};
const fly = values => { // to where most of it is
  const w = []; for (let i = 0; i + 2 < Math.min(answer.flows.length, 360); i += 3) for (const z of [answer.flows[i], answer.flows[i + 1]]) w.push([z, answer.flows[i + 2]]); const most = Math.max(...values); values.forEach((v, z) => { if (v > most * .4) w.push([z, answer.counts[z]]); });
  const all = w.reduce((s, [, n]) => s + n, 0) || 1, mean = k => w.reduce((s, [z, n]) => s + (zones[z]?.at[k] ?? 0) * n, 0) / all, x = mean(0), y = mean(1), spread = Math.sqrt(w.reduce((s, [z, n]) => s + ((zones[z].at[0] - x) ** 2 + (zones[z].at[1] - y) ** 2) * n, 0) / all);
  Object.assign(aim, {x: x + .5, y: y - .4, far: Math.min(58, Math.max(23, 14 + spread * 3.4)), tilt: .72 + .08 * (serial % 3), turn: -.45 + .4 * (serial % 3)}); touched = -1e9;
};
const visit = zone => { Object.assign(aim, {x: zones[zone].at[0], y: zones[zone].at[1], far: 15}); touched = -1e9; };
const light = zone => { if (over) goal[over * 4 + 2] = 0; over = zone; if (zone) goal[zone * 4 + 2] = 1; };
const DAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'], pen = $('week').getContext('2d'); $('week').width = 576; $('week').height = 196;
const heat = v => { const s = [[24, 26, 52], [86, 40, 150], [226, 56, 104], [255, 176, 40], [255, 238, 170]], k = Math.min(3.999, v * 4), i = Math.floor(k), f = k - i; return `rgb(${s[i].map((c, j) => c + (s[i + 1][j] - c) * f).join()})`; };
const week = hours => { const most = Math.max(1, ...hours); pen.clearRect(0, 0, 576, 196); hours.forEach((n, i) => { pen.fillStyle = heat(n / most); pen.beginPath(); pen.roundRect(i % 24 * 24 + 1.5, Math.floor(i / 24) * 28 + 1.5, 21, 25, 5); pen.fill(); }); };
$('week').onpointermove = e => { const h = Math.min(23, Math.floor(e.offsetX / 12)), d = Math.min(6, Math.floor(e.offsetY / 14)); if (answer && d >= 0) $('hour').textContent = `${DAYS[d]}, ${h}:00 to ${h + 1}:00: ${answer.hours[d * 24 + h].toLocaleString('en')} trips`; };
$('week').onpointerleave = () => { $('hour').textContent = 'midnight to midnight, Monday to Sunday'; };

const KEYS = {dates: ['dates', 'months']};
const receive = e => {
  const m = JSON.parse(e.data);
  if (m.kind === 'filter') {
    wish = JSON.parse(m.json); $('chips').replaceChildren(...Object.entries(m.words).map(([key, words]) => { const b = document.createElement('button'); b.textContent = words; b.title = 'Search again without this'; b.onclick = () => { const next = {...wish}; for (const k of KEYS[key] ?? [key]) delete next[k]; if (key === 'paid' && !wish.paid) return; ask(JSON.stringify(next), asked); }; return b; }), ...m.unknown.map(u => { const i = document.createElement('em'); i.textContent = `not found: ${u}`; return i; }));
  } else if (m.kind === 'answer') paint(m);
  else { $('ask').classList.remove('busy'); $('words').classList.remove('wait'); $('words').replaceChildren(...(m.text ?? '').split(/\s+/).flatMap((w, i) => { const s = document.createElement('span'); s.textContent = w; s.style.animationDelay = `${i * 38}ms`; return [s, ' ']; })); document.body.dataset.done = String(serial); }
};
const connect = () => { socket = new WebSocket(`${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/city`); socket.onmessage = receive; socket.onclose = () => { $('server').className = 'down'; $('ask').classList.remove('busy'); setTimeout(connect, 1500); }; socket.onopen = () => { $('server').className = ''; months = 0; }; };
const ask = (question, label = question) => { if (!question.trim() || socket?.readyState !== 1) return; asked = label; $('asked').textContent = label; $('ask').classList.add('busy'); $('words').classList.add('wait'); if (!question.startsWith('{')) $('chips').replaceChildren(); socket.send(question); };
$('ask').onsubmit = e => { e.preventDefault(); const q = $('question').value || $('question').placeholder; $('question').value = ''; $('question').blur(); ask(q); };
$('all').onclick = () => { asked = ''; $('asked').textContent = ''; $('chips').replaceChildren(); $('words').textContent = 'New York by taxi, a whole year of it. Ask anything.'; socket.send(''); };

// ---- ideas, code, server ----
const IDEAS = ['Where do people go on Friday nights?', 'Late airport trips with big tips', 'Where do taxis start on New Year\'s Eve?', 'How fast are taxis at rush hour?', 'Trips over 60 dollars from Midtown', 'Where do trips from JFK end?', 'Rides from Brooklyn to Manhattan at 3 am'];
$('ideas').append(...IDEAS.slice(1, 6).map(q => { const b = document.createElement('button'); b.textContent = q; b.onclick = () => ask(q); return b; }));
let idea = 0; setInterval(() => { if (!$('question').value) $('question').placeholder = IDEAS[idea = (idea + 1) % IDEAS.length]; }, 4200);
const escape = s => s.replace(/[&<>]/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;'}[c]));
const highlight = s => escape(s).replace(/(\/\*[\s\S]*?\*\/|\/\/.*)|(@\w+)|\b(\d[\d_.]*f?)\b|\b(static|final|void|int|float|double|boolean|String|var|return|if|else|for|new|private|public|record|this|true|false|null|instanceof|switch|case|default)\b/g, (all, c, a, n, k) => c ? `<span class="c">${c}</span>` : a ? `<span class="a">${a}</span>` : n ? `<span class="n">${n}</span>` : `<span class="k">${k}</span>`);
let code; const select = tab => { document.querySelectorAll('[data-tab]').forEach(b => { b.ariaSelected = String(b.dataset.tab === tab); }); $('code').innerHTML = highlight(code[tab]); $('code').scrollTop = 0; };
document.querySelectorAll('[data-tab]').forEach(b => { b.onclick = () => select(b.dataset.tab); });
$('show').onclick = async () => { const opening = $('panel').hidden; if (opening) { code = await (await fetch('/api/code')).json(); select('search'); } $('panel').hidden = !opening; $('show').ariaPressed = String(opening); $('show').textContent = opening ? 'Hide the code' : 'Show the code'; };
$('about').onclick = () => { $('sources').hidden = !$('sources').hidden; $('about').ariaPressed = String(!$('sources').hidden); };
let months = 0; const poll = async () => {
  try {
    const [s, q] = await Promise.all(['server', 'status'].map(async p => (await fetch(`/api/${p}`)).json())); $('server').className = '';
    $('server-name').textContent = `Quarkus ${s.version ?? ''}`; $('server-facts').textContent = q.problem ? `The trips did not load: ${q.problem}` : `Java ${s.java}, process ${s.pid}, started in ${s.startMillis} ms${s.aotCache ? ' with a Leyden cache' : ''} · ${q.months} of ${q.wanted} months on the GPU${q.months < q.wanted ? `, next one ${Math.round(q.loading * 100)}%` : ''}`;
    if (q.months !== months && !asked && socket?.readyState === 1) { months = q.months; socket.send(''); }
    setTimeout(poll, q.months < q.wanted ? 700 : 5000);
  } catch { $('server').className = 'down'; $('server-facts').textContent = 'does not answer'; setTimeout(poll, 1500); }
};

// ---- hands ----
let drag = null; canvas.oncontextmenu = e => e.preventDefault();
canvas.onpointerdown = e => { canvas.setPointerCapture(e.pointerId); drag = {x: e.clientX, y: e.clientY, move: e.button === 2 || e.shiftKey, far: 0}; };
canvas.onpointermove = e => {
  if (drag) { const dx = e.clientX - drag.x, dy = e.clientY - drag.y; drag.x = e.clientX; drag.y = e.clientY; drag.far += Math.abs(dx) + Math.abs(dy); touched = performance.now();
    if (drag.move) { const k = aim.far / innerHeight * .75, c = Math.cos(camera.turn), s = Math.sin(camera.turn); aim.x -= (dx * c - dy * s) * k; aim.y -= (dx * s + dy * c) * k; aim.x += 0; } else { aim.turn -= dx * .005; aim.tilt = Math.min(1.5, Math.max(.16, aim.tilt + dy * .004)); } }
  else light(pick(e.clientX, e.clientY));
};
canvas.onpointerup = () => { const click = drag && drag.far < 5; drag = null; if (click && over) ask(JSON.stringify({...wish, from: [`=${zones[over].name}`], to: undefined, side: 'to', show: wish.show ?? 'trips'}), `Trips from ${zones[over].name}`); };
canvas.onpointerleave = () => light(0);
canvas.onwheel = e => { e.preventDefault(); aim.far = Math.min(110, Math.max(5, aim.far * Math.exp(e.deltaY * .001))); touched = performance.now(); };
const pick = (x, y) => { // draws only the dot under the pointer
  const u = 2 * x / innerWidth - 1, v = 1 - 2 * y / innerHeight, zoom = new Float32Array([innerWidth, 0, 0, 0, 0, innerHeight, 0, 0, 0, 0, 1, 0, -u * innerWidth, -v * innerHeight, 0, 1]), dot = new Uint8Array(4);
  into(spot); gl.clearColor(0, 0, 0, 1); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); gl.enable(gl.DEPTH_TEST); gl.disable(gl.BLEND); use(block, {view: times(zoom, view)}); gl.uniform1f(block.at.picking, 1); gl.bindVertexArray(city.vao); gl.drawArrays(gl.TRIANGLES, 0, city.count); gl.readPixels(0, 0, 1, 1, gl.RGBA, gl.UNSIGNED_BYTE, dot); return (dot[1] ? 256 : 0) + dot[0];
};

connect(); requestAnimationFrame(frame); poll(); window.city = {camera, aim, ask, goal, now, project, zones};
const first = new URLSearchParams(location.search).get('q'); if (first) { const wait = setInterval(() => { if (socket.readyState === 1 && months) { clearInterval(wait); ask(first); } }, 200); }
