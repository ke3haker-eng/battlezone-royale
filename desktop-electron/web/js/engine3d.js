// Hardware-Accelerated WebGL 3D Engine for Battlezone Royale (100% Offline)
window.BZ3D = (() => {
  'use strict';

  const Mat4 = {
    create() {
      const m = new Float32Array(16);
      m[0] = m[5] = m[10] = m[15] = 1;
      return m;
    },
    perspective(out, fovy, aspect, near, far) {
      const f = 1.0 / Math.tan(fovy / 2);
      const nf = 1 / (near - far);
      out.fill(0);
      out[0] = f / aspect;
      out[5] = f;
      out[10] = (far + near) * nf;
      out[11] = -1;
      out[14] = 2 * far * near * nf;
      return out;
    },
    lookAt(out, eye, center, up) {
      let zx = eye[0] - center[0], zy = eye[1] - center[1], zz = eye[2] - center[2];
      let len = Math.hypot(zx, zy, zz) || 1;
      zx /= len; zy /= len; zz /= len;
      let xx = up[1] * zz - up[2] * zy;
      let xy = up[2] * zx - up[0] * zz;
      let xz = up[0] * zy - up[1] * zx;
      len = Math.hypot(xx, xy, xz) || 1;
      xx /= len; xy /= len; xz /= len;
      const yx = zy * xz - zz * xy;
      const yy = zz * xx - zx * xz;
      const yz = zx * xy - zy * xx;
      out[0]=xx; out[1]=yx; out[2]=zx; out[3]=0;
      out[4]=xy; out[5]=yy; out[6]=zy; out[7]=0;
      out[8]=xz; out[9]=yz; out[10]=zz; out[11]=0;
      out[12]=-(xx*eye[0]+xy*eye[1]+xz*eye[2]);
      out[13]=-(yx*eye[0]+yy*eye[1]+yz*eye[2]);
      out[14]=-(zx*eye[0]+zy*eye[1]+zz*eye[2]);
      out[15]=1;
      return out;
    },
    fromTRS(tx, ty, tz, rx, ry, rz, sx, sy, sz) {
      const cx = Math.cos(rx), sxr = Math.sin(rx);
      const cy = Math.cos(ry), syr = Math.sin(ry);
      const cz = Math.cos(rz), szr = Math.sin(rz);
      const out = new Float32Array(16);
      out[0] = (cy * cz) * sx;
      out[1] = (cy * szr) * sx;
      out[2] = (-syr) * sx;
      out[4] = (sxr * syr * cz - cx * szr) * sy;
      out[5] = (sxr * syr * szr + cx * cz) * sy;
      out[6] = (sxr * cy) * sy;
      out[8] = (cx * syr * cz + sxr * szr) * sz;
      out[9] = (cx * syr * szr - sxr * cz) * sz;
      out[10] = (cx * cy) * sz;
      out[12] = tx; out[13] = ty; out[14] = tz; out[15] = 1;
      return out;
    }
  };

  const VS_SRC = `
    attribute vec3 aPos;
    attribute vec3 aNorm;
    attribute vec2 aUv;
    uniform mat4 uProj;
    uniform mat4 uView;
    uniform mat4 uModel;
    varying vec3 vNorm;
    varying vec2 vUv;
    varying float vDist;
    void main() {
      vec4 worldPos = uModel * vec4(aPos, 1.0);
      vec4 viewPos = uView * worldPos;
      gl_Position = uProj * viewPos;
      vNorm = normalize(mat3(uModel) * aNorm);
      vUv = aUv;
      vDist = length(viewPos.xyz);
    }
  `;

  const FS_SRC = `
    precision mediump float;
    varying vec3 vNorm;
    varying vec2 vUv;
    varying float vDist;
    uniform vec3 uColor;
    uniform vec3 uSunDir;
    uniform vec3 uFogColor;
    uniform float uFogNear;
    uniform float uFogFar;
    uniform float uUseTex;
    uniform float uEmissive;
    uniform sampler2D uTex;
    void main() {
      vec3 base = uColor;
      if (uUseTex > 0.5) {
        base *= texture2D(uTex, vUv).rgb;
      }
      vec3 n = normalize(vNorm);
      float diff = max(dot(n, normalize(uSunDir)), 0.0);
      float hemi = n.y * 0.25 + 0.44;
      vec3 sunTint = vec3(1.04, 0.98, 0.90);
      vec3 lit = base * (hemi + diff * 0.80 * sunTint + uEmissive);
      float fog = clamp((vDist - uFogNear) / (uFogFar - uFogNear), 0.0, 1.0);
      vec3 finalCol = mix(lit, uFogColor, fog);
      gl_FragColor = vec4(finalCol, 1.0);
    }
  `;

  class Engine3D {
    constructor(canvas) {
      this.canvas = canvas;
      const gl = canvas.getContext('webgl', { antialias: true, powerPreference: 'high-performance' })
        || canvas.getContext('experimental-webgl');
      this.gl = gl;
      if (!gl) return;

      this.prog = this._createProgram(VS_SRC, FS_SRC);
      gl.useProgram(this.prog);
      gl.enable(gl.DEPTH_TEST);
      gl.enable(gl.CULL_FACE);

      this.loc = {
        aPos: gl.getAttribLocation(this.prog, 'aPos'),
        aNorm: gl.getAttribLocation(this.prog, 'aNorm'),
        aUv: gl.getAttribLocation(this.prog, 'aUv'),
        uProj: gl.getUniformLocation(this.prog, 'uProj'),
        uView: gl.getUniformLocation(this.prog, 'uView'),
        uModel: gl.getUniformLocation(this.prog, 'uModel'),
        uColor: gl.getUniformLocation(this.prog, 'uColor'),
        uSunDir: gl.getUniformLocation(this.prog, 'uSunDir'),
        uFogColor: gl.getUniformLocation(this.prog, 'uFogColor'),
        uFogNear: gl.getUniformLocation(this.prog, 'uFogNear'),
        uFogFar: gl.getUniformLocation(this.prog, 'uFogFar'),
        uUseTex: gl.getUniformLocation(this.prog, 'uUseTex'),
        uEmissive: gl.getUniformLocation(this.prog, 'uEmissive'),
        uTex: gl.getUniformLocation(this.prog, 'uTex')
      };

      this.proj = Mat4.create();
      this.view = Mat4.create();
      this.meshes = {
        box: this._buildBox(),
        cyl: this._buildCylinder(12),
        sphere: this._buildSphere(12, 10),
        plane: this._buildGridPlane(32, 64)
      };
      this.textures = {
        grass: this._makeTex('#2f522a', '#1d3819', 'noise'),
        sand: this._makeTex('#a68352', '#7d5f35', 'noise'),
        brick: this._makeTex('#7a828c', '#4f5661', 'brick'),
        wood: this._makeTex('#6b4423', '#4a2e16', 'noise'),
        water: this._makeTex('#0284c7', '#0369a1', 'noise')
      };
    }

    _compile(type, src) {
      const gl = this.gl;
      const s = gl.createShader(type);
      gl.shaderSource(s, src);
      gl.compileShader(s);
      return s;
    }

    _createProgram(vs, fs) {
      const gl = this.gl;
      const p = gl.createProgram();
      gl.attachShader(p, this._compile(gl.VERTEX_SHADER, vs));
      gl.attachShader(p, this._compile(gl.FRAGMENT_SHADER, fs));
      gl.linkProgram(p);
      return p;
    }

    _makeTex(c1, c2, kind) {
      const gl = this.gl;
      const c = document.createElement('canvas');
      c.width = c.height = 128;
      const x = c.getContext('2d');
      x.fillStyle = c1; x.fillRect(0, 0, 128, 128);
      x.fillStyle = c2;
      if (kind === 'brick') {
        for (let y = 0; y < 128; y += 16) {
          x.fillRect(0, y, 128, 2);
          const off = (y / 16) % 2 === 0 ? 0 : 16;
          for (let px = off; px < 128; px += 32) x.fillRect(px, y, 2, 16);
        }
      } else {
        for (let i = 0; i < 480; i++) {
          x.globalAlpha = 0.16 + Math.random() * 0.25;
          x.fillRect(Math.random() * 124, Math.random() * 124, 3 + Math.random() * 6, 3 + Math.random() * 6);
        }
      }
      const tex = gl.createTexture();
      gl.bindTexture(gl.TEXTURE_2D, tex);
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, c);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.REPEAT);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.REPEAT);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR);
      gl.generateMipmap(gl.TEXTURE_2D);
      return tex;
    }

    _upload(pos, norm, uv, idx) {
      const gl = this.gl;
      const pb = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, pb); gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(pos), gl.STATIC_DRAW);
      const nb = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, nb); gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(norm), gl.STATIC_DRAW);
      const ub = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, ub); gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(uv), gl.STATIC_DRAW);
      const ib = gl.createBuffer(); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, ib); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, new Uint16Array(idx), gl.STATIC_DRAW);
      return { pb, nb, ub, ib, count: idx.length };
    }

    _buildBox() {
      const p = [
        -0.5,-0.5, 0.5,  0.5,-0.5, 0.5,  0.5, 0.5, 0.5, -0.5, 0.5, 0.5,
         0.5,-0.5,-0.5, -0.5,-0.5,-0.5, -0.5, 0.5,-0.5,  0.5, 0.5,-0.5,
        -0.5, 0.5, 0.5,  0.5, 0.5, 0.5,  0.5, 0.5,-0.5, -0.5, 0.5,-0.5,
        -0.5,-0.5,-0.5,  0.5,-0.5,-0.5,  0.5,-0.5, 0.5, -0.5,-0.5, 0.5,
         0.5,-0.5, 0.5,  0.5,-0.5,-0.5,  0.5, 0.5,-0.5,  0.5, 0.5, 0.5,
        -0.5,-0.5,-0.5, -0.5,-0.5, 0.5, -0.5, 0.5, 0.5, -0.5, 0.5,-0.5
      ];
      const n = [
        0,0,1, 0,0,1, 0,0,1, 0,0,1,
        0,0,-1, 0,0,-1, 0,0,-1, 0,0,-1,
        0,1,0, 0,1,0, 0,1,0, 0,1,0,
        0,-1,0, 0,-1,0, 0,-1,0, 0,-1,0,
        1,0,0, 1,0,0, 1,0,0, 1,0,0,
        -1,0,0, -1,0,0, -1,0,0, -1,0,0
      ];
      const u = [];
      for (let i = 0; i < 6; i++) u.push(0,0, 1,0, 1,1, 0,1);
      const idx = [];
      for (let i = 0; i < 6; i++) { const o = i*4; idx.push(o,o+1,o+2, o,o+2,o+3); }
      return this._upload(p, n, u, idx);
    }

    _buildGridPlane(segs, uvScale) {
      const p = [], n = [], u = [], idx = [];
      for (let z = 0; z <= segs; z++) {
        for (let x = 0; x <= segs; x++) {
          const fx = x / segs - 0.5, fz = z / segs - 0.5;
          p.push(fx, 0, fz);
          n.push(0, 1, 0);
          u.push((x / segs) * uvScale, (z / segs) * uvScale);
        }
      }
      for (let z = 0; z < segs; z++) {
        for (let x = 0; x < segs; x++) {
          const a = z * (segs + 1) + x;
          const b = a + segs + 1;
          idx.push(a, b, a + 1, b, b + 1, a + 1);
        }
      }
      return this._upload(p, n, u, idx);
    }

    _buildCylinder(segs) {
      const p = [], n = [], u = [], idx = [];
      for (let i = 0; i <= segs; i++) {
        const a = (i / segs) * Math.PI * 2;
        const x = Math.cos(a) * 0.5, z = Math.sin(a) * 0.5;
        p.push(x, -0.5, z, x, 0.5, z);
        n.push(Math.cos(a), 0, Math.sin(a), Math.cos(a), 0, Math.sin(a));
        u.push(i / segs, 0, i / segs, 1);
      }
      for (let i = 0; i < segs; i++) {
        const o = i * 2;
        idx.push(o, o+1, o+3, o, o+3, o+2);
      }
      return this._upload(p, n, u, idx);
    }

    _buildSphere(lat, lon) {
      const p = [], n = [], u = [], idx = [];
      for (let y = 0; y <= lat; y++) {
        const v = y / lat, phi = v * Math.PI;
        for (let x = 0; x <= lon; x++) {
          const u0 = x / lon, theta = u0 * Math.PI * 2;
          const sx = -Math.cos(theta) * Math.sin(phi);
          const sy = Math.cos(phi);
          const sz = Math.sin(theta) * Math.sin(phi);
          p.push(sx * 0.5, sy * 0.5, sz * 0.5);
          n.push(sx, sy, sz);
          u.push(u0, v);
        }
      }
      for (let y = 0; y < lat; y++) {
        for (let x = 0; x < lon; x++) {
          const a = y * (lon + 1) + x, b = a + lon + 1;
          idx.push(a, b, a+1, b, b+1, a+1);
        }
      }
      return this._upload(p, n, u, idx);
    }

    beginFrame(eye, target, fovRad, skyRgb) {
      const gl = this.gl;
      if (!gl) return;
      const w = this.canvas.width, h = this.canvas.height;
      gl.viewport(0, 0, w, h);
      gl.clearColor(skyRgb[0], skyRgb[1], skyRgb[2], 1.0);
      gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);

      Mat4.perspective(this.proj, fovRad, w / Math.max(1, h), 0.25, 1900);
      Mat4.lookAt(this.view, eye, target, [0, 1, 0]);
      gl.uniformMatrix4fv(this.loc.uProj, false, this.proj);
      gl.uniformMatrix4fv(this.loc.uView, false, this.view);
      gl.uniform3f(this.loc.uSunDir, 0.62, 0.78, 0.42);
      gl.uniform3f(this.loc.uFogColor, skyRgb[0], skyRgb[1], skyRgb[2]);
      gl.uniform1f(this.loc.uFogNear, 540);
      gl.uniform1f(this.loc.uFogFar, 1720);
    }

    beginViewmodel(fovRad) {
      const gl = this.gl;
      if (!gl) return;
      gl.clear(gl.DEPTH_BUFFER_BIT);
      Mat4.perspective(this.proj, fovRad, this.canvas.width / Math.max(1, this.canvas.height), 0.05, 30);
      const id = Mat4.create();
      gl.uniformMatrix4fv(this.loc.uProj, false, this.proj);
      gl.uniformMatrix4fv(this.loc.uView, false, id);
      gl.uniform1f(this.loc.uFogNear, 50);
      gl.uniform1f(this.loc.uFogFar, 100);
    }

    drawMesh(type, tx, ty, tz, rx, ry, rz, sx, sy, sz, rgb, texName = null, emissive = 0.0) {
      const gl = this.gl;
      const m = this.meshes[type];
      if (!gl || !m) return;

      const model = Mat4.fromTRS(tx, ty, tz, rx, ry, rz, sx, sy, sz);
      gl.uniformMatrix4fv(this.loc.uModel, false, model);
      gl.uniform3f(this.loc.uColor, rgb[0], rgb[1], rgb[2]);
      gl.uniform1f(this.loc.uEmissive, emissive);

      if (texName && this.textures[texName]) {
        gl.activeTexture(gl.TEXTURE0);
        gl.bindTexture(gl.TEXTURE_2D, this.textures[texName]);
        gl.uniform1i(this.loc.uTex, 0);
        gl.uniform1f(this.loc.uUseTex, 1.0);
      } else {
        gl.uniform1f(this.loc.uUseTex, 0.0);
      }

      gl.bindBuffer(gl.ARRAY_BUFFER, m.pb);
      gl.enableVertexAttribArray(this.loc.aPos);
      gl.vertexAttribPointer(this.loc.aPos, 3, gl.FLOAT, false, 0, 0);

      gl.bindBuffer(gl.ARRAY_BUFFER, m.nb);
      gl.enableVertexAttribArray(this.loc.aNorm);
      gl.vertexAttribPointer(this.loc.aNorm, 3, gl.FLOAT, false, 0, 0);

      gl.bindBuffer(gl.ARRAY_BUFFER, m.ub);
      gl.enableVertexAttribArray(this.loc.aUv);
      gl.vertexAttribPointer(this.loc.aUv, 2, gl.FLOAT, false, 0, 0);

      gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, m.ib);
      gl.drawElements(gl.TRIANGLES, m.count, gl.UNSIGNED_SHORT, 0);
    }

    projectTo2D(wx, wy, wz) {
      const v = this.view, p = this.proj;
      const vx = v[0]*wx + v[4]*wy + v[8]*wz + v[12];
      const vy = v[1]*wx + v[5]*wy + v[9]*wz + v[13];
      const vz = v[2]*wx + v[6]*wy + v[10]*wz + v[14];
      const vw = v[3]*wx + v[7]*wy + v[11]*wz + v[15];
      if (vz >= -0.2) return null;
      const cx = p[0]*vx + p[4]*vy + p[8]*vz + p[12]*vw;
      const cy = p[1]*vx + p[5]*vy + p[9]*vz + p[13]*vw;
      const cw = p[3]*vx + p[7]*vy + p[11]*vz + p[15]*vw;
      if (cw <= 0.001) return null;
      const ndcX = cx / cw, ndcY = cy / cw;
      return {
        x: (ndcX * 0.5 + 0.5) * this.canvas.width,
        y: (0.5 - ndcY * 0.5) * this.canvas.height,
        dist: -vz
      };
    }
  }

  return { Engine3D };
})();
