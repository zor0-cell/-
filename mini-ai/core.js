// Мини-ИИ с нуля: символьная языковая модель (MLP, как у Bengio 2003).
// Без библиотек: свой токенизатор, прямой проход, обратное распространение и Adam.
// Работает и в браузере, и в Node.js (для тестов).
(function (root) {
  "use strict";
  const PAD = "\n"; // символ «начала/конца строки», он же заполнитель контекста

  // ---------- 1. Токенизатор: каждый уникальный символ получает номер ----------
  function buildVocab(text) {
    const set = new Set(text);
    set.add(PAD);
    const chars = Array.from(set).sort((a, b) => (a === PAD ? -1 : b === PAD ? 1 : a.localeCompare(b)));
    const stoi = new Map(chars.map((c, i) => [c, i]));
    return { chars, stoi, size: chars.length };
  }
  function encode(vocab, text) {
    const out = new Int32Array(text.length);
    for (let i = 0; i < text.length; i++) out[i] = vocab.stoi.has(text[i]) ? vocab.stoi.get(text[i]) : 0;
    return out;
  }

  // ---------- Случайные числа (воспроизводимые) ----------
  function rng(seed) {
    let s = seed >>> 0 || 1;
    const next = () => { s ^= s << 13; s >>>= 0; s ^= s >>> 17; s ^= s << 5; s >>>= 0; return s / 4294967296; };
    next.gauss = () => { const u = next() || 1e-9, v = next(); return Math.sqrt(-2 * Math.log(u)) * Math.cos(2 * Math.PI * v); };
    return next;
  }

  // ---------- 2. Модель: эмбеддинги -> скрытый слой tanh -> softmax ----------
  function createModel(vocab, cfg, seed) {
    const V = vocab.size, C = cfg.context, E = cfg.embed, H = cfg.hidden;
    const r = rng(seed || 42);
    const g = (n, scale) => { const a = new Float32Array(n); for (let i = 0; i < n; i++) a[i] = r.gauss() * scale; return a; };
    const m = {
      V, C, E, H, chars: vocab.chars,
      emb: g(V * E, 1),
      W1: g(C * E * H, (5 / 3) / Math.sqrt(C * E)),
      b1: new Float32Array(H),
      W2: g(H * V, 0.1 / Math.sqrt(H)),
      b2: new Float32Array(V),
      step: 0,
    };
    m.stoi = new Map(m.chars.map((c, i) => [c, i]));
    initOptimizer(m);
    return m;
  }
  const PARAMS = ["emb", "W1", "b1", "W2", "b2"];
  function paramCount(m) { return PARAMS.reduce((s, k) => s + m[k].length, 0); }
  function initOptimizer(m) {
    m.grad = {}; m.mom = {}; m.vel = {};
    for (const k of PARAMS) { const n = m[k].length; m.grad[k] = new Float32Array(n); m.mom[k] = new Float32Array(n); m.vel[k] = new Float32Array(n); }
    m.adamT = 0;
  }

  // Контекст позиции t: C символов перед ней, не переходя через начало строки
  function contextAt(m, ids, t, out, off) {
    const padId = m.stoi.get(PAD);
    let hitLine = false;
    for (let c = m.C - 1; c >= 0; c--) {
      const p = t - (m.C - c);
      if (hitLine || p < 0) { out[off + c] = padId; continue; }
      out[off + c] = ids[p];
      if (ids[p] === padId) hitLine = true;
    }
  }

  // Прямой проход для одного примера. Возвращает вероятности следующего символа.
  function forward(m, ctx, off, buf) {
    const { C, E, H, V } = m;
    const x = buf.x, h = buf.h, p = buf.p;
    for (let c = 0; c < C; c++) {
      const base = ctx[off + c] * E;
      for (let e = 0; e < E; e++) x[c * E + e] = m.emb[base + e];
    }
    const CE = C * E;
    for (let j = 0; j < H; j++) h[j] = m.b1[j];
    for (let i = 0; i < CE; i++) {
      const xi = x[i]; if (xi === 0) continue;
      const row = i * H;
      for (let j = 0; j < H; j++) h[j] += xi * m.W1[row + j];
    }
    for (let j = 0; j < H; j++) h[j] = Math.tanh(h[j]);
    for (let v = 0; v < V; v++) p[v] = m.b2[v];
    for (let j = 0; j < H; j++) {
      const hj = h[j], row = j * V;
      for (let v = 0; v < V; v++) p[v] += hj * m.W2[row + v];
    }
    let mx = -Infinity;
    for (let v = 0; v < V; v++) if (p[v] > mx) mx = p[v];
    let s = 0;
    for (let v = 0; v < V; v++) { p[v] = Math.exp(p[v] - mx); s += p[v]; }
    for (let v = 0; v < V; v++) p[v] /= s;
    return p;
  }
  function makeBuffers(m) {
    return { x: new Float32Array(m.C * m.E), h: new Float32Array(m.H), p: new Float32Array(m.V),
      dl: new Float32Array(m.V), dh: new Float32Array(m.H), dx: new Float32Array(m.C * m.E) };
  }

  // ---------- 3. Один шаг обучения: батч -> потеря -> градиенты -> Adam ----------
  function trainStep(m, ids, opts) {
    const B = opts.batch, lr = opts.lr, r = opts.rand;
    const { C, E, H, V } = m;
    const buf = m._buf || (m._buf = makeBuffers(m));
    const ctx = m._ctx && m._ctx.length === B * C ? m._ctx : (m._ctx = new Int32Array(B * C));
    for (const k of PARAMS) m.grad[k].fill(0);
    let loss = 0;
    const lo = opts.from || 0, hi = opts.to || ids.length;
    for (let b = 0; b < B; b++) {
      const t = lo + Math.floor(r() * (hi - lo));
      contextAt(m, ids, t, ctx, b * C);
      const y = ids[t];
      const p = forward(m, ctx, b * C, buf);
      loss -= Math.log(p[y] + 1e-12);
      // dL/dlogits = p - onehot(y)
      const dl = buf.dl;
      for (let v = 0; v < V; v++) dl[v] = p[v] / B;
      dl[y] -= 1 / B;
      const h = buf.h, dh = buf.dh, x = buf.x, dx = buf.dx;
      for (let v = 0; v < V; v++) m.grad.b2[v] += dl[v];
      for (let j = 0; j < H; j++) {
        const hj = h[j], row = j * V; let s = 0;
        for (let v = 0; v < V; v++) { m.grad.W2[row + v] += hj * dl[v]; s += m.W2[row + v] * dl[v]; }
        dh[j] = s * (1 - hj * hj); // производная tanh
      }
      for (let j = 0; j < H; j++) m.grad.b1[j] += dh[j];
      const CE = C * E;
      for (let i = 0; i < CE; i++) {
        const xi = x[i], row = i * H; let s = 0;
        for (let j = 0; j < H; j++) { m.grad.W1[row + j] += xi * dh[j]; s += m.W1[row + j] * dh[j]; }
        dx[i] = s;
      }
      for (let c = 0; c < C; c++) {
        const base = ctx[b * C + c] * E;
        for (let e = 0; e < E; e++) m.grad.emb[base + e] += dx[c * E + e];
      }
    }
    adam(m, lr);
    m.step++;
    return loss / B;
  }
  function adam(m, lr) {
    const b1 = 0.9, b2 = 0.999, eps = 1e-8;
    m.adamT++;
    const c1 = 1 - Math.pow(b1, m.adamT), c2 = 1 - Math.pow(b2, m.adamT);
    // обрезка градиента по норме — защита от «взрыва»
    let norm = 0;
    for (const k of PARAMS) { const g = m.grad[k]; for (let i = 0; i < g.length; i++) norm += g[i] * g[i]; }
    norm = Math.sqrt(norm);
    const clip = norm > 5 ? 5 / norm : 1;
    for (const k of PARAMS) {
      const w = m[k], g = m.grad[k], mo = m.mom[k], ve = m.vel[k];
      for (let i = 0; i < w.length; i++) {
        const gi = g[i] * clip;
        mo[i] = b1 * mo[i] + (1 - b1) * gi;
        ve[i] = b2 * ve[i] + (1 - b2) * gi * gi;
        w[i] -= lr * (mo[i] / c1) / (Math.sqrt(ve[i] / c2) + eps);
      }
    }
  }

  // Средняя потеря на случайной выборке (для проверочных данных)
  function evalLoss(m, ids, from, to, n, r) {
    const buf = m._buf || (m._buf = makeBuffers(m));
    const ctx = new Int32Array(m.C);
    let loss = 0;
    for (let k = 0; k < n; k++) {
      const t = from + Math.floor(r() * (to - from));
      contextAt(m, ids, t, ctx, 0);
      const p = forward(m, ctx, 0, buf);
      loss -= Math.log(p[ids[t]] + 1e-12);
    }
    return loss / n;
  }

  // ---------- 4. Генерация текста ----------
  function predict(m, prompt) {
    const buf = m._buf || (m._buf = makeBuffers(m));
    const ctx = new Int32Array(m.C).fill(m.stoi.get(PAD));
    const tail = Array.from(prompt).slice(-m.C);
    const offset = m.C - tail.length;
    tail.forEach((ch, i) => { ctx[offset + i] = m.stoi.has(ch) ? m.stoi.get(ch) : m.stoi.get(PAD); });
    return Array.from(forward(m, ctx, 0, buf));
  }
  function generate(m, opts) {
    const r = opts.rand || Math.random;
    const temp = Math.max(0.05, opts.temperature || 1);
    let text = opts.prompt || "";
    let out = "";
    for (let n = 0; n < opts.maxLen; n++) {
      const p = predict(m, text);
      // температура: p^(1/T), затем нормировка
      let s = 0; const q = p.map(v => { const w = Math.pow(v, 1 / temp); s += w; return w; });
      let u = r() * s, idx = 0;
      for (; idx < q.length - 1; idx++) { u -= q[idx]; if (u <= 0) break; }
      const ch = m.chars[idx];
      if (ch === PAD && opts.stopAtNewline) break;
      text += ch; out += ch;
    }
    return (opts.prompt || "") + out;
  }

  // ---------- 5. Сохранение / загрузка ----------
  function round(a) { return Array.from(a, v => Math.round(v * 1e5) / 1e5); }
  function exportModel(m) {
    return JSON.stringify({ format: "mini-ai-v1", V: m.V, C: m.C, E: m.E, H: m.H, step: m.step, chars: m.chars,
      emb: round(m.emb), W1: round(m.W1), b1: round(m.b1), W2: round(m.W2), b2: round(m.b2) });
  }
  function importModel(json) {
    const d = typeof json === "string" ? JSON.parse(json) : json;
    if (d.format !== "mini-ai-v1") throw new Error("Это не файл модели mini-ai-v1");
    const m = { V: d.V, C: d.C, E: d.E, H: d.H, step: d.step || 0, chars: d.chars };
    for (const k of PARAMS) m[k] = Float32Array.from(d[k]);
    if (m.emb.length !== m.V * m.E || m.W1.length !== m.C * m.E * m.H || m.W2.length !== m.H * m.V) throw new Error("Размеры весов не совпадают");
    m.stoi = new Map(m.chars.map((c, i) => [c, i]));
    initOptimizer(m);
    return m;
  }

  const api = { PAD, buildVocab, encode, rng, createModel, paramCount, trainStep, evalLoss, predict, generate, exportModel, importModel };
  if (typeof module !== "undefined" && module.exports) module.exports = api; else root.MiniAI = api;
})(typeof self !== "undefined" ? self : this);
