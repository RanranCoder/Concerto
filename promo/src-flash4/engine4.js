/* 协奏篇 III · 渲染引擎：转场 / 光标 / 定格 / 字幕 / 进度条
   所有状态都是时间 T 的纯函数，任意帧可独立渲染（支持多进程乱序出帧） */
(() => {
  const shotsEl = document.getElementById('shots');
  const cap = document.getElementById('cap'), capmv = document.getElementById('capmv'), capnm = document.getElementById('capnm'), captag = document.getElementById('captag');
  const barfill = document.getElementById('barfill');
  const cursorEl = document.getElementById('cursor'), ringEl = document.getElementById('ring'), ringI = ringEl.querySelector('i');
  const dimEl = document.getElementById('dim'), fadeEl = document.getElementById('fade');

  let acc = 0;
  SHOTS.forEach((s, i) => { s.i = i; s.t0 = acc; acc += s.dur; s.t1 = acc; s.e = s.e || 0.7; });
  const TOTAL = acc;
  const clamp = (x, a = 0, b = 1) => Math.max(a, Math.min(b, x));
  const IDENT = focusT({ x: 0, y: 0, w: 1440, h: 810 }, 1.3333333);

  const nodes = SHOTS.map((s) => {
    const el = document.createElement('div'); el.className = 'shot'; el.dataset.id = s.id;
    const inner = document.createElement('div'); inner.className = 'inner';
    el.appendChild(inner); shotsEl.appendChild(el);
    return { el, inner, ready: false };
  });
  const build = (i) => {
    const n = nodes[i], s = SHOTS[i];
    if (n.ready) return;
    n.inner.innerHTML = typeof s.html === 'function' ? s.html() : s.html;
    if (s.post) s.post(n.inner);
    n.ready = true;
  };

  /* 设计稿坐标（1440×810）下的元素矩形 */
  const appRect = (el, app) => {
    let x = 0, y = 0, e = el;
    while (e && e !== app) { x += e.offsetLeft; y += e.offsetTop; e = e.offsetParent; }
    return { x, y, w: el.offsetWidth, h: el.offsetHeight };
  };
  const focusOf = (root, target, S) => {
    if (!target) return focusT({ x: 0, y: 0, w: 1440, h: 810 }, S);
    if (typeof target !== 'string') return focusT(target, S);
    const app = root.querySelector('.app'), el = elOf(root, target);
    if (!app || !el) return IDENT;
    return focusT(appRect(el, app), S);
  };
  const zoomT = (root, s, lt) => {
    const z = s.zoom; if (!z) return IDENT;
    let from = IDENT, cur = IDENT;
    for (let j = 0; j < z.length; j++) {
      const [t, target, S] = z[j];
      const tf = focusOf(root, target, S);
      const start = j === 0 ? 0 : z[j - 1][0];
      const p = clamp((lt - start) / Math.max(0.05, t - start));
      if (p <= 0) break;
      cur = p >= 1 ? tf : lerpT(from, tf, easeIO(p));
      from = tf;
      if (p < 1) break;
    }
    return cur;
  };

  /* 定格：把镜头局部时间冻结在点击瞬间 */
  const local = (s, T) => {
    const rt = T - s.t0; let lt = rt, hold = null;
    for (const h of (s.holds || [])) {
      if (rt >= h.t + h.d) lt -= h.d;
      else if (rt >= h.t) { hold = h; lt = h.t; break; }
    }
    return { lt, rt, hold };
  };

  const applyA = (root, lt) => {
    root.querySelectorAll('[data-a]').forEach((el) => {
      const d = parseFloat(el.dataset.d || 0), len = parseFloat(el.dataset.len || 0.55);
      const p = clamp((lt - d) / len), k = easeOut(p), a = el.dataset.a;
      let tf = '', op = k;
      if (a === 'up') tf = `translateY(${((1 - k) * 18).toFixed(2)}px)`;
      else if (a === 'rise') tf = `translateY(${((1 - k) * 70).toFixed(2)}px)`;
      else if (a === 'right') tf = `translateX(${((1 - k) * -22).toFixed(2)}px)`;
      else if (a === 'pop') tf = `scale(${mix(0.88, 1, k).toFixed(4)})`;
      else if (a === 'grow') { tf = `scaleX(${k.toFixed(4)})`; op = 1; }
      else if (a === 'growy') { tf = `scaleY(${k.toFixed(4)})`; op = 1; }
      el.style.opacity = op.toFixed(3); el.style.transform = tf;
    });
  };

  const navScroll = (root, lt) => {
    const nav = root.querySelector('.nav'), navin = root.querySelector('.navin'), on = root.querySelector('.nav .it.on');
    if (!nav || !navin || !on) return;
    const max = Math.max(0, navin.scrollHeight - nav.clientHeight);
    const rel = on.offsetTop - nav.offsetTop;
    const want = clamp(rel - nav.clientHeight / 2 + on.offsetHeight / 2, 0, max);
    const k = easeIO(clamp((lt - 0.05) / 0.7));
    navin.style.transform = `translateY(${(-want * k).toFixed(2)}px)`;
    nav.dataset.end = (want * k >= max - 1 || max < 60) ? '1' : '0';
  };

  const cursorOf = (root, s, lt) => {
    const c = s.cur; if (!c || !c.length) return null;
    const pos = c.map(([t, name, o]) => {
      const el = elOf(root, name); const p = el ? center(el) : [960, 540];
      return { t, x: p[0] + ((o && o.dx) || 0), y: p[1] + ((o && o.dy) || 0) };
    });
    const first = pos[0].t - 0.45;
    if (lt < first) return null;
    let alpha = clamp((lt - first) / 0.25), x = pos[0].x, y = pos[0].y, from = pos[0];
    for (let j = 1; j < pos.length; j++) {
      const start = pos[j].t - 0.5;
      if (lt < start) break;
      const p = clamp((lt - start) / 0.5), k = easeIO(p);
      x = mix(from.x, pos[j].x, k); y = mix(from.y, pos[j].y, k);
      from = pos[j];
      if (p < 1) break;
    }
    const end = pos[pos.length - 1].t + 0.9;
    if (lt > end) alpha *= clamp(1 - (lt - end) / 0.25);
    return { x, y, alpha };
  };

  const trStyle = (i, pIn, pOut) => {
    const s = SHOTS[i], nx = SHOTS[i + 1];
    let op = 1, tf = '', filt = '', clip = '';
    if (pIn < 1) {
      const k = easeIO(pIn);
      switch (s.tr) {
        case 'x': op = k; break;
        case 'depth': op = k; tf = `scale(${mix(0.94, 1, k).toFixed(4)})`; filt = `blur(${((1 - k) * 10).toFixed(2)}px)`; break;
        case 'rise': op = k; tf = `translateY(${mix(70, 0, k).toFixed(2)}px) scale(${mix(0.985, 1, k).toFixed(4)})`; break;
        case 'sheet': tf = `translateY(${mix(100, 0, k).toFixed(3)}%)`; break;
        case 'drawer': tf = `translateX(${mix(100, 0, k).toFixed(3)}%)`; break;
        case 'softWipe': clip = `inset(0 ${mix(100, 0, k).toFixed(3)}% 0 0)`; break;
        case 'iris': clip = `circle(${mix(0, 78, k).toFixed(3)}% at 50% 50%)`; break;
        case 'zoomIn': op = k; tf = `scale(${mix(0.82, 1, k).toFixed(4)})`; filt = `blur(${((1 - k) * 8).toFixed(2)}px)`; break;
        case 'blurFade': op = k; filt = `blur(${((1 - k) * 16).toFixed(2)}px)`; break;
        case 'slideL': tf = `translateX(${mix(100, 0, k).toFixed(3)}%)`; break;
        case 'slideR': tf = `translateX(${mix(-100, 0, k).toFixed(3)}%)`; break;
        default: op = k;
      }
    }
    if (pOut > 0 && nx) {
      const ko = easeIO(pOut);
      switch (nx.tr) {
        case 'x': op *= 1 - ko; break;
        case 'depth': op *= 1 - ko; tf = `scale(${mix(1, 1.05, ko).toFixed(4)})`; filt = `blur(${(ko * 10).toFixed(2)}px)`; break;
        case 'rise': op *= 1 - ko; tf = `scale(${mix(1, 0.97, ko).toFixed(4)})`; break;
        case 'sheet': op *= mix(1, 0.5, ko); tf = `scale(${mix(1, 0.955, ko).toFixed(4)})`; break;
        case 'drawer': op *= mix(1, 0.55, ko); tf = `translateX(${mix(0, -14, ko).toFixed(3)}%)`; break;
        case 'softWipe': tf = `scale(${mix(1, 1.03, ko).toFixed(4)})`; break;
        case 'iris': tf = `scale(${mix(1, 1.04, ko).toFixed(4)})`; break;
        case 'zoomIn': op *= 1 - ko; tf = `scale(${mix(1, 1.22, ko).toFixed(4)})`; filt = `blur(${(ko * 8).toFixed(2)}px)`; break;
        case 'blurFade': op *= 1 - ko; filt = `blur(${(ko * 16).toFixed(2)}px)`; break;
        case 'slideL': tf = `translateX(${mix(0, -100, ko).toFixed(3)}%)`; break;
        case 'slideR': tf = `translateX(${mix(0, 100, ko).toFixed(3)}%)`; break;
        default: op *= 1 - ko;
      }
    }
    return { op, tf, filt, clip };
  };

  window.seek = (T) => {
    T = clamp(T, 0, TOTAL - 1e-4);
    const act = [];
    for (let i = 0; i < SHOTS.length; i++) {
      const s = SHOTS[i], nx = SHOTS[i + 1];
      const inStart = i === 0 ? -1 : s.t0 - s.e / 2;
      const outEnd = nx ? s.t1 + nx.e / 2 : TOTAL + 1;
      if (T >= inStart && T < outEnd) act.push(i);
    }
    for (let i = 0; i < nodes.length; i++) if (!act.includes(i)) nodes[i].el.style.display = 'none';
    let primary = 0;
    for (const i of act) if (T >= SHOTS[i].t0) primary = i;

    const state = {};
    act.forEach((i) => {
      const s = SHOTS[i], n = nodes[i], nx = SHOTS[i + 1];
      build(i);
      n.el.style.display = 'block';
      n.el.style.zIndex = String(10 + i);
      const pIn = i === 0 ? 1 : clamp((T - (s.t0 - s.e / 2)) / s.e);
      const pOut = nx ? clamp((T - (s.t1 - nx.e / 2)) / nx.e) : 0;
      const st = trStyle(i, pIn, pOut);
      n.el.style.opacity = st.op.toFixed(4);
      n.el.style.transform = st.tf;
      n.el.style.filter = st.filt;
      n.el.style.clipPath = st.clip;

      const { lt, rt, hold } = local(s, T);
      state[i] = { lt, rt, hold };

      const wrap = n.inner.querySelector('.appwrap');
      if (wrap) wrap.style.transform = zoomT(n.inner, s, lt);
      const pg = n.inner.querySelector('.content > *');
      if (pg) {
        if (s.tr === 'x' && pIn < 1) {
          const k = easeIO(pIn);
          pg.style.opacity = k.toFixed(4);
          pg.style.transform = `translateY(${((1 - k) * 14).toFixed(2)}px)`;
        } else if (pg.style.opacity) { pg.style.opacity = ''; pg.style.transform = ''; }
      }
      applyA(n.inner, lt);
      (s.type || []).forEach(([a, b, name, text]) => { const el = elOf(n.inner, name); if (el) typeInto(el, text, clamp((lt - a) / (b - a))); });
      if (s.upd) s.upd(n.inner, lt, rt);
      navScroll(n.inner, lt);
      n.inner.style.transform = '';
    });

    /* 光标 / 点击 / 定格 / 字幕 —— 以主镜头为准 */
    const s = SHOTS[primary], n = nodes[primary], { lt, rt, hold } = state[primary];
    const cur = cursorOf(n.inner, s, lt);
    if (cur && cur.alpha > 0) {
      cursorEl.style.opacity = cur.alpha.toFixed(3);
      cursorEl.style.transform = `translate(${(cur.x - 8.75).toFixed(2)}px,${(cur.y - 5.25).toFixed(2)}px)`;
    } else cursorEl.style.opacity = 0;

    let ring = null;
    (s.clicks || []).forEach(([t, name]) => {
      const e = rt - t;
      const el = elOf(n.inner, name);
      if (el) el.classList.toggle('press', e >= 0 && e < 0.22);
      const h = (s.holds || []).find((x) => Math.abs(x.t - t) < 0.02);
      const dur = h ? h.d + 0.5 : 0.55;
      if (e >= 0 && e < dur && el) { const c = center(el); ring = { x: c[0], y: c[1], k: e / dur, long: !!h }; }
    });
    if (ring) {
      const k = ring.k, sc = mix(0.3, ring.long ? 1.25 : 1.05, easeOut(k));
      ringEl.style.opacity = (1 - Math.pow(k, 3)).toFixed(3);
      ringEl.style.transform = `translate(${ring.x.toFixed(2)}px,${ring.y.toFixed(2)}px)`;
      ringI.style.transform = `scale(${sc.toFixed(4)})`;
    } else ringEl.style.opacity = 0;

    let hk = 0;
    if (hold) { const e = rt - hold.t; hk = Math.min(clamp(e / 0.16), clamp((hold.d - e) / 0.26)); }
    dimEl.style.opacity = (0.3 * hk).toFixed(3);
    if (hk > 0) n.inner.style.transform = `scale(${(1 + 0.012 * hk).toFixed(4)})`;

    if (s.cap) {
      const a = Math.min(clamp((lt - 0.25) / 0.35), clamp((s.dur - lt) / 0.3));
      cap.style.opacity = a.toFixed(3);
      if (capmv.textContent !== s.cap[0]) capmv.textContent = s.cap[0];
      if (capnm.textContent !== s.cap[1]) capnm.textContent = s.cap[1];
    } else cap.style.opacity = 0;
    cap.classList.toggle('hold', !!hold);
    if (hold && captag.textContent !== hold.label) captag.textContent = hold.label;

    barfill.style.width = (T / TOTAL * 100).toFixed(3) + '%';
    fadeEl.style.opacity = T < 0.6 ? (1 - T / 0.6).toFixed(3) : 0;
  };

  window.DURATION = TOTAL; window.FPS = FPS; window.SHOT_COUNT = SHOTS.length;
  window.CUTS = SHOTS.map((s) => ({ id: s.id, t0: +s.t0.toFixed(3), t1: +s.t1.toFixed(3), dur: s.dur, tr: s.tr, e: s.e, cap: s.cap || null }));
  window.HOLDS = [];
  SHOTS.forEach((s) => (s.holds || []).forEach((h) => window.HOLDS.push({ T: +(s.t0 + h.t).toFixed(3), d: h.d, label: h.label, shot: s.id })));
  window.CLICKS = [];
  SHOTS.forEach((s) => (s.clicks || []).forEach((c) => window.CLICKS.push({ T: +(s.t0 + c[0]).toFixed(3), target: c[1], shot: s.id })));
  window.TYPES = [];
  SHOTS.forEach((s) => (s.type || []).forEach((ty) => window.TYPES.push({ T: +(s.t0 + ty[0]).toFixed(3), d: ty[1], target: ty[2], text: ty[3], shot: s.id })));
  window.ready = (async () => {
    try {
      const sample = '协奏 Concerto 高校学生组织智能工作台 0123456789';
      await Promise.all([900, 700, 500, 400].map((w) => document.fonts.load(`${w} 40px "Noto Sans SC"`, sample)));
      await document.fonts.ready;
    } catch (e) { /* 字体加载失败时按系统字体渲染 */ }
    window.seek(0);
    return true;
  })();
})();
