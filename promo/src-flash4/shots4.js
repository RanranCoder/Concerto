/* 协奏篇 III · 镜头表（180s / 36 镜头 / 120 BPM）
   时间单位：秒。cur=光标关键帧 [到达时刻, 元素, 偏移]；clicks=点击；holds=定格；zoom=推近 [完成时刻, 目标, 缩放]；type=打字 */
const A = (nav, crumb, content, o = {}) => APP({ nav, crumb, content, open: o.open || [], dark: o.dark, badge: o.badge, user: o.user, el: 'nav' });
const MV1 = '第一乐章 · 工作台', MV2 = '第二乐章 · 活动全流程', MV3 = '第三乐章 · 排班考勤', MV4 = '第四乐章 · 组织与资料', MV5 = '第五乐章 · 权限治理', MV6 = '第六乐章 · Concerto Agent';
const show = (el, on) => { if (el) el.style.display = on ? '' : 'none'; };
const txt = (el, s) => { if (el && el.textContent !== s) el.textContent = s; };

const SHOTS = [
  /* ---------- 序章 ---------- */
  { id: 'hero', dur: 5, tr: null, e: 0, html: HERO },
  { id: 'pain', dur: 3.5, tr: 'depth', e: 0.8, html: PAIN,
    upd(root, lt) {
      root.querySelectorAll('.frag').forEach((el, i) => {
        const k = easeOut(clamp01((lt - 0.15 - i * 0.07) / 0.5));
        const r = parseFloat(el.style.getPropertyValue('--r')) || 0;
        const dx = Math.sin(lt * 0.9 + i * 1.7) * 9, dy = Math.cos(lt * 0.75 + i * 2.3) * 7;
        el.style.opacity = (0.85 * k).toFixed(3);
        el.style.transform = `translate(${dx.toFixed(2)}px,${((1 - k) * 26 + dy).toFixed(2)}px) rotate(${r}deg)`;
      });
    } },
  { id: 'login', dur: 4.5, tr: 'sheet', e: 0.9, cap: ['序章', '登录 · 众智协奏，事事闭环'], html: P_LOGIN,
    cur: [[0.9, 'user'], [2.3, 'pwdtext'], [3.3, 'login']],
    clicks: [[1.0, 'user'], [3.7, 'login']],
    holds: [{ t: 3.7, d: 0.6, label: '登录' }],
    type: [[1.1, 1.9, 'usertext', '2024240101'], [2.5, 3.1, 'pwdtext', '••••••••']],
    zoom: [[0.8, 'logincard', 1.42]],
    upd(root, lt, rt) {
      const u = elOf(root, 'usertext'), p = elOf(root, 'pwdtext');
      if (u) u.style.color = lt > 1.1 ? 'var(--text)' : 'var(--text3)';
      if (p) p.style.color = lt > 2.5 ? 'var(--text)' : 'var(--text3)';
    } },
  { id: 'mv1', dur: 2, tr: 'depth', e: 0.7, html: () => MV('第一乐章', '工作台', '一屏掌握全局 · 待办与安排都在这里', ['本周安排', '待办', '活动进度', '工作入口'], '01') },

  /* ---------- 第一乐章 · 工作台 ---------- */
  { id: 'dash', dur: 9, tr: 'rise', e: 0.8, cap: [MV1, '本周安排 · 待办 · 工作入口'],
    html: () => A('/', '工作台', P_DASH(), { badge: 2 }),
    cur: [[1.0, 'week', { dx: -230, dy: 30 }], [2.4, 'week', { dx: 30, dy: 40 }], [4.3, 'todo'], [6.2, 'nav_activities']],
    clicks: [[6.9, 'nav_activities']],
    holds: [{ t: 6.9, d: 0.6, label: '进入活动管理' }],
    zoom: [[0.9, 'week', 1.5], [3.3, 'week', 1.5], [4.1, null, 1.3333333]] },
  { id: 'acts', dur: 8, tr: 'x', e: 0.6, cap: [MV1, '活动管理 · 状态与进度一屏看清'],
    html: () => A('/activities', '活动管理', P_ACTS()),
    cur: [[1.2, 'row1'], [2.6, 'row2'], [4.5, 'row2', { dx: -150, dy: 0 }]],
    clicks: [[4.9, 'row2']],
    holds: [{ t: 4.9, d: 0.6, label: '打开活动详情' }],
    zoom: [[1.3, 'acttable', 1.4], [6.2, 'acttable', 1.4]] },

  /* ---------- 第二乐章 · 活动全流程 ---------- */
  { id: 'mv2', dur: 2, tr: 'depth', e: 0.7, html: () => MV('第二乐章', '活动全流程', '从下达到归档 · 每一步都在同一处完成', ['策划书', '任务计划', '座位表', '评分', '签到'], '02') },
  { id: 'plan', dur: 7, tr: 'rise', e: 0.8, cap: [MV2, '策划书 · 在线阅读与审核'],
    html: () => A('/activities', '活动管理 / 十月主题党日活动', P_PLAN()),
    cur: [[1.4, 'paper', { dx: 0, dy: -70 }], [3.1, 'approve']],
    clicks: [[3.5, 'approve']],
    holds: [{ t: 3.5, d: 0.7, label: '通过审核' }],
    zoom: [[1.0, 'paper', 1.5], [2.5, 'paper', 1.5], [3.1, null, 1.3333333]],
    upd(root, lt, rt) {
      const done = rt >= 4.2;
      const b = elOf(root, 'banner');
      if (b) b.className = 'banner ' + (done ? 'ok' : 'warn');
      show(elOf(root, 'b0'), !done); show(elOf(root, 'b1'), done);
      const ap = elOf(root, 'approve');
      if (ap) { txt(ap, done ? '已通过' : '通过审核'); ap.style.opacity = done ? '.6' : ''; }
      const sc = elOf(root, 'statuschip');
      if (sc) { const c = sc.querySelector('.chip'); if (c) { c.className = 'chip ' + (done ? 'ok' : 'warn'); txt(c, done ? '已通过审核' : '策划审核'); } }
      const st = root.querySelectorAll('.stepper .step');
      if (st[2]) { st[2].className = 'step ' + (done ? 'done' : 'on'); st[2].querySelector('.dot').innerHTML = done ? IC('check', 12, 2.4) : '3'; }
      if (st[3]) { st[3].className = 'step ' + (done ? 'on' : ''); }
    } },
  { id: 'gantt', dur: 7, tr: 'x', e: 0.6, cap: [MV2, '任务计划 · 甘特图与依赖关系'],
    html: () => A('/activities', '活动管理 / 十月主题党日活动', P_GANTT()),
    cur: [[1.4, 'gantt', { dx: -330, dy: 60 }], [2.8, 'gantt', { dx: 40, dy: 120 }], [4.3, 'today']],
    clicks: [[4.7, 'today']],
    holds: [{ t: 4.7, d: 0.6, label: '定位今日' }],
    zoom: [[1.2, 'gantt', 1.42], [3.7, 'gantt', 1.42], [4.4, null, 1.3333333]],
    upd(root, lt, rt) { const g = elOf(root, 'gantt'); if (g) g.style.boxShadow = rt >= 5.3 ? '0 0 0 2px rgba(22,104,220,.28)' : ''; } },
  { id: 'seat', dur: 6, tr: 'x', e: 0.6, cap: [MV2, '座位表 · 点选即分配'],
    html: () => A('/activities', '活动管理 / 十月主题党日活动', P_SEAT()),
    cur: [[1.3, 'seat11']],
    clicks: [[1.7, 'seat11']],
    holds: [{ t: 1.7, d: 0.6, label: '分配座位' }],
    zoom: [[1.0, null, 1.36], [4.2, null, 1.36], [5.0, null, 1.3333333]],
    upd(root, lt, rt) {
      const done = rt >= 2.3;
      const s = elOf(root, 'seat11');
      if (s) { s.style.outline = done ? '2px solid var(--brand)' : ''; s.style.outlineOffset = '2px'; s.style.background = done ? '#fff' : ''; }
      txt(elOf(root, 'curpos'), done ? '2 排 2 座' : '1 排 1 座');
      txt(elOf(root, 'curzone'), done ? '参会区' : '嘉宾区');
      txt(elOf(root, 'curname'), done ? '王同学' : '张老师');
    } },
  { id: 'score', dur: 5, tr: 'x', e: 0.6, cap: [MV2, '评分 · 多维度规则与名次'],
    html: () => A('/activities', '活动管理 / 十月主题党日活动', P_SCORE()),
    cur: [[1.0, 'rule', { dx: 240, dy: 10 }], [2.3, 'addscore']],
    clicks: [[2.7, 'addscore']],
    holds: [{ t: 2.7, d: 0.6, label: '录入评分' }],
    zoom: [[0.9, null, 1.36], [4.2, null, 1.36]],
    upd(root, lt, rt) { show(elOf(root, 'newrow'), rt >= 3.3); } },
  { id: 'signin', dur: 5, tr: 'x', e: 0.6, cap: [MV2, '活动签到 · 扫码即签'],
    html: () => A('/routine/activity-schedules', '排班考勤 / 活动排班', P_SIGNIN(), { open: ['routine'] }),
    cur: [[1.1, 'qr'], [2.3, 'refreshqr']],
    clicks: [[2.7, 'refreshqr']],
    holds: [{ t: 2.7, d: 0.6, label: '刷新签到码' }],
    zoom: [[1.0, null, 1.36], [4.2, null, 1.36]],
    upd(root, lt, rt) {
      const done = rt >= 3.3;
      show(elOf(root, 'qr1'), !done); show(elOf(root, 'qr2'), done);
      txt(elOf(root, 'qrexp'), done ? '有效期至 10:35:00' : '有效期至 10:30:00');
    } },

  /* ---------- 第三乐章 · 排班考勤 ---------- */
  { id: 'mv3', dur: 2, tr: 'depth', e: 0.7, html: () => MV('第三乐章', '排班考勤', '让合适的人 · 出现在合适的时间', ['无课表', '活动排班', '考勤', '人工修正'], '03') },
  { id: 'course', dur: 5, tr: 'rise', e: 0.8, cap: [MV3, '无课表制作 · 批量导入课表'],
    html: () => A('/routine/course-schedule', '排班考勤 / 无课表制作', P_COURSE(), { open: ['routine'] }),
    cur: [[0.9, 'pick'], [2.5, 'genfree']],
    clicks: [[1.2, 'pick'], [2.9, 'genfree']],
    holds: [{ t: 1.2, d: 0.5, label: '选择课表文件' }, { t: 2.9, d: 0.6, label: '生成无课表' }],
    zoom: [[0.8, null, 1.36], [4.0, null, 1.36]],
    upd(root, lt, rt) {
      const p = elOf(root, 'picked'); if (p) p.style.opacity = rt >= 1.7 ? 1 : 0;
      const done = rt >= 3.5;
      const st = root.querySelectorAll('[data-el="steps"] .step');
      if (st[0]) st[0].className = 'step ' + (done ? 'done' : 'on');
      if (st[0]) st[0].querySelector('.dot').innerHTML = done ? IC('check', 12, 2.4) : '1';
      if (st[1]) st[1].className = 'step ' + (done ? 'on' : '');
      const g = elOf(root, 'genresult'); if (g) g.style.opacity = done ? 1 : 0;
    } },
  { id: 'free', dur: 5, tr: 'x', e: 0.6, cap: [MV3, '无课表 · 共同空闲一目了然'],
    html: () => A('/routine/free-schedules', '排班考勤 / 无课表', P_FREE(), { open: ['routine'] }),
    cur: [[1.0, 'cell23'], [3.5, 'usefree']],
    clicks: [[3.8, 'usefree']],
    holds: [{ t: 3.8, d: 0.6, label: '用于活动排班' }],
    zoom: [[1.0, 'cell23', 1.45], [2.6, 'cell23', 1.45], [3.3, null, 1.3333333]],
    upd(root, lt, rt) {
      const c = elOf(root, 'cell23'); if (c) c.style.boxShadow = rt < 3.3 ? 'inset 0 0 0 2px rgba(38,117,73,.35)' : '';
      const b = elOf(root, 'usefree'); if (b) txt(b, rt >= 4.4 ? '已加入排班' : '用于活动排班');
    } },
  { id: 'asched', dur: 3.5, tr: 'x', e: 0.6, cap: [MV3, '活动排班 · 按无课表自动匹配'],
    html: () => A('/routine/activity-schedules', '排班考勤 / 活动排班', P_ASCHED(), { open: ['routine'] }),
    cur: [[0.9, 'gen']],
    clicks: [[1.3, 'gen']],
    holds: [{ t: 1.3, d: 0.6, label: '生成排班' }],
    upd(root, lt, rt) {
      const cells = root.querySelectorAll('.stat .cell');
      const v = cells[2] && cells[2].querySelector('.val');
      if (v) txt(v, rt >= 1.9 ? '2' : '0');
    } },
  { id: 'attend', dur: 4.5, tr: 'x', e: 0.6, cap: [MV3, '考勤中心 · 自动判定与人工修正'],
    html: () => A('/routine/attendance', '排班考勤 / 考勤', P_ATTEND(), { open: ['routine'] }),
    cur: [[1.0, 'fix']],
    clicks: [[1.5, 'fix']],
    holds: [{ t: 1.5, d: 0.6, label: '人工修正' }],
    zoom: [[0.9, null, 1.36], [3.6, null, 1.36]],
    upd(root, lt, rt) {
      const done = rt >= 2.1;
      const row = root.querySelector('tr[data-row="2"]');
      if (!row) return;
      const tds = row.querySelectorAll('td');
      const c = tds[2] && tds[2].querySelector('.chip');
      if (c) { c.className = 'chip ' + (done ? '' : 'danger'); txt(c, done ? '请假' : '缺勤'); }
      if (tds[4]) txt(tds[4], done ? '人工修正' : '自动判定');
    } },

  /* ---------- 第四乐章 · 组织与资料 ---------- */
  { id: 'mv4', dur: 2, tr: 'depth', e: 0.7, html: () => MV('第四乐章', '组织与资料', '每一步都有迹可循', ['党务台账', '成员管理', '材料档案', '知识库', '通知'], '04') },
  { id: 'party', dur: 5, tr: 'rise', e: 0.8, cap: [MV4, '党务台账 · 发展历程全留痕'],
    html: () => A('/party/members', '党务台账', P_PARTY()),
    cur: [[1.0, 'view0']],
    clicks: [[1.5, 'view0']],
    holds: [{ t: 1.5, d: 0.6, label: '查看台账' }],
    zoom: [[0.9, null, 1.36], [3.6, null, 1.36]],
    upd(root, lt, rt) {
      const d = elOf(root, 'drawer');
      if (d) { const k = easeOut((rt - 2.1) / 0.5); d.style.transform = `translateX(${((1 - k) * 104).toFixed(2)}%)`; }
    } },
  { id: 'members', dur: 5, tr: 'x', e: 0.6, cap: [MV4, '成员管理 · 名册与账号关联'],
    html: () => A('/members', '成员管理', P_MEMBERS()),
    cur: [[1.0, 'acct3']],
    clicks: [[1.5, 'acct3']],
    holds: [{ t: 1.5, d: 0.6, label: '关联账号' }],
    zoom: [[0.9, null, 1.36], [3.8, null, 1.36]],
    upd(root, lt, rt) {
      const done = rt >= 2.1;
      const a = elOf(root, 'acct3'); const c = a && a.querySelector('.chip');
      if (c) { c.className = 'chip ' + (done ? 'ok' : 'warn'); txt(c, done ? '已关联' : '未关联'); }
      const cells = root.querySelectorAll('.stat .cell');
      const v = cells[3] && cells[3].querySelector('.val');
      if (v) txt(v.firstChild, done ? '1' : '2');
    } },
  { id: 'materials', dur: 6, tr: 'x', e: 0.6, cap: [MV4, '材料与档案 · 按活动归档'],
    html: () => A('/archive/materials', '材料与档案 / 材料库', P_MATERIALS(), { open: ['archive'] }),
    cur: [[1.0, 'upload']],
    clicks: [[1.5, 'upload']],
    holds: [{ t: 1.5, d: 0.6, label: '上传材料' }],
    zoom: [[1.0, null, 1.36], [4.4, null, 1.36]],
    upd(root, lt, rt) { show(elOf(root, 'matnew'), rt >= 2.1); } },
  { id: 'know', dur: 6, tr: 'x', e: 0.6, cap: [MV4, '知识库 · 资料可检索、可引用'],
    html: () => A('/knowledge', '知识库', P_KNOW()),
    cur: [[0.9, 'kbtext'], [3.3, 'kbadd']],
    clicks: [[3.7, 'kbadd']],
    holds: [{ t: 3.7, d: 0.6, label: '录入文档' }],
    type: [[1.1, 1.9, 'kbtext', '发展党员']],
    zoom: [[1.0, null, 1.36], [4.6, null, 1.36]],
    upd(root, lt, rt) {
      const k = elOf(root, 'kbtext'); if (k) k.style.color = lt > 1.1 ? 'var(--text)' : 'var(--text3)';
      const hit = rt >= 2.0;
      root.querySelectorAll('[data-el="kbtable"] .tbl tbody tr[data-row]').forEach((r, i) => { r.style.opacity = hit && ![0, 3].includes(i) ? 0.32 : 1; });
      show(elOf(root, 'kbnew'), rt >= 4.3);
    } },
  { id: 'notify', dur: 3, tr: 'x', e: 0.6, cap: [MV4, '通知中心 · 待办直达'],
    html: () => A('/', '通知中心', P_NOTIFY(), { badge: 2 }),
    cur: [[0.8, 'go0']],
    clicks: [[1.1, 'go0']],
    holds: [{ t: 1.1, d: 0.6, label: '去审核' }],
    zoom: [[0.8, 'n0', 1.35], [2.4, 'n0', 1.35]],
    upd(root, lt, rt) {
      const done = rt >= 1.7;
      const n = elOf(root, 'n0'); if (n) n.style.background = done ? '' : 'var(--info-bg)';
      const d = elOf(root, 'dot0'); if (d) d.style.background = done ? 'transparent' : 'var(--brand)';
    } },
  { id: 'org', dur: 3, tr: 'x', e: 0.6, cap: [MV4, '组织架构 · 分工与归属清晰'],
    html: () => A('/org/structure', '组织架构', P_ORG()),
    cur: [[0.8, 'addsub']],
    clicks: [[1.2, 'addsub']],
    holds: [{ t: 1.2, d: 0.6, label: '添加下级' }],
    zoom: [[0.8, null, 1.36], [2.4, null, 1.36]],
    upd(root, lt, rt) { show(elOf(root, 'subnew'), rt >= 1.8); } },

  /* ---------- 第五乐章 · 权限治理 ---------- */
  { id: 'mv5', dur: 2, tr: 'depth', e: 0.7, html: () => MV('第五乐章', '权限治理', '每一项操作 · 都有清晰的边界', ['角色权限', '权限码', '领域包', '发布生效'], '05') },
  { id: 'perm', dur: 10, tr: 'rise', e: 0.8, cap: [MV5, '角色与权限 · 细粒度授权与发布'],
    html: () => A('/admin/permissions', '用户与权限 / 权限管理', P_PERM(), { open: ['admin'] }),
    cur: [[1.0, 'chk1'], [3.2, 'chk2'], [5.4, 'publish']],
    clicks: [[1.4, 'chk1'], [3.6, 'chk2'], [6.0, 'publish']],
    holds: [{ t: 1.4, d: 0.6, label: '授权操作' }, { t: 3.6, d: 0.5, label: '授权操作' }, { t: 6.0, d: 0.8, label: '发布权限' }],
    zoom: [[0.9, null, 1.36], [4.6, null, 1.36], [5.4, null, 1.3333333]],
    upd(root, lt, rt) {
      const c1 = rt >= 2.0, c2 = rt >= 4.1, pub = rt >= 6.8;
      const box = (el, on) => { if (!el) return; el.style.background = on ? 'var(--brand)' : ''; el.style.color = on ? '#fff' : ''; el.style.border = on ? '' : '1px solid rgba(38,50,67,.3)'; el.innerHTML = on ? IC('check', 12, 3) : ''; };
      box(elOf(root, 'chk1'), c1); box(elOf(root, 'chk2'), c2);
      txt(elOf(root, 'seln'), c2 ? '5' : c1 ? '4' : '3');
      txt(elOf(root, 'pend'), pub ? '0' : c2 ? '2' : c1 ? '1' : '0');
      txt(elOf(root, 'ver'), pub ? '版本 3 · 使用账号 0 人' : '版本 2 · 使用账号 0 人');
      const t = elOf(root, 'toast');
      if (t) { const k = easeOut((rt - 6.8) / 0.45); t.style.opacity = k; t.style.transform = `translate(-50%,${((1 - k) * 20).toFixed(1)}px)`; }
    } },
  { id: 'packs', dur: 6, tr: 'x', e: 0.6, cap: [MV5, '领域包 · 按组织需要启用'],
    html: () => A('/admin/settings', '系统设置', P_PACKS()),
    post(root) {
      const nav = root.querySelector('.navin'); if (!nav) return;
      const items = Array.from(nav.querySelectorAll('.it'));
      const anchor = items.find(i => i.textContent.trim() === '志愿服务');
      if (anchor) anchor.setAttribute('data-el', 'volitem');
    },
    cur: [[1.1, 'pack2']],
    clicks: [[1.6, 'pack2']],
    holds: [{ t: 1.6, d: 0.6, label: '启用领域包' }],
    zoom: [[0.9, null, 1.36], [4.2, null, 1.36]],
    upd(root, lt, rt) {
      const done = rt >= 2.2;
      const w = elOf(root, 'packchip2'); const c = w && w.querySelector('.chip');
      if (c) { c.className = 'chip ' + (done ? '' : 'mute'); txt(c, done ? '已启用' : '未启用'); }
      const b = elOf(root, 'pack2'); if (b) txt(b, done ? '管理' : '查看');
      const v = elOf(root, 'volitem');
      if (v) { v.style.background = done ? 'var(--brand-soft)' : ''; v.style.color = done ? 'var(--brand-text)' : ''; v.style.fontWeight = done ? '600' : ''; }
    } },

  /* ---------- 第六乐章 · Concerto Agent ---------- */
  { id: 'mv6', dur: 2, tr: 'depth', e: 0.7, html: () => MV('第六乐章', 'Concerto Agent', '众智协奏 · 把工作交给专家团队', ['任务模板', '变更预览', '执行回执', '6 位专家'], '06') },
  { id: 'awelcome', dur: 8, tr: 'rise', e: 0.8, cap: [MV6, '任务模板 · 一句话开始'],
    html: () => A('/agent', 'Concerto', P_AGENT_WELCOME()),
    cur: [[1.0, 'say'], [4.1, 'send']],
    clicks: [[1.2, 'say'], [4.5, 'send']],
    holds: [{ t: 4.5, d: 0.7, label: '发送' }],
    type: [[1.4, 3.4, 'say', '为十月主题党日活动生成任务计划，并分配给组织部、文秘部和宣传部。']],
    zoom: [[1.0, null, 1.36], [3.6, null, 1.36], [4.2, null, 1.3333333]],
    upd(root, lt, rt) {
      const done = rt >= 5.2;
      show(elOf(root, 'board'), !done); show(elOf(root, 'recents'), !done); show(elOf(root, 'teamcard'), done);
      if (done) {
        const say = elOf(root, 'say');
        if (say) { say.textContent = '说说你要准备什么，或补充当前任务的要求…'; say.style.color = 'var(--text3)'; }
        root.querySelectorAll('.tm').forEach((el, i) => {
          const k = easeOut((rt - 5.2 - i * 0.14) / 0.4);
          el.style.opacity = k; el.style.transform = `translateY(${((1 - k) * 14).toFixed(1)}px)`;
        });
      }
    } },
  { id: 'aplan', dur: 10, tr: 'x', e: 0.6, cap: [MV6, '变更预览 · 先预览，再确认'],
    html: () => A('/agent', 'Concerto', P_AGENT_PLAN()),
    cur: [[2.0, 'preview', { dx: -120, dy: -50 }], [5.3, 'confirm']],
    clicks: [[5.9, 'confirm']],
    holds: [{ t: 5.9, d: 0.8, label: '确认执行' }],
    zoom: [[1.0, 'preview', 1.4], [4.2, 'preview', 1.4], [5.0, null, 1.3333333]],
    upd(root, lt, rt) {
      const done = rt >= 6.7;
      const p = elOf(root, 'preview');
      if (p) { p.style.background = done ? 'var(--ok-bg)' : ''; p.style.borderColor = done ? 'rgba(38,117,73,.35)' : ''; }
      txt(elOf(root, 'pvtitle'), done ? '已确认 · 正在执行' : '执行计划预览');
      txt(elOf(root, 'pvsub'), done ? '12 项变更写入中' : '先预览，再确认执行');
      const ic = elOf(root, 'pvicon'); if (ic) ic.style.color = done ? 'var(--ok)' : '';
      const b = elOf(root, 'confirm'); if (b) { txt(b, done ? '已确认' : '确认执行'); b.style.opacity = done ? '.6' : ''; }
    } },
  { id: 'adone', dur: 6, tr: 'x', e: 0.6, cap: [MV6, '执行回执 · 全程留痕'],
    html: () => A('/agent', 'Concerto', P_AGENT_DONE(), { dark: 1 }),
    cur: [[3.2, 'viewplan']],
    clicks: [[3.8, 'viewplan']],
    holds: [{ t: 3.8, d: 0.6, label: '查看任务计划' }],
    zoom: [[0.8, 'receipt', 1.4], [2.6, 'receipt', 1.4], [3.2, null, 1.3333333]] },
  { id: 'experts', dur: 6, tr: 'depth', e: 0.8, html: EXPERTS },

  /* ---------- 尾声 ---------- */
  { id: 'phones', dur: 5, tr: 'drawer', e: 0.9, html: PHONES },
  { id: 'tech', dur: 4, tr: 'depth', e: 0.8, html: TECH },
  { id: 'closing', dur: 3, tr: 'zoomIn', e: 0.8, html: CLOSING },
  { id: 'github', dur: 4, tr: 'depth', e: 0.8, html: GITHUB },
];
