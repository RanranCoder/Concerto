/* 协奏篇 III · 界面组件库（严格对齐 pams-web 真实设计规范与信息架构） */
const DURATION = 180, FPS = 30;

/* ---------- 品牌图形（pams-web/public/brand/concerto-symbol.svg 原样内联） ---------- */
const LOGO = (s = 30, mode = 'color') => {
  const c1 = mode === 'color' ? '#1668DC' : '#FFFFFF';
  return `<svg class="sym" width="${s}" height="${s}" viewBox="-60 -60 1374 1374"><path fill="${c1}" fill-rule="evenodd" d="M342 805V503Q342 461 383 428C570 287 856 196 1030 196C1074 196 1102 217 1102 245C1102 273 1078 291 1035 297V710H968V431C780 462 562 533 409 622V825ZM409 497V551C583 456 783 389 968 354V290C780 323 562 394 409 497Z"/><ellipse fill="${c1}" cx="352" cy="929" rx="215" ry="119" transform="rotate(-27 352 929)"/><ellipse fill="#C7F36B" cx="903" cy="804" rx="215" ry="119" transform="rotate(-27 903 804)"/></svg>`;
};

/* ---------- 图标 ---------- */
const PATHS = {
  grid: 'M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z',
  cal: 'M4 6h16v14H4zM4 10h16M8 3v5M16 3v5',
  clock: 'M12 21a9 9 0 100-18 9 9 0 000 18zM12 7v5l3 2',
  robot: 'M8 4h8v3H8zM5 8h14v9H5zM9.5 12.5h.01M14.5 12.5h.01M9 20h6',
  book: 'M5 4h11a3 3 0 013 3v13H8a3 3 0 01-3-3zM8 17h11',
  idc: 'M3 5h18v14H3zM8 15a2 2 0 100-4 2 2 0 000 4zM13 9h5M13 13h5',
  team: 'M9 11a3 3 0 100-6 3 3 0 000 6zM3 20c0-3 3-5 6-5s6 2 6 5M17 11a2.5 2.5 0 100-5M17 15c2 0 4 1.6 4 5',
  doc: 'M6 3h8l5 5v13H6zM14 3v5h5M9 12h6M9 16h6',
  folder: 'M3 6h6l2 2h10v11H3z',
  set: 'M12 15a3 3 0 100-6 3 3 0 000 6zM12 3v3M12 18v3M3 12h3M18 12h3M5.6 5.6l2.1 2.1M16.3 16.3l2.1 2.1M5.6 18.4l2.1-2.1M16.3 7.7l2.1-2.1',
  apt: 'M9 4h6v4H9zM3 16h6v4H3zM15 16h6v4h-6zM12 8v4M6 16v-4h12v4',
  exp: 'M9 3h6M10 3v6l-5 9a2 2 0 002 3h12a2 2 0 002-3l-5-9V3',
  bell: 'M6 16V11a6 6 0 1112 0v5l2 2H4zM10 20h4',
  moon: 'M20 14.5A8 8 0 119.5 4a7 7 0 1010.5 10.5z',
  sun: 'M12 16a4 4 0 100-8 4 4 0 000 8zM12 2v2M12 20v2M2 12h2M20 12h2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4',
  search: 'M11 18a7 7 0 100-14 7 7 0 000 14zM16 16l4.5 4.5',
  plus: 'M12 5v14M5 12h14',
  lock: 'M6 11h12v9H6zM9 11V8a3 3 0 016 0v3',
  user: 'M12 12a4 4 0 100-8 4 4 0 000 8zM4 20c0-4 4-6 8-6s8 2 8 6',
  check: 'M5 12.5l4.5 4.5L19 7.5',
  arrow: 'M5 12h14M13 6l6 6-6 6',
  down: 'M6 9l6 6 6-6',
  right: 'M9 6l6 6-6 6',
  dl: 'M12 4v11M7 11l5 5 5-5M5 20h14',
  edit: 'M4 20h4L19 9l-4-4L4 16zM14 6l4 4',
  refresh: 'M20 12a8 8 0 11-2.6-5.9M20 4v5h-5',
  close: 'M6 6l12 12M18 6L6 18',
  eye: 'M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12zM12 15a3 3 0 100-6 3 3 0 000 6z',
  eyeoff: 'M4 4l16 16M6 6C3.5 8 2 12 2 12s4 7 10 7c1.7 0 3.2-.5 4.5-1.2M10 5.2C10.6 5.1 11.3 5 12 5c6 0 10 7 10 7s-1 1.8-2.7 3.6',
  send: 'M4 12l16-8-6 16-3-6z',
  spark: 'M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8z',
  clip: 'M8 4h8v3H8zM6 7h12v13H6zM9 11h6M9 15h4',
  link: 'M10 14a4 4 0 005.6 0l3-3a4 4 0 00-5.6-5.6l-1 1M14 10a4 4 0 00-5.6 0l-3 3a4 4 0 005.6 5.6l1-1',
  qr: 'M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h3v3h-3zM18 18h2v2h-2z',
  play: 'M7 5l12 7-12 7z',
  filter: 'M4 5h16l-6 7v6l-4 2v-8z',
  upload: 'M12 16V5M7 10l5-5 5 5M5 20h14',
  print: 'M7 8V4h10v4M5 8h14v8h-2v4H7v-4H5z',
  save: 'M5 4h11l3 3v13H5zM8 4v5h7V4M8 20v-6h8v6',
  history: 'M4 12a8 8 0 108-8H6M4 4v4h4M12 8v4l3 2',
  shield: 'M12 3l8 3v6c0 5-3.4 8-8 9-4.6-1-8-4-8-9V6z',
  key: 'M14 10a4 4 0 11-3.9 5L5 20v-3h3v-3h3z',
  phone: 'M7 3h10v18H7zM11 18h2',
  chat: 'M4 5h16v11H9l-5 4z',
  star: 'M12 4l2.4 5.2 5.6.6-4.2 3.8 1.2 5.4L12 16.4 7 19l1.2-5.4L4 9.8l5.6-.6z',
  flag: 'M5 21V4M5 5h12l-2 4 2 4H5',
  side: 'M4 4h16v16H4zM9 4v16',
  dot: 'M12 12h.01',
};
const IC = (n, s = 16, w = 1.7) => `<svg width="${s}" height="${s}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="${w}" stroke-linecap="round" stroke-linejoin="round"><path d="${PATHS[n] || PATHS.dot}"/></svg>`;

/* ---------- 基础组件 ---------- */
const btn = (label, o = {}) => `<span class="btn ${o.pri ? 'pri' : ''} ${o.sm ? 'sm' : ''} ${o.dg ? 'dg' : ''}"${o.id ? ` data-el="${o.id}"` : ''}>${o.ic ? IC(o.ic, 14) : ''}${label}</span>`;
const chip = (label, kind = '', o = {}) => `<span class="chip ${kind}"${o.id ? ` data-el="${o.id}"` : ''}>${o.nodot ? '' : '<i></i>'}${label}</span>`;
const tabs = (list) => `<div class="tabs">${list.map(([t, n, on]) => `<span class="tab ${on ? 'on' : ''}">${t}${n != null ? `<em>${n}</em>` : ''}</span>`).join('')}</div>`;
const stats = (list) => `<div class="card stat">${list.map(([lab, val, unit, sub]) => `<div class="cell"><div class="lab">${lab}</div><div class="val">${val}${unit ? `<small>${unit}</small>` : ''}</div>${sub ? `<div class="sub">${sub}</div>` : ''}</div>`).join('')}</div>`;
const tbl = (cols, rows, o = {}) => `<table class="tbl"><colgroup>${cols.map(c => `<col style="width:${c.w || 'auto'}">`).join('')}</colgroup>${o.nohead ? '' : `<thead><tr>${cols.map(c => `<th>${c.t}</th>`).join('')}</tr></thead>`}<tbody>${rows.map((r, i) => `<tr${o.rowid ? ` data-row="${i}"` : ''}>${r.map((c, j) => `<td>${c}</td>`).join('')}</tr>`).join('')}${o.extra || ''}</tbody></table>`;
const avatar = (ch, s = 26) => `<span class="av" style="width:${s}px;height:${s}px;font-size:${Math.round(s * 0.45)}px">${ch}</span>`;
const bar = (p, color) => `<span class="pbar" style="display:inline-block;width:76px;vertical-align:middle"><i style="width:${p}%;${color ? `background:${color}` : ''}"></i></span>`;

/* ---------- 真实侧边栏信息架构（MainLayout.tsx） ---------- */
const NAV = [
  { g: '日常工作', items: [
    { k: '/', t: '工作台', i: 'grid' },
    { k: '/activities', t: '活动管理', i: 'cal' },
    { k: 'routine', t: '排班考勤', i: 'clock', car: 1, subs: [['排班', '/routine/schedules'], ['我的排班', '/routine/my-schedules'], ['活动排班', '/routine/activity-schedules'], ['考勤', '/routine/attendance'], ['无课表制作', '/routine/course-schedule'], ['无课表', '/routine/free-schedules']] },
  ] },
  { g: '智能协作', items: [
    { k: '/agent', t: 'Concerto', i: 'robot' },
    { k: '/knowledge', t: '知识库', i: 'book' },
    { k: '/admin/benchmark', t: '协作实验', i: 'exp' },
  ] },
  { g: '组织与资料', items: [
    { k: '/party/members', t: '党务台账', i: 'idc' },
    { k: '/youth', t: '团务工作', i: 'apt' },
    { k: '/volunteer', t: '志愿服务', i: 'team' },
    { k: '/members', t: '成员管理', i: 'idc' },
    { k: 'content', t: '内容宣传', i: 'doc', car: 1, subs: [['推文', '/content/articles'], ['新闻稿', '/content/news']] },
    { k: 'archive', t: '材料与档案', i: 'folder', car: 1, subs: [['材料库', '/archive/materials'], ['模板库', '/archive/templates'], ['素拓加分', '/archive/credits'], ['通知公告', '/archive/announcements'], ['群聊管理', '/archive/group-chats']] },
  ] },
  { g: '系统管理', items: [
    { k: 'admin', t: '用户与权限', i: 'team', car: 1, subs: [['用户管理', '/admin/users'], ['权限管理', '/admin/permissions']] },
    { k: '/admin/settings', t: '系统设置', i: 'set' },
    { k: '/org/structure', t: '组织架构', i: 'apt' },
  ] },
];
const NAV_TOTAL = NAV.reduce((n, g) => n + g.items.reduce((m, it) => m + 1 + (it.subs ? it.subs.length : 0), 0), 0);

const sidebar = (active, o = {}) => {
  const openKeys = o.open || [];
  let h = `<div class="sider"><div class="brand">${LOGO(30, o.dark ? 'white' : 'color')}<div class="wm"><b>Concerto · 协奏</b><span>高校学生组织智能工作台</span></div></div>
  <div class="org"><small>信息与智能工程学院</small><strong>党建办公室</strong></div><div class="nav"><div class="navin">`;
  NAV.forEach(g => {
    h += `<div class="grp">${g.g}</div>`;
    g.items.forEach(it => {
      const isOpen = openKeys.includes(it.k) || (it.subs && it.subs.some(s => s[1] === active));
      const on = active === it.k || (it.subs && it.subs.some(s => s[1] === active) && !isOpen);
      h += `<div class="it ${on ? 'on' : ''}"${o.el ? ` data-el="${o.el}${it.k.replace(/\//g, '_')}"` : ''}>${IC(it.i)}<span>${it.t}</span>${it.car ? `<span class="car">${IC(isOpen ? 'down' : 'right', 12)}</span>` : ''}</div>`;
      if (it.subs && isOpen) it.subs.forEach(s => { h += `<div class="it sub ${active === s[1] ? 'on' : ''}"${o.el ? ` data-el="${o.el}${s[1].replace(/\//g, '_')}"` : ''}>${s[0]}</div>`; });
    });
  });
  h += `</div></div><div class="acct">${avatar(o.user ? o.user[0] : '林')}<div><b>${o.user ? o.user[0] : '林同学'}</b><small>${o.user ? o.user[1] : '文秘部'}</small></div></div></div>`;
  return h;
};

const APP = (o) => `<div class="appwrap"><div class="app ${o.dark ? 'dark' : ''}">
${sidebar(o.nav, { open: o.open, dark: o.dark, user: o.user, el: o.el })}
<div class="main">
  <div class="hdr"><div class="crumb"><span>党建办公室</span><span>/</span><b>${o.crumb}</b></div><span class="sp"></span>
    <span class="icb">${IC(o.dark ? 'sun' : 'moon')}</span>
    <span class="icb" style="position:relative">${IC('bell')}${o.badge ? `<span style="position:absolute;right:2px;top:2px;min-width:14px;height:14px;border-radius:7px;background:#BB3344;color:#fff;font-size:9px;display:flex;align-items:center;justify-content:center;padding:0 3px">${o.badge}</span>` : ''}</span>
    <span class="user">${avatar(o.user ? o.user[0] : '林', 26)}<span>${o.user ? o.user[0] : '林同学'}（${o.user ? o.user[1] : '文秘部'}）</span></span>
  </div>
  <div class="content">${o.content}</div>
</div></div></div>`;

/* ---------- 工具 ---------- */
const center = (el, px = 0.5, py = 0.5) => { if (!el) return [960, 540]; const r = el.getBoundingClientRect(); return [r.left + r.width * px, r.top + r.height * py]; };
const elOf = (root, name) => root.querySelector(`[data-el="${name}"]`);
/* 把 app 坐标系里的矩形（1440×810 设计稿）放大到舞台：S 为目标缩放（1.3333 = 铺满） */
const focusT = (rect, S) => {
  const cx = rect.x + rect.w / 2, cy = rect.y + rect.h / 2;
  const k = S / 1.3333333;
  let tx = 960 - cx * S, ty = 540 - cy * S;
  const maxTx = 1920 - 1440 * S, maxTy = 1080 - 810 * S;
  if (maxTx < 0) tx = Math.max(maxTx, Math.min(0, tx)); else tx = maxTx / 2;
  if (maxTy < 0) ty = Math.max(maxTy, Math.min(0, ty)); else ty = maxTy / 2;
  return `translate(${tx.toFixed(2)}px,${ty.toFixed(2)}px) scale(${k.toFixed(5)})`;
};
const mix = (a, b, k) => a + (b - a) * k;
const clamp01 = (x) => Math.max(0, Math.min(1, x));
const easeOut = (x) => 1 - Math.pow(1 - Math.max(0, Math.min(1, x)), 3);
const easeIO = (x) => { x = Math.max(0, Math.min(1, x)); return x < 0.5 ? 4 * x * x * x : 1 - Math.pow(-2 * x + 2, 3) / 2; };
const lerpT = (A, B, k) => {
  const a = A.match(/translate\(([-\d.]+)px,([-\d.]+)px\) scale\(([\d.]+)\)/), b = B.match(/translate\(([-\d.]+)px,([-\d.]+)px\) scale\(([\d.]+)\)/);
  return `translate(${mix(+a[1], +b[1], k).toFixed(2)}px,${mix(+a[2], +b[2], k).toFixed(2)}px) scale(${mix(+a[3], +b[3], k).toFixed(5)})`;
};
/* 打字机：把文本按进度写进元素 */
const typeInto = (el, text, k, caret = true) => {
  if (!el) return;
  const n = Math.max(0, Math.min(text.length, Math.round(text.length * k)));
  el.innerHTML = text.slice(0, n) + (caret && n < text.length ? '<span style="opacity:.9">|</span>' : '');
};
