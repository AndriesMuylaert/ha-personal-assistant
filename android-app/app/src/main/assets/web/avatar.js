// The avatar: a 3D head drawn with plain WebGL 1, so the same shaders can run on the tablet (OpenGL ES 2).
// fine: with pores and smooth edges. Leave it out on a slow tablet.
const Avatar = (canvas, D, fine = true) => {
  const gl = canvas.getContext('webgl', {alpha: true, antialias: fine, premultipliedAlpha: true, powerPreference: 'high-performance'});
  if (!gl) return null;
  const dec = (s, T) => { const b = atob(s), u = new Uint8Array(b.length); for (let i = 0; i < b.length; i++) u[i] = b.charCodeAt(i); return new T(u.buffer); };
  const V = {
    add: (a, b) => [a[0] + b[0], a[1] + b[1], a[2] + b[2]], sub: (a, b) => [a[0] - b[0], a[1] - b[1], a[2] - b[2]],
    mul: (a, s) => [a[0] * s, a[1] * s, a[2] * s], mix: (a, b, t) => [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t],
    cross: (a, b) => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]],
    norm: a => { const l = Math.hypot(...a) || 1; return [a[0] / l, a[1] / l, a[2] / l]; }
  };
  const clamp = (x, a = 0, b = 1) => Math.max(a, Math.min(b, x));
  const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a)); return t * t * (3 - 2 * t); };

  // ---------- Shaders ----------
  const LIGHT = `
  precision highp float;
  uniform vec3 eye; uniform float glow; uniform float time; uniform vec3 tint;
  float edge = 1.;
  vec3 env(vec3 r){                       // a dark room with a soft box in front and blue strips at the sides
    vec3 c = mix(vec3(.010,.022,.05), vec3(.06,.13,.24), smoothstep(-.6,1.,r.y));
    c += vec3(.95,1.,1.08)*1.5*smoothstep(.55,.95, dot(r, normalize(vec3(-.35,.75,.75))));
    c += vec3(.75,.85,1.)*.5*smoothstep(.8,.97, dot(r, normalize(vec3(.75,.25,.6))));
    c += tint*1.5*smoothstep(.18,.0,abs(r.x-.86+.1*r.y))*smoothstep(-.9,.2,r.y);
    c += tint*1.5*smoothstep(.18,.0,abs(r.x+.86-.1*r.y))*smoothstep(-.9,.2,r.y);
    return c; }
  vec3 lit(vec3 n, vec3 v, vec3 base, float gloss, float metal, float skin, float ao){
    vec3 k = normalize(mix(vec3(-.3,.62,.8),vec3(-.16,.50,.9),skin));
    float nk = dot(n,k);
    vec3 wrap = vec3(.48,.36,.32)*skin;
    vec3 dk = clamp((vec3(nk)+wrap)/(1.+wrap), 0., 1.); dk = mix(dk, dk*dk, .12*skin);
    vec3 diff = base*(dk*mix(vec3(.80,.86,.96),vec3(.86,.82,.85),skin) + (.5+.5*n.y)*vec3(.03,.07,.13) + vec3(.03,.05,.09));
    float side = abs(n.x);
    float rl = pow(clamp(dot(n,normalize(vec3(-.97,.10,-.10))),0.,1.),mix(2.2,3.2,skin)), rr = pow(clamp(dot(n,normalize(vec3(.97,.10,-.10))),0.,1.),mix(2.2,3.2,skin));
    vec3 rim = (tint*mix(rl+rr,pow(rl+rr,2.),skin)*mix(1.5+.9*skin,1.3,metal) + vec3(.35,.5,.5)*pow(rl+rr,4.)*skin)*edge;
    vec3 h = normalize(k+v); float nh = max(dot(n,h),0.);
    float pw = mix(10.,160.,gloss*gloss);
    float fr = .04+.96*pow(1.-max(dot(n,v),0.),5.);
    vec3 r = reflect(-v,n);
    vec3 spec = vec3(1.)*pow(nh,pw)*(pw+8.)/25.*mix(.06,.22,gloss)*step(0.,nk) + vec3(.9,.95,1.)*pow(nh,14.)*.085*skin + env(r)*mix(fr*gloss*.9, 1., metal)*mix(vec3(1.),base*1.5,metal);
    return (diff*(1.-metal*.85) + rim*mix(base,vec3(1.),.35)*.9 + spec)*ao; }
  vec3 tone(vec3 c){ c = c*.98; return pow(clamp((c*(2.51*c+.03))/(c*(2.43*c+.59)+.14),0.,1.), vec3(1./1.12)); }`;
  const POSE = `
  uniform mat4 proj; uniform mat3 rot; uniform vec3 pivot; uniform vec3 shift; uniform float jaw;
  vec3 pose(vec3 p, float w){ vec3 q = rot*(p-pivot)+pivot+shift; return mix(p,q,w); }`;
  const FS_FACE = (fine ? '#define FINE\n' : '') + LIGHT + `
  varying vec3 N; varying vec3 P; varying vec2 uvv; varying float tg;
  float hs(vec2 p){ p = fract(p*vec2(123.34,456.21)); p += dot(p,p+45.32); return fract(p.x*p.y); }
  float vn(vec2 p){ vec2 i = floor(p), f = fract(p); f = f*f*(3.-2.*f); return mix(mix(hs(i),hs(i+vec2(1.,0.)),f.x),mix(hs(i+vec2(0.,1.)),hs(i+vec2(1.,1.)),f.x),f.y); }
  float nz(vec2 u){ return vn(u*420.)*.6+vn(u*900.)*.4; }
  uniform sampler2D skinT; uniform sampler2D maskT;
  void main(){
    vec3 n = normalize(N), v = normalize(eye-P);
    #ifdef FINE
    vec2 e1 = vec2(.0011,0.); float n0 = nz(uvv), nx = nz(uvv+e1.xy), ny = nz(uvv+e1.yx);
    n = normalize(n + vec3(n0-nx, n0-ny, 0.)*.10*(1.-texture2D(maskT,uvv).b));
    #endif
    vec4 a = texture2D(skinT,uvv); vec4 m = texture2D(maskT,uvv);
    vec3 base = pow(a.rgb,vec3(2.0));
    float plate = m.b; edge = mix(smoothstep(.34,.45,abs(uvv.x-.5)),1.,plate); float fall = mix(1.04,.70,smoothstep(.03,.36,abs(uvv.x-.5)))*mix(1.,.80,smoothstep(.42,.20,uvv.y));
    float ao = 1.-.5*smoothstep(1.2,2.,tg)-.25*smoothstep(.1,1.,tg)*(1.-smoothstep(1.,1.3,tg));
    ao *= mix(1., .55, smoothstep(-6.0,-9.,P.y)*(1.-smoothstep(1.,5.,P.z)));
    vec3 c = lit(n,v,base,mix(m.g,.82,plate),0.,1.-plate,ao);
    c *= mix(vec3(.70,.765,.83)*fall,vec3(.92),plate);
    float scan = .82+.18*sin(uvv.y*90.-time*3.);
    c += tint*m.r*glow*1.9*scan + vec3(.6,.9,1.)*pow(m.r,3.)*glow*.9;
    gl_FragColor = vec4(tone(c),1.);
  }`;
  const VS_FACE = `attribute vec3 p; attribute vec3 n; attribute vec2 uv; attribute float t; varying vec3 N; varying vec3 P; varying vec2 uvv; varying float tg;` + POSE + `
  void main(){ N = rot*n; P = pose(p,1.); uvv = uv; tg = t; gl_Position = proj*vec4(P,1.); }`;
  const VS_BODY = `attribute vec3 p; attribute vec3 n; attribute vec4 c; attribute vec4 m; varying vec3 N; varying vec3 P; varying vec4 C; varying vec4 M; varying vec3 O;` + POSE + `
  void main(){ vec3 q = p; float y = p.y+.5, z = p.z+2.; vec3 j = vec3(0., y*.9638-z*-.2667*-1.-y, y*.2667+z*.9638-z); q += j*jaw*m.w;
    N = normalize(mix(n,rot*n,m.z)); P = pose(q,m.z); C = c; M = m; O = p; gl_Position = proj*vec4(P,1.); }`;
  const FS_BODY = LIGHT + `
  uniform float level;
  varying vec3 N; varying vec3 P; varying vec4 C; varying vec4 M; varying vec3 O;
  void main(){
    vec3 n = normalize(N), v = normalize(eye-P); if(dot(n,v)<0.) n = -n;
    vec3 c;
    if(M.y>1.5){
      float x = abs(O.x), y = O.y; vec3 W1 = vec3(.50,.55,.62), DK = vec3(.014,.019,.03), ST = vec3(.16,.19,.24);
      #define AA(d,w) (1.-smoothstep((w),(w)+.05,abs(d)))
      float vee = 1.05+.13*clamp(-12.-y,0.,7.); float neckl = -11.55-.07*x, top = -12.45-.05*x, line = -19.4+.24*x+.35*smoothstep(4.,7.,x);
      vec3 b = mix(vec3(.17,.20,.26),W1,smoothstep(line-.03,line+.03,y)); float gl = .82, mt = .07, em = 0.;
      float panel = smoothstep(vee+.2,vee+.25,x)*smoothstep(top+.03,top-.03,y);
      float s1 = AA(y-line,.07), s2 = AA(x-6.3-.16*(y+15.),.05)*step(y,top-.1), s3 = AA(y+14.4-.5*(x-4.),.045)*step(4.2,x)*step(x,6.3+.16*(y+15.));
      b = mix(b,DK,max(s1,max(s2,s3))); em += AA(y-line+.22,.05)*step(3.,x)*.9;
      b = mix(DK,b,panel); mt = mix(0.,mt,panel); gl = mix(.35,gl,panel);
      float rail = smoothstep(vee-.12,vee-.08,x)*(1.-smoothstep(vee+.08,vee+.12,x))*step(y,top); em += rail*.95;
      vec3 charge = vec3(0.);
      if(level<0.){                       // no battery: only a light
        float core = smoothstep(.62,.56,x)*smoothstep(-13.9,-13.96,y)*smoothstep(-18.1,-18.04,y); float fr = smoothstep(.86,.82,x)*smoothstep(-13.6,-13.66,y)*smoothstep(-18.4,-18.34,y);
        b = mix(b,ST,fr*(1.-core)); em += core*(.75+.25*sin(y*9.+time*3.));
      } else {                            // the battery of the tablet, full up to its level
        float inside = smoothstep(.66,.61,x)*smoothstep(-14.16,-14.21,y)*smoothstep(-18.09,-18.04,y), fr = smoothstep(.87,.82,x)*smoothstep(-13.92,-13.97,y)*smoothstep(-18.34,-18.29,y);
        fr = max(fr,smoothstep(.40,.35,x)*smoothstep(-13.68,-13.73,y)*step(-14.,y));
        float h = (y+18.04)/3.84, part = abs(fract(h*10.)-.5), cell = smoothstep(.47,.40,part)*smoothstep(.60,.54,x);
        b = mix(b,mix(vec3(.50,.55,.62),vec3(.004,.02,.012),inside),fr); mt = mix(mt,.1,fr*(1.-inside));
        charge = (level<=.205 ? vec3(1.,.10,.07) : level<=.505 ? vec3(1.,.24,.02) : vec3(.10,.95,.28))*inside*cell*mix(.07,1.15*(.8+.3*(1.-x/.6)),step(h,level));
      }
      c = lit(n,v,b,gl,mt,0.,1.) + (tint*1.5+vec3(.25,.4,.45))*em*glow + charge;
      c *= mix(.45,1.,smoothstep(-9.8,-11.6,y));
    } else {
      c = lit(n,v,C.rgb,M.x,M.y,0.,1.);
      c *= mix(1.,.35,smoothstep(-5.7,-7.,P.y)*smoothstep(-11.,-7.5,P.y)*step(abs(P.x),5.5));
      c += (tint*1.5+vec3(.25,.4,.45))*C.a*glow;
    }
    c *= 1.-.75*smoothstep(-16.,-27.,P.y);
    gl_FragColor = vec4(tone(c),1.);
  }`;
  const FS_HAIR = `precision highp float; uniform vec3 eye; uniform vec3 tint; varying vec3 N; varying vec3 P; varying vec4 C;
  void main(){                            // two long highlights that follow the strands
    vec3 n = normalize(N), v = normalize(eye-P); float nv = abs(dot(n,v)), s = C.a;
    vec3 t = normalize(cross(n,vec3(0.,.15,1.))+vec3(0.,.001,0.)), h = normalize(vec3(-.3,.9,.7)+v*1.18); float th = dot(t,h);
    vec3 c = C.rgb*(.25+.75*clamp(n.y*.5+.5,0.,1.))*(.5+.8*s) + vec3(.14,.20,.32)*pow(max(0.,1.-th*th),30.)*s*.8 + tint*(1.-nv)*(1.-nv)*.40*(.35+.9*s);
    c *= 1.-.75*smoothstep(-16.,-27.,P.y); gl_FragColor = vec4(c*1.55/(1.+c),1.);
  }`;
  const FS_EYE = LIGHT + `
  varying vec3 N; varying vec3 P; varying vec4 C; varying vec4 M; varying vec3 O;
  uniform vec3 look; uniform vec3 eyeC; uniform float pupil; uniform float lid;
  void main(){
    vec3 n = normalize(N), v = normalize(eye-P); vec3 o = normalize(O-eyeC);
    vec3 up = normalize(cross(look,vec3(1.,0.,0.))); vec3 rt = cross(up,look);
    vec2 q = vec2(dot(o,rt),dot(o,up)); float d = length(q); float fwd = dot(o,look); if(fwd<0.) d = 2.;
    float a = atan(q.y,q.x); float R = .40;
    vec3 white = vec3(.40,.44,.50);
    float fib = .5+.5*sin(a*46.+sin(a*13.)*3.); float fib2 = .5+.5*sin(a*19.+2.);
    vec3 iris = mix(vec3(.02,.09,.18), vec3(.14,.44,.68), smoothstep(R,.12,d)*.75+fib*.22);
    iris += vec3(.20,.52,.70)*smoothstep(.07,0.,abs(d-pupil-.07))*.55*(.6+.4*fib2);
    iris *= .66*mix(1.,.16,smoothstep(R*.82,R,d));
    iris += tint*glow*.12*smoothstep(R,.18,d)*(.7+.3*fib);
    iris *= .72+.55*smoothstep(.15,-.3,q.y);     // light gathers in the lower half
    vec3 base = mix(iris, white, smoothstep(R-.012,R+.03,d));
    base = mix(vec3(.002,.004,.01), base, smoothstep(pupil-.02,pupil+.02,d));
    float ring = smoothstep(.014,.0,abs(d-R*.74)); base += tint*ring*glow*.10*step(.45,fract(a*1.91+time*.15));
    float lidShade = smoothstep(.50,-.08,o.y+lid);
    float side = 1.-.62*smoothstep(.34,.80,abs(o.x)); vec3 flesh = vec3(.30,.19,.20);
    base = mix(base, flesh, smoothstep(.66,.80,abs(o.x)));
    vec3 c = base*(.42+.62*max(0.,dot(n,normalize(vec3(-.3,.5,.85)))))*mix(.22,1.,lidShade)*side;
    vec3 r = reflect(-v,n);
    c += vec3(1.)*smoothstep(.972,.985,dot(r,normalize(vec3(-.30,.52,.80))))*.95;
    c += tint*.5*smoothstep(.975,.99,dot(r,normalize(vec3(.45,-.25,.86))));
    gl_FragColor = vec4(tone(c),1.);
  }`;
  const prog = (vs, fs) => {
    const p = gl.createProgram();
    for (const [t, s] of [[gl.VERTEX_SHADER, vs], [gl.FRAGMENT_SHADER, fs]]) {
      const o = gl.createShader(t); gl.shaderSource(o, s); gl.compileShader(o);
      if (!gl.getShaderParameter(o, gl.COMPILE_STATUS)) throw Error(gl.getShaderInfoLog(o));
      gl.attachShader(p, o);
    }
    ['p', 'n', 'c', 'm'].forEach((a, i) => gl.bindAttribLocation(p, i, a));
    gl.linkProgram(p);
    const u = {}; for (let i = 0, n = gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS); i < n; i++) { const k = gl.getActiveUniform(p, i).name; u[k] = gl.getUniformLocation(p, k); }
    return {p, u, a: k => gl.getAttribLocation(p, k)};
  };
  const pFace = prog(VS_FACE, FS_FACE), pBody = prog(VS_BODY, FS_BODY), pEye = prog(VS_BODY, FS_EYE), pHair = prog(VS_BODY, FS_HAIR);

  // ---------- Textures ----------
  let seed = 7, loaded = 0; const rnd = () => (seed = (seed * 16807) % 2147483647) / 2147483647;
  const tex = (source, unit) => {
    const t = gl.createTexture(), c = new Image();
    gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, t);
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGB, 1, 1, 0, gl.RGB, gl.UNSIGNED_BYTE, new Uint8Array(unit ? [0, 90, 0] : [205, 180, 176]));
    c.onload = () => { loaded++; gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, t); gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, true); gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGB, gl.RGB, gl.UNSIGNED_BYTE, c); gl.generateMipmap(gl.TEXTURE_2D); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR); const x = gl.getExtension('EXT_texture_filter_anisotropic'); if (x) gl.texParameterf(gl.TEXTURE_2D, x.TEXTURE_MAX_ANISOTROPY_EXT, 8); };
    c.src = source;
  };
  tex(D.skin, 0); tex(D.mask, 1);

  // ---------- Face mesh ----------
  const nV = D.n, base = Float32Array.from(dec(D.pos, Int16Array), x => x / 3000), idx = dec(D.idx, Uint16Array);
  const pos = new Float32Array(base), nor0 = Float32Array.from(dec(D.nor, Int8Array), x => x / 127), nor = new Float32Array(nor0), last = {};
  const M = {}; for (const n in D.morph) M[n] = {i: dec(D.morph[n].i, Uint16Array), d: Float32Array.from(dec(D.morph[n].d, Int16Array), x => x / 4000), j: dec(D.morph[n].j, Uint16Array), n: Float32Array.from(dec(D.morph[n].n, Int8Array), x => x / 40)};
  const buf = (data, use = gl.STATIC_DRAW, t = gl.ARRAY_BUFFER) => { const b = gl.createBuffer(); gl.bindBuffer(t, b); gl.bufferData(t, data, use); return b; };
  const bPos = buf(pos, gl.DYNAMIC_DRAW), bNor = buf(nor, gl.DYNAMIC_DRAW), bUv = buf(dec(D.uv, Uint16Array)), bTag = buf(Float32Array.from(dec(D.tag, Uint8Array), x => x / 100)), bIdx = buf(idx, gl.STATIC_DRAW, gl.ELEMENT_ARRAY_BUFFER);
  // ---------- Everything around the face ----------
  // three meshes: what moves with the head, the hair, and the body that stands still
  const none = () => ({p: [], n: [], c: [], m: [], i: []}), A = none(), HAIRS = none(), STILL = none();
  const WHITE = {c: [.50, .55, .62], g: .8, k: .06}, CHROME = {c: [.55, .6, .68], g: .9, k: .85}, DARK = {c: [.018, .024, .036], g: .55, k: .25}, BLACK = {c: [.008, .01, .016], g: .7, k: .35}, GLOW = {c: [.1, .5, .8], g: .5, k: 0, e: 1}, COPPER = {c: [.42, .24, .15], g: .8, k: .8}, STEEL = {c: [.16, .19, .24], g: .85, k: .8}, HAIR = {c: [.014, .016, .024], g: .4, k: -1};
  // rows of points become a surface. mat(r, c) gives the material, w the part that moves with the head.
  let MAP = null; const HEADMAP = ([x, y, z]) => [x * .80, y > 3 ? 3 + (y - 3) * 1.26 : y + .4 * smooth(3, 1, y), z - .6], BODYMAP = ([x, y, z]) => y > -9 ? [x * .92, y + 2.9, z] : [x, -6.1 + .5 * (Math.max(y, -18) + 9) + .9 * Math.min(0, y + 18), z];
  const surf = (R, mat, {close = 0, head = 1, jaw = 0, into} = {}) => {
    into = into || (head === 0 ? STILL : typeof mat === 'function' && mat(0, 0, R[0][0]).k === -1 ? HAIRS : A);
    if (MAP) R = R.map(q => q.map(MAP)); const r = R.length, c = R[0].length, o = into.p.length / 3, hw = typeof head === 'function' ? head : () => head, jf = typeof jaw === 'function' ? jaw : () => jaw;
    for (let y = 0; y < r; y++) for (let x = 0; x < c; x++) {
      const P = R[y][x], xa = close ? R[y][(x - 1 + c) % c] : R[y][Math.max(0, x - 1)], xb = close ? R[y][(x + 1) % c] : R[y][Math.min(c - 1, x + 1)], ya = R[Math.max(0, y - 1)][x], yb = R[Math.min(r - 1, y + 1)][x];
      const N = V.norm(V.cross(V.sub(xb, xa), V.sub(yb, ya))), t = typeof mat === 'function' ? mat(y, x, P) : mat;
      into.p.push(...P); into.n.push(...N); into.c.push(...t.c, t.e || 0); into.m.push(t.g, t.k, hw(P, y, x), jf(P, y, x));
    }
    for (let y = 0; y < r - 1; y++) for (let x = 0; x < (close ? c : c - 1); x++) { const a = o + y * c + x, b = o + y * c + (x + 1) % c; into.i.push(a, b, a + c, b, b + c, a + c); }
  };
  const spline = (P, n) => { const o = []; for (let j = 0; j < n; j++) { const f = j / (n - 1) * (P.length - 1), i = Math.min(P.length - 2, f | 0), t = f - i, a = P[Math.max(0, i - 1)], b = P[i], c = P[i + 1], d = P[Math.min(P.length - 1, i + 2)]; o.push(b.map((_, q) => .5 * (2 * b[q] + (c[q] - a[q]) * t + (2 * a[q] - 5 * b[q] + 4 * c[q] - d[q]) * t * t + (3 * b[q] - a[q] - 3 * c[q] + d[q]) * t * t * t))); } return o; };
  const tube = (P, rad, mat, opt = {}, seg = 12, flat = 1) => { const n = P.length, R = []; for (let i = 0; i < n; i++) { const t = V.norm(V.sub(P[Math.min(n - 1, i + 1)], P[Math.max(0, i - 1)])), u = V.norm(V.cross(t, opt.up || [0, 0, 1])), v = V.cross(u, t), r = typeof rad === 'function' ? rad(i / (n - 1)) : rad; R.push([...Array(seg)].map((_, j) => { const a = j / seg * 6.2832; return V.add(P[i], V.add(V.mul(u, Math.cos(a) * r), V.mul(v, Math.sin(a) * r * flat))); })); } surf(R, mat, {close: 1, ...opt}); };
  // profile [[radius, along, material]] turned around an axis, with hard edges between materials
  const turn = (prof, place, opt, seg = 48) => { for (let i = 0; i < prof.length - 1; i++) { const a = prof[i], b = prof[i + 1]; surf([a, b].map(q => [...Array(seg)].map((_, j) => place(q[0], j / seg * 6.2832, q[1]))), b[2], {close: 1, ...opt}); } };

  const oval = D.oval, full = L => spline(L, 90);
  // hair: one sheet of strands on each side, from the parting over the head and down past the shoulders
  for (const s of [-1, 1]) {
    MAP = null; const F = D.hl[0].map((p, i) => { const q = V.mix(p, D.hl[1][i], [.0, .05, .16, .36, .55, .52, .34, .10][i]); return [s * Math.max(0, q[0]), q[1] + .1, q[2] + .42]; });
    const at = (P, t) => { const f = clamp(t) * (P.length - 1), i = Math.min(P.length - 2, f | 0), r = f - i, a = P[Math.max(0, i - 1)], b = P[i], c = P[i + 1], d = P[Math.min(P.length - 1, i + 2)]; return [0, 1, 2].map(q => .5 * (2 * b[q] + (c[q] - a[q]) * r + (2 * a[q] - 5 * b[q] + 4 * c[q] - d[q]) * r * r + (3 * b[q] - a[q] - 3 * c[q] + d[q]) * r ** 3)); };
    const X3 = L => L.map(([x, y, z]) => [s * x, y, z]);
    const Hm = L => L.map(([x, y, z]) => [s * x * .80, y > 3 ? 3 + (y - 3) * 1.33 : y, z]), lo = (a, z, y0 = -2.5) => X3([[a * .93, y0, z], [a, -6, z + .3], [a * 1.05, -10, z + .8], [a * 1.08, -15, z + 1], [a * 1.08, -21, z + 1], [a * 1.06, -28, z + 1]]);
    const guides = [
      [F[0], F[2], F[3], F[4], V.add(F[5], [s * .15, 0, -.1]), [s * 5.75, 2.2, -2.2], ...lo(5.7, -4.4)],
      [...Hm([[0, 9.15, 3.2], [2.6, 9.1, 3.1], [5.1, 7.9, 2.2], [6.95, 5.9, .6], [7.5, 3.6, -1.2], [7.6, 1.2, -3]]), ...lo(6.5, -4.3)],
      [...Hm([[0, 9.7, -1], [2.8, 9.5, -1.2], [5.4, 8.3, -1.7], [7.3, 6.1, -2.4], [7.9, 3.6, -3.4], [8.1, .8, -4.2]]), ...lo(7.3, -4.6)],
      [...Hm([[0, 9.2, -5], [2.9, 8.9, -5.4], [5.6, 7.5, -5.8], [7.5, 5, -6.2], [8.2, 2.4, -6.4], [8.8, -.5, -6.2]]), ...lo(8.0, -5.4)],
      [...Hm([[0, 7, -8.5], [2.6, 6.2, -9], [4.8, 4.6, -9], [6.4, 2, -8.8], [7.2, -1, -8.4], [7.8, -2, -8]]), ...lo(8.0, -6.8, -4)]];
    const NS = 108, NT = 36, fine = [...Array(NS)].map(() => rnd()), wide = [...Array(NS)].map((_, i) => .5 + .5 * Math.sin(i * .55 + 2.2 * Math.sin(i * .17 + s)));
    const R = [...Array(NT)].map((_, r) => { const t = r / (NT - 1); return [...Array(NS)].map((_, k) => { const u = k / (NS - 1), G = guides.map(q => at(q, t)), p = at(G, Math.pow(u, 1.15)), low = smooth(.25, .7, t), root = smooth(0, .12, t), d = V.norm([p[0], (p[1] - 1) * (1 - low), p[2] + 3]), w = (.07 * (wide[k] - .5) * (1 + 3 * low) + .035 * (fine[k] - .5)) * root + .06 * low * Math.sin(t * 11 + k * .09); return V.add(p, V.mul(d, w)); }); });
    surf(R, (y, x) => ({...HAIR, e: clamp(.12 + .5 * fine[x] + .42 * wide[x]) * (.45 + .55 * smooth(0, .08, y / NT))}), {head: p => smooth(-17, -5, p[1])});
    // the dark hair behind the neck
    surf([...Array(12)].map((_, r) => [...Array(20)].map((_, c) => { const t = r / 11, x = c / 19 * (5.4 + 2.6 * smooth(0, .5, t)); return [s * x, -1 - t * 31, -7.5 + t * 7 + x * .05]; })), (y, x) => ({...HAIR, c: [.004, .006, .010], e: .05 + .1 * (x % 3)}), {head: p => smooth(-17, -5, p[1])});
    MAP = null; // headset
    const X = (r, a, x0) => { const x = x0 * 1.45 - .12; const c = Math.cos(a), q = Math.sin(a), k = Math.pow(c ** 4 + q ** 4, -.25); return [s * (5.62 + x), 1.75 + q * r * k * 1.0, -1.9 + c * r * k * .80]; };
    turn([[1.9, -.5, BLACK], [2.0, .15, BLACK], [2.0, .15, GLOW], [2.0, .24, GLOW], [2.25, .26, STEEL], [2.42, .38, CHROME], [2.42, .74, CHROME], [2.3, .8, BLACK], [2.3, .9, BLACK], [2.46, .94, CHROME], [2.3, 1.22, CHROME], [2.2, 1.24, GLOW], [2.06, 1.28, GLOW], [2.0, 1.28, WHITE], [1.5, 1.46, WHITE], [1.44, 1.42, BLACK], [1.2, 1.42, BLACK], [1.16, 1.5, GLOW], [1.0, 1.52, GLOW], [.98, 1.5, STEEL], [0, 1.6, STEEL]], X, {}, 64);
    for (const [y0, y1, x] of [[3.3, 3.9, .72], [.1, 1.3, .72], [-.45, -.1, 1.45]]) tube([[s * (5.62 + x), y0, .12], [s * (5.62 + x), y1, .12]], .13, GLOW, {up: [1, 0, 0]}, 8);
    tube([[s * 6.9, 3.9, -1.9], [s * 7.14, 5.3, -1.9]], t => .42 - .12 * t, CHROME, {}, 14); tube([[s * 7.12, 5.1, -1.9], [s * 7.15, 5.35, -1.9]], .36, GLOW, {}, 14);
  }
  { // band over the head, close to the hair
    const arc = (rx, ry, z) => [...Array(81)].map((_, i) => { const a = Math.PI * (i / 80), c = Math.cos(a), q = Math.sin(a), k = Math.pow(Math.abs(c) ** 2.25 + q ** 2.25, -1 / 2.25); return [c * k * rx, 2.6 + q * k * ry, z]; });
    const C = arc(7.25, 10.0, -1.9), prof = [[-.14, -.42, BLACK], [.08, -.46, CHROME], [.18, -.3, CHROME], [.18, .34, CHROME], [.06, .48, WHITE], [-.14, .42, BLACK]];
    surf(prof.map(([o, z]) => C.map(p => { const d = V.norm([p[0], p[1] - 2.6, 0]); return [p[0] + d[0] * o, p[1] + d[1] * o, p[2] + z]; })), y => prof[y][2], {});
    tube(arc(7.37, 10.12, -1.42), .10, GLOW, {}, 8); tube(arc(7.13, 9.87, -1.38), .045, GLOW, {}, 6);
  }
  MAP = null; { // jaw guard: closes the side of the head
    const low = spline(oval.slice(7, 28), 84), jawOf = p => smooth(-1.5, -4.6, p[1]) * .96;
    const prof = [[.0, .03, WHITE], [.05, -.10, WHITE], [.06, -.34, GLOW], [.05, -.50, GLOW], [.05, -.52, STEEL], [-.05, -1.8, STEEL], [-.35, -3.0, DARK], [-1.2, -4.1, DARK], [-3.2, -5, BLACK]];
    const ring = ([o, z]) => low.map(p => { const d = V.norm([p[0], p[1] + 1.5, 0]); return [p[0] + d[0] * o, p[1] + d[1] * o, p[2] + z * (1 - .25 * smooth(-4.6, -5.9, p[1]))]; });
    for (let i = 0; i < prof.length - 1; i++) surf([ring(prof[i]), ring(prof[i + 1])], prof[i + 1][2], {jaw: jawOf});
    for (const s of [-1, 1]) tube([[1.5 * s, -6.05, 2.6], [1.2 * s, -6.1, 2.7]], .1, GLOW, {jaw: .96}, 8);
  }
  MAP = null; { // neck
    const nk = p => smooth(-10.3, -5.6, p[1]), R0 = y => 2.75 + .9 * smooth(-7.6, -10.6, y), at = (r, a, y) => [Math.sin(a) * r, y, -1.9 - (-y - 5) * .05 + Math.cos(a) * r * .92], P = [];
    let y = -5.2; P.push([2.7, y, DARK]); for (let i = 0; i < 9; i++) { const r = R0(y); P.push([r, y -= .06, DARK], [r + .09, y -= .10, DARK], [r + .09, y -= .26, DARK], [r, y -= .08, i % 3 === 1 ? GLOW : BLACK], [r - .14, y -= .05, BLACK], [r - .14, y -= .12, BLACK]); } turn(P, at, {head: nk}, 64);
    surf([...Array(20)].map((_, r) => { const t = r / 19, y = -6.0 - t * 5.0, w = .95 - .25 * Math.sin(t * 3.1) + t * .25; return [...Array(17)].map((_, c) => { const q = c / 16 * 2 - 1; return [q * w, y, .95 + t * .55 - q * q * .35]; }); }), (r, c) => Math.abs(c - 8) < 1 && r % 5 < 3 && r > 2 ? {...GLOW, e: .8} : c < 2 || c > 14 ? STEEL : {...DARK, g: .8}, {head: nk});
    for (const s of [-1, 1]) {
      [[1.45, .75, .25, DARK], [2.0, .35, .22, COPPER], [2.5, -.25, .30, DARK], [2.95, -1.1, .24, STEEL]].forEach(([x, z, r, m]) => tube(spline([[s * x * .95, -5.5, z - .3], [s * x, -7.4, z], [s * x * 1.14, -9.2, z + .1], [s * (x * 1.42 + .25), -11.2, z + .5]], 30), r, m === DARK ? y => (y % 9 === 4 ? {...STEEL} : {...DARK, g: .9, k: .5}) : m, {head: nk}, 14));
      tube(spline([[s * 1.75, -5.7, .8], [s * 1.82, -7.4, .98], [s * 2.1, -9.2, 1.05], [s * 2.8, -11, 1.3]], 24), .055, GLOW, {head: nk}, 8); tube(spline([[s * 2.9, -5.6, -.2], [s * 2.98, -7.6, -.1], [s * 3.4, -9.4, .0], [s * 4.3, -11, .3]], 24), .07, GLOW, {head: nk}, 8);
    }
  }
  { // body: one slender shell with seams
    const K = [[-9.6, 3.3, 2.9], [-10.5, 4.9, 3.5], [-11.3, 7.6, 4.1], [-12.1, 9.3, 4.7], [-14, 9.5, 5.5], [-17, 8.9, 6.0], [-20, 8.0, 5.5], [-24, 6.9, 4.8], [-29, 6.6, 4.7]], prof = spline(K, 84), N = 61;
    const pt = (r, c) => { const [y, wx, wz] = prof[r], a = (c / (N - 1) * 2 - 1) * 1.62, x = Math.sin(a) * wx, soft = Math.exp(-(((Math.abs(x) - 3.9) / 2.7) ** 2) - ((y + 16.8) / 2.5) ** 2) * 1.35 - .35 * Math.exp(-((x / .9) ** 2)) * smooth(-13, -16, y) * smooth(-22, -18, y); return [x, y - .05 * Math.abs(x) * (r < 30 ? 1 : 0), -1.9 + Math.cos(a) * wz + soft]; };
    surf([...Array(84)].map((_, r) => [...Array(N)].map((_, c) => pt(r, c))), {c: [.5, .55, .62], g: .8, k: 2}, {head: 0});
    for (const s of [-1, 1]) {
      // raised collar
      surf([...Array(14)].map((_, j) => [...Array(22)].map((_, i) => { const u = i / 21, v = j / 13, x = 3.0 + u * 5.2; return [s * (x + v * .55), -9.75 - u * 1.75 - v * (2.0 + .5 * u), 2.35 - u * 2.1 + Math.sin(v * 2.7) * 1.15 + .5 * v]; })), (j, i) => j === 1 || (i === 4 && j > 3 && j < 11) ? {...GLOW, e: .9} : j === 0 ? CHROME : i < 2 || i > 19 || j > 11 ? STEEL : WHITE, {head: 0});
      // shoulder cap and a slim arm
      { const c = [s * 11.3, -14.7, -1.7], R = []; for (let j = 0; j <= 30; j++) { const b = .03 + j / 30 * 1.95; R.push([...Array(56)].map((_, i) => { const a = i / 56 * 6.2832, q = Math.sin(b); return [c[0] + Math.cos(a) * q * 3.1 + s * (1 - Math.cos(b)) * .35, c[1] + Math.cos(b) * (b < 1.57 ? 3.5 : 6), c[2] + Math.sin(a) * q * 3.9]; })); } surf(R, y => y === 25 ? {...GLOW, e: .95} : y === 24 || y === 26 ? BLACK : y > 26 ? STEEL : y === 12 ? {c: [.10, .12, .16], g: .8, k: .2} : WHITE, {close: 1, head: 0}); }
      turn([[.72, .0, STEEL], [.62, .22, STEEL], [.46, .22, BLACK], [.34, .2, GLOW], [0, .2, GLOW]], (r, a, d) => [s * 11.5 + Math.cos(a) * r, -14.1 + Math.sin(a) * r, 2.1 + d], {head: 0}, 28);
      tube(spline([[s * 11.7, -15.5, -1.8], [s * 12.0, -21, -1.5], [s * 11.8, -30, -.6]], 20), t => 2.15 - .35 * t, {...DARK, g: .75, k: .2}, {head: 0}, 28);
    }
  }
  MAP = null;
  const mkBody = B => ({p: buf(new Float32Array(B.p)), n: buf(new Float32Array(B.n)), c: buf(new Float32Array(B.c)), m: buf(new Float32Array(B.m)), i: buf(new Uint16Array(B.i), gl.STATIC_DRAW, gl.ELEMENT_ARRAY_BUFFER), N: B.i.length});
  const body = mkBody(A), hairs = mkBody(HAIRS), still = mkBody(STILL);
  // eyes, teeth, tongue
  const EC = s => [s * 2.74, 2.66, 2.06], ER = 1.80;
  const eyeMesh = s => { const B = {p: [], n: [], c: [], m: [], i: []}, c = EC(s); surf([...Array(25)].map((_, j) => [...Array(40)].map((_, i) => { const b = j / 24 * 1.75, a = -i / 40 * 6.2832; return [c[0] + Math.sin(b) * Math.cos(a) * ER, c[1] + Math.sin(b) * Math.sin(a) * ER, c[2] + Math.cos(b) * ER]; })), {c: [1, 1, 1], g: 1, k: 0}, {close: 1, into: B}); return mkBody(B); };
  const eyes = [eyeMesh(-1), eyeMesh(1)];
  const inner = (() => { const B = {p: [], n: [], c: [], m: [], i: []}, y = D.pts.mouth[1], o = {into: B};
    surf([[-1.7, .9], [-1.7, -1.0], [1.7, -1.0], [1.7, .9]].map(([x, d]) => [[x, y + d, 2.0], [x, y + d, 1.9]]), {c: [.02, .004, .006], g: .02, k: 0}, o);
    surf([...Array(9)].map((_, j) => [...Array(15)].map((_, i) => { const a = j / 8 * 3.14, b = i / 14 * 3.14; return [Math.cos(b) * 1.95, y - .2 + Math.cos(a) * 1.2, 3.1 - Math.sin(a) * Math.sin(b) * 2.4]; })), {c: [.05, .008, .012], g: .02, k: 0}, {...o, jaw: .3});
    const teeth = (yy, h, z, jw) => surf([...Array(5)].map((_, r) => [...Array(61)].map((_, i) => { const q = i / 60 * 2 - 1, a = q * 1.15, gap = Math.pow(Math.abs(Math.sin(q * 15.7)), .25); return [Math.sin(a) * 1.75, yy + h * (r / 4 - .5) * (r === 0 ? .7 + .3 * gap : 1), z + Math.cos(a) * 1.25 - 1.25 - (1 - gap) * .10 - Math.abs(r / 4 - .5) * .12]; })), (r, i) => { const q = i / 60 * 2 - 1, gap = Math.pow(Math.abs(Math.sin(q * 15.7)), .3), s = (.25 + .5 * gap) * (1 - .6 * Math.abs(q)); return {c: [.80 * s, .80 * s, .78 * s], g: .7, k: 0}; }, {...o, jaw: jw});
    teeth(y + .34, .86, 4.25, 0); teeth(y - .66, .7, 4.0, 1);
    surf([...Array(8)].map((_, j) => [...Array(13)].map((_, i) => { const a = i / 12 * 3.14, t = j / 7; return [Math.cos(a) * 1.15 * Math.sin(t * 1.5 + .4), y - 1.0 + Math.sin(a) * .35, 2 + t * 2.1]; })), {c: [.36, .07, .08], g: .6, k: 0}, {...o, jaw: .9});
    return mkBody(B); })();
  // lashes: rebuilt every frame, because they sit on the eyelids
  const LASH = 34, lash = {p: new Float32Array(2 * (LASH * 3 * 3 + 26 * 6 * 3))}, lashN = lash.p.length / 3; lash.b = buf(lash.p, gl.DYNAMIC_DRAW);
  const lidAt = (E, w, t) => { const f = t * 8, i = Math.min(7, f | 0), r = f - i, P = j => E.base[j].map((x, q) => x + E.blink[j][q] * w.blink + E.wide[j][q] * w.wide + E.squint[j][q] * w.squint), p = [P(Math.max(0, i - 1)), P(i), P(i + 1), P(Math.min(8, i + 2))]; return [0, 1, 2].map(q => .5 * (2 * p[1][q] + (p[2][q] - p[0][q]) * r + (2 * p[0][q] - 5 * p[1][q] + 4 * p[2][q] - p[3][q]) * r * r + (3 * p[1][q] - p[0][q] - 3 * p[2][q] + p[3][q]) * r ** 3)); };
  const updateLashes = f => { let o = 0; const put = q => { lash.p[o++] = q[0]; lash.p[o++] = q[1]; lash.p[o++] = q[2]; };
    for (const [s, E, bl] of [[1, D.eye.L, f.blinkL], [-1, D.eye.R, f.blinkR]]) { const w = {blink: bl, wide: f.wideEyes, squint: f.squint};
      for (let i = 0; i < LASH; i++) { const t = .015 + i / (LASH - 1) * .90, r = lidAt(E, w, t), out = 1 - t, len = (.30 + .36 * Math.pow(out, 1.2)) * (.85 + .3 * ((i * 7 % 5) / 5)), up = 1 - 1.75 * bl, d = [s * (out - .30) * 1.15, .75 * up, .75], n = V.norm(d), p = V.add(r, [0, .01, .05]), m = V.add(p, V.mul(V.norm([d[0], d[1] * .25, 1]), len * .5)), e = V.add(p, V.add(V.mul(n, len), [0, .1 * up, 0])), th = .024; put(V.add(p, [-th, 0, 0])); put(V.add(p, [th, 0, 0])); put(V.mix(m, e, .85)); }
      for (let i = 0; i < 26; i++) { const a = lidAt(E, w, i / 26), b = lidAt(E, w, (i + 1) / 26), h = t => .05 + .07 * Math.pow(1 - t, 1.2), z = [0, 0, .07], a1 = V.add(a, z), b1 = V.add(b, z), a2 = V.add(a1, [0, h(i / 26), 0]), b2 = V.add(b1, [0, h((i + 1) / 26), 0]); [a1, b1, a2, b1, b2, a2].forEach(put); } }
    gl.bindBuffer(gl.ARRAY_BUFFER, lash.b); gl.bufferSubData(gl.ARRAY_BUFFER, 0, lash.p); };

  // ---------- Drawing ----------
  const attr = (loc, b, n, t = gl.FLOAT, norm = false) => { if (loc < 0) return; gl.bindBuffer(gl.ARRAY_BUFFER, b); gl.enableVertexAttribArray(loc); gl.vertexAttribPointer(loc, n, t, norm, 0, 0); };
  const off = () => { for (let i = 0; i < 8; i++) gl.disableVertexAttribArray(i); };
  const EYE = [0, -1.5, 62];
  gl.enable(gl.DEPTH_TEST);
  return {
    // f: face values 0..1, h: {yaw, pitch, roll, x, y}, gaze: [x, y], view: {scale, x, y} in the canvas
    // still: only the body, which a page can keep as a picture in front of the rest
    draw(f, h, gaze, view, time, glow, tint, pupil, onlyStill, level = -1) {
      const w = canvas.width, hh = canvas.height; gl.viewport(0, 0, w, hh); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
      let moved = false; if (!onlyStill) for (const n in M) if (Math.abs((last[n] || 0) - f[n]) > .002) { moved = true; break; }
      if (moved) { // every expression has its own change of shape and of direction; add what is active
        pos.set(base); nor.set(nor0);
        for (const n in M) { const a = last[n] = f[n]; if (a < .002 && a > -.002) continue; const {i, d, j, n: dn} = M[n]; for (let q = 0, k = 0; q < i.length; q++) { const o = i[q] * 3; pos[o] += d[k++] * a; pos[o + 1] += d[k++] * a; pos[o + 2] += d[k++] * a; } for (let q = 0, k = 0; q < j.length; q++) { const o = j[q] * 3; nor[o] += dn[k++] * a; nor[o + 1] += dn[k++] * a; nor[o + 2] += dn[k++] * a; } }
        gl.bindBuffer(gl.ARRAY_BUFFER, bPos); gl.bufferSubData(gl.ARRAY_BUFFER, 0, pos); gl.bindBuffer(gl.ARRAY_BUFFER, bNor); gl.bufferSubData(gl.ARRAY_BUFFER, 0, nor);
      }
      const cy = Math.cos(h.yaw), sy = Math.sin(h.yaw), cp = Math.cos(h.pitch), sp = Math.sin(h.pitch), cr = Math.cos(h.roll), sr = Math.sin(h.roll);
      const Ry = [cy, 0, -sy, 0, 1, 0, sy, 0, cy], Rx = [1, 0, 0, 0, cp, sp, 0, -sp, cp], Rz = [cr, sr, 0, -sr, cr, 0, 0, 0, 1], mm = (a, b) => { const o = []; for (let c = 0; c < 3; c++) for (let r = 0; r < 3; r++) o.push(a[r] * b[c * 3] + a[3 + r] * b[c * 3 + 1] + a[6 + r] * b[c * 3 + 2]); return o; }, rot = mm(Rz, mm(Ry, Rx));
      // scale: size of the head in canvas pixels per unit, at the face
      const zd = EYE[2] - 4, kx = 2 * view.scale * zd / w, ky = 2 * view.scale * zd / hh, n = 20, fa = 120, ox = view.x / w * 2 - 1, oy = 1 - view.y / hh * 2;
      const proj = [kx, 0, 0, 0, 0, ky, 0, 0, -ox, -oy, -(fa + n) / (fa - n), -1, 0, -ky * EYE[1], (fa + n) / (fa - n) * EYE[2] - 2 * fa * n / (fa - n), EYE[2]]; proj[12] = ox * EYE[2]; proj[13] += oy * EYE[2];
      const common = P => { gl.useProgram(P.p); const u = P.u; gl.uniformMatrix4fv(u.proj, false, proj); gl.uniformMatrix3fv(u.rot, false, rot); gl.uniform3f(u.pivot, 0, -7.3, -3); gl.uniform3f(u.shift, h.x, h.y, 0); gl.uniform1f(u.jaw, f.jaw || 0); gl.uniform3f(u.eye, ...EYE); gl.uniform1f(u.glow, glow); gl.uniform1f(u.time, time); gl.uniform3f(u.tint, ...tint); off(); };
      const solid = (P, B) => { attr(P.a('p'), B.p, 3); attr(P.a('n'), B.n, 3); attr(P.a('c'), B.c, 4); attr(P.a('m'), B.m, 4); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, B.i); gl.drawElements(gl.TRIANGLES, B.N, gl.UNSIGNED_SHORT, 0); };
      if (onlyStill) { common(pBody); gl.uniform1f(pBody.u.level, level); solid(pBody, still); return; }
      common(pFace); gl.uniform1i(pFace.u.skinT, 0); gl.uniform1i(pFace.u.maskT, 1); attr(pFace.a('p'), bPos, 3); attr(pFace.a('n'), bNor, 3); attr(pFace.a('uv'), bUv, 2, gl.UNSIGNED_SHORT, true); attr(pFace.a('t'), bTag, 1); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, bIdx); gl.drawElements(gl.TRIANGLES, idx.length, gl.UNSIGNED_SHORT, 0);
      common(pEye); const gx = gaze[0], gy = gaze[1], look = V.norm([Math.sin(gx), Math.sin(gy), Math.cos(gx) * Math.cos(gy)]);
      eyes.forEach((B, i) => { gl.uniform3f(pEye.u.look, ...V.norm([look[0] + (i ? -.03 : .03), look[1], look[2]])); gl.uniform3f(pEye.u.eyeC, ...EC(i ? 1 : -1)); gl.uniform1f(pEye.u.pupil, pupil); gl.uniform1f(pEye.u.lid, -.05 + .5 * (i ? f.blinkL : f.blinkR)); solid(pEye, B); });
      common(pBody); gl.uniform3f(pBody.u.tint, .012, .006, .008); solid(pBody, inner); gl.uniform3f(pBody.u.tint, ...tint); solid(pBody, body); common(pHair); solid(pHair, hairs); common(pBody);
      if (moved) updateLashes(f); off(); gl.disable(gl.CULL_FACE); attr(0, lash.b, 3); gl.vertexAttrib3f(1, 0, 0, 1); gl.vertexAttrib4f(2, .004, .004, .007, 0); gl.vertexAttrib4f(3, .1, 0, 1, 0); gl.drawArrays(gl.TRIANGLES, 0, lashN);
    },
    // Draws the body that stands still into a canvas of its own, which belongs in front of this one.
    // level: how full the battery of the tablet is, from 0 to 1. Left out for a tablet without one.
    body(target, view, tint, level = -1) {
      const w = canvas.width, h = canvas.height; canvas.width = target.width; canvas.height = target.height;
      this.draw({}, {yaw: 0, pitch: 0, roll: 0, x: 0, y: 0}, [0, 0], view, 0, 1, tint, .15, true, level);
      const c = target.getContext('2d'); c.globalCompositeOperation = 'copy'; c.drawImage(canvas, 0, 0); canvas.width = w; canvas.height = h;
      if (level >= 0) { // the number, on the dark part above it
        const k = view.scale * .985; c.globalCompositeOperation = 'source-over'; c.font = `700 ${k * (level > .995 ? .84 : .98)}px Roboto,"Segoe UI",sans-serif`; c.textAlign = 'center'; c.textBaseline = 'middle';
        const low = level <= .205, half = level <= .505; // red, orange or green
        c.shadowColor = low ? 'rgba(255,60,50,.9)' : half ? 'rgba(255,150,40,.9)' : 'rgba(40,255,110,.8)'; c.shadowBlur = k * .3; c.fillStyle = low ? '#ffd0cb' : half ? '#ffe6c4' : '#c9ffd6'; c.fillText(Math.round(level * 100) + '%', view.x, view.y + k * (13.05 + EYE[1])); c.shadowBlur = 0;
      }
    }, gl, ready: () => loaded === 2
  };
};
