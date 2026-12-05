/* 协奏篇 III · 页面重建（布局与文案取自真实页面与设计稿） */

/* ============ 登录页 ============ */
const P_LOGIN = () => `<div class="appwrap"><div class="app" style="align-items:center;justify-content:center">
  <div class="card" style="width:1000px;height:620px;display:flex;overflow:hidden;box-shadow:var(--sh2)" data-el="logincard">
    <div style="width:480px;padding:44px 48px;display:flex;flex-direction:column;background:#fff">
      <div class="rowx" style="gap:12px">
        <span style="width:40px;height:40px;border-radius:10px;background:#1668DC;display:flex;align-items:center;justify-content:center">${LOGO(26, 'white').replace('class="sym"', '')}</span>
        <div style="line-height:1.25"><div style="font-size:17px;font-weight:700">协奏 <span style="font-weight:500;color:var(--text2);font-size:14px">Concerto</span></div><div class="sm mute">学生组织智能工作台</div></div>
      </div>
      <div style="margin-top:38px;font-size:24px;font-weight:700">登录</div>
      <div class="mute" style="margin-top:4px">继续你的工作</div>
      <div style="margin-top:26px;font-size:13px;color:var(--text2)">用户名</div>
      <div class="inp" style="height:40px;margin-top:8px;width:100%" data-el="user"><span style="opacity:.55">${IC('user', 15)}</span><b data-el="usertext" style="color:var(--text3)">用户名 / 学号</b></div>
      <div style="margin-top:18px;font-size:13px;color:var(--text2)">密码</div>
      <div class="inp" style="height:40px;margin-top:8px;width:100%;justify-content:space-between"><span class="rowx" style="gap:8px"><span style="opacity:.55">${IC('lock', 15)}</span><b data-el="pwdtext" style="color:var(--text3)">请输入密码</b></span><span style="opacity:.5">${IC('eyeoff', 15)}</span></div>
      <div class="btn pri" data-el="login" style="height:40px;margin-top:26px;justify-content:center;font-size:14px;border-radius:8px">登 录</div>
      <div class="sm mute" style="margin-top:16px">登录即表示同意《服务条款》与《隐私政策》。</div>
      <div style="height:1px;background:var(--line);margin:22px 0 16px"></div>
      <div style="text-align:center;font-size:13px;color:var(--text2)">还没有组织？<span class="lk">注册新组织</span></div>
      <div style="margin-top:auto;font-size:11px;color:var(--text3)">© 2026 协奏 Concerto · 通用学生组织智能工作台</div>
    </div>
    <div style="flex:1;position:relative;background:linear-gradient(160deg,#E8F1FF 0%,#F4F8FF 60%,#EAF2FF 100%);display:flex;align-items:center;justify-content:center;overflow:hidden">
      <div class="num" style="position:absolute;top:-26px;left:0;right:0;text-align:center;font-size:104px;font-weight:700;letter-spacing:.02em;color:rgba(22,104,220,.09)">CONCERTO</div>
      <div class="num" style="position:absolute;bottom:-30px;left:0;right:0;text-align:center;font-size:104px;font-weight:700;letter-spacing:.02em;color:rgba(22,104,220,.09)">CONCERTO</div>
      <div style="font-size:22px;font-weight:700;color:#263243;letter-spacing:.02em">众智协奏，<span style="color:#1668DC">事事闭环。</span></div>
    </div>
  </div>
</div></div>`;

/* ============ 工作台 ============ */
const WEEK = [
  ['周一', 12, []],
  ['周二', 13, [['活动', '第四十期培训班', '学术报告厅', 'act']]],
  ['今天', 14, [['活动', '第四十期培训班', '学术报告厅', 'act'], ['活动', '十月主题党日', '党员活动室', 'act'], ['排班 / 09:00', '办公室值班', '陈同学', 'sch'], ['任务 / 截止', '核对培训班名单', '陈同学', 'doc']]],
  ['周四', 15, [['活动', '第四十期培训班', '学术报告厅', 'act']]],
  ['周五', 16, []],
];
const P_DASH = () => `<div class="pg">
  <div class="pt"><div><h1>工作台</h1><p>查看本周安排，跟进活动与待处理事项</p></div><span class="sp"></span>${btn('新增活动', { pri: 1, ic: 'plus', id: 'newact' })}</div>
  <div class="card" style="display:flex;overflow:hidden;height:92px" data-a="up">
    <div style="width:136px;background:var(--brand);color:#fff;display:flex;flex-direction:column;align-items:center;justify-content:center;line-height:1.15">
      <div style="font-size:32px;font-weight:700">14</div><div style="font-size:12px;opacity:.9">10月 / 周三</div></div>
    <div style="flex:1;background:var(--act-bg);display:flex;align-items:center;gap:0;padding:0 8px">
      ${[['今天的安排', '4 项安排'], ['第四十期培训班', '活动 / 学术报告厅'], ['十月主题党日', '活动 / 党员活动室']].map(([t, s], i) => `<div style="flex:1;padding:0 20px;${i ? 'border-left:1px solid rgba(22,104,220,.16)' : ''}"><div style="font-size:14px;font-weight:600;color:${i === 0 ? 'var(--brand)' : 'var(--text)'}">${t}</div><div class="sm mute">${s}</div></div>`).join('')}
    </div>
  </div>
  ${stats([['活动总数', '3', '', '全部活动'], ['执行中', '2', '', '持续跟进'], ['本周排班', '1', '', '本周时段'], ['我的待办', '1', '', '待处理任务']])}
  <div style="display:flex;gap:14px;flex:1;min-height:0">
    <div class="card pad" style="flex:1;display:flex;flex-direction:column;min-width:0" data-a="up" data-d="0.08" data-el="week">
      <div class="rowx"><div><div class="h2">本周安排</div><div class="sm mute">2026年10月12日 — 10月18日</div></div><span class="sp" style="flex:1"></span>
        <span class="seg"><span class="on">工作日</span><span>全局</span></span></div>
      <div class="rowx sm mute" style="gap:16px;margin-top:10px"><span class="rowx" style="gap:5px"><i style="width:8px;height:8px;border-radius:2px;background:var(--act);display:inline-block"></i>活动</span><span class="rowx" style="gap:5px"><i style="width:8px;height:8px;border-radius:2px;background:var(--sch);display:inline-block"></i>排班</span><span class="rowx" style="gap:5px"><i style="width:8px;height:8px;border-radius:2px;background:var(--doc);display:inline-block"></i>任务截止</span></div>
      <div style="display:flex;gap:8px;margin-top:10px;flex:1;min-height:0">
        ${WEEK.map(([d, n, items], i) => `<div style="flex:1;background:${i === 2 ? 'var(--today-bg, #F0F7FF)' : 'var(--soft)'};border-radius:8px;padding:10px 10px 8px;display:flex;flex-direction:column;gap:6px">
          <div class="rowx" style="justify-content:space-between"><span class="sm" style="color:${i === 2 ? 'var(--brand)' : 'var(--text3)'};font-weight:${i === 2 ? 600 : 400}">${d}</span><span class="sm" style="${i === 2 ? 'background:var(--brand);color:#fff;border-radius:4px;padding:0 6px' : 'color:var(--text3)'}">${n}</span></div>
          ${items.map(it => `<div style="background:#fff;border-radius:6px;padding:6px 10px;border-left:3px solid var(--${it[3]});box-shadow:var(--sh1)"><div class="sm" style="color:var(--${it[3]});font-size:11px;line-height:1.35">${it[0]}</div><div style="font-size:13px;font-weight:600;margin-top:1px;line-height:1.4">${it[1]}</div><div class="sm mute" style="line-height:1.35">${it[2]}</div></div>`).join('') || `<div class="sm mute" style="text-align:center;margin-top:26px">暂无安排</div>`}
          <div class="sm mute" style="margin-top:auto;text-align:center">${items.length} 项安排</div>
        </div>`).join('')}
      </div>
    </div>
    <div style="width:318px;display:flex;flex-direction:column;gap:14px">
      <div class="card pad" data-a="up" data-d="0.14" data-el="todo">
        <div class="rowx"><div class="h2">待处理</div><span class="sp" style="flex:1"></span>${chip('1 项', 'warn')}</div>
        <div style="margin-top:12px"><div style="font-size:14px;font-weight:600">核对培训班名单</div>
          <div class="rowx" style="margin-top:6px"><span class="sm mute">陈同学 / 截止 10-14</span><span class="sp" style="flex:1"></span>${chip('执行中', '')}</div>
          <div class="lk" style="margin-top:8px;display:inline-block">查看任务</div></div>
      </div>
      <div class="card pad" style="flex:1" data-a="up" data-d="0.2">
        <div class="h2">工作入口</div>
        ${[['folder', '材料与档案', '查看策划、议程与名单', 'doc'], ['spark', 'Concerto', '根据已有资料准备工作', 'ast'], ['bell', '通知公告', '跟进组织发布的工作安排', 'warn']].map(([ic, t, s, c], i) => `<div class="rowx" style="gap:12px;padding:12px 0;${i ? 'border-top:1px solid var(--line)' : ''}"><span style="width:36px;height:36px;border-radius:8px;background:var(--${c}-bg);color:var(--${c});display:flex;align-items:center;justify-content:center;flex:none">${IC(ic, 17)}</span><span><div style="font-size:13px;font-weight:600">${t}</div><div class="sm mute">${s}</div></span></div>`).join('')}
      </div>
    </div>
  </div>
</div>`;

/* ============ 活动管理 ============ */
const ACT_ROWS = [
  ['九月新成员见面会', '文体部 / 党员活动室', '其他', ['已归档', 'mute'], '10 / 10', 100, '3 份', '林同学', '林', '2026-09-25'],
  ['第四十期入党积极分子培训班', '组织部 / 学术报告厅', '党课', ['执行中', ''], '8 / 12', 67, '3 份', '陈同学', '陈', '2026-10-13'],
  ['十月主题党日活动', '党建办公室 / 党员活动室', '主题党日', ['策划审核', 'warn'], '3 / 8', 38, '3 份', '林同学', '林', '2026-10-14'],
  ['部门工作例会', '党建办公室 / 会议室 302', '会议', ['排期中', ''], '2 / 5', 40, '3 份', '周同学', '周', '2026-10-16'],
  ['校园志愿服务活动', '青年科技部 / 校园服务站', '志愿服务', ['已下达', 'warn'], '0 / 6', 0, '3 份', '刘同学', '刘', '2026-10-17'],
  ['发展对象专题学习', '组织部 / 综合楼 201', '讲座', ['已完成', 'ok'], '6 / 6', 100, '3 份', '陈同学', '陈', '2026-10-20'],
];
const P_ACTS = () => `<div class="pg">
  <div class="pt"><div><h1>活动管理</h1><p>从活动下达到材料归档，协同完成每一步</p></div><span class="sp"></span>${btn('新建活动', { pri: 1, ic: 'plus', id: 'newact' })}</div>
  ${stats([['全部活动', '6', '', '当前组织的活动'], ['策划审核', '1', '', '待处理的策划'], ['执行中', '1', '', '跟进执行进度'], ['已归档', '1', '', '查看历史材料']])}
  <div class="card" style="flex:1;display:flex;flex-direction:column;min-height:0" data-el="acttable">
    <div style="padding:8px 16px 0">${tabs([['全部活动', 6, 1], ['已下达', 1], ['排期中', 1], ['策划审核', 1], ['执行中', 1], ['已完成', 1], ['已归档', 1]])}</div>
    <div class="rowx" style="padding:12px 16px;gap:10px">
      <span class="inp" style="width:260px">${IC('search')}<b style="color:var(--text3)">搜索活动名称 / 主题 / 负责人</b></span>
      <span class="inp" style="width:120px;justify-content:space-between"><b style="color:var(--text)">全部类型</b>${IC('down', 13)}</span>
      <span class="inp" style="width:130px;justify-content:space-between"><b style="color:var(--text)">全部负责部门</b>${IC('down', 13)}</span>
      <span class="lk">清除筛选</span><span class="sp" style="flex:1"></span>
      <span class="seg"><span class="on">标准</span><span>紧凑</span></span>
    </div>
    ${tbl([{ w: '27%', t: '活动名称' }, { w: '9%', t: '类型' }, { w: '10%', t: '状态' }, { w: '14%', t: '任务进度' }, { w: '7%', t: '材料' }, { w: '12%', t: '负责人' }, { w: '11%', t: '活动日期' }, { w: '10%', t: '操作' }],
      ACT_ROWS.map((r, i) => [`<div data-el="row${i}"><div style="font-weight:600">${r[0]}</div><div class="t2">${r[1]}</div></div>`, r[2], chip(r[3][0], r[3][1]), `<span class="rowx" style="gap:8px;white-space:nowrap"><span>${r[4]}</span>${bar(r[5])}</span>`, r[6], `<span class="rowx" style="gap:8px">${avatar(r[8], 24)}${r[7]}</span>`, r[9], `<span class="rowx" style="gap:10px"><span class="lk">详情</span><span class="lk">编辑</span></span>`]), { rowid: 1 })}
    <div class="rowx" style="padding:12px 16px;border-top:1px solid var(--line)"><span class="sm mute">共 6 项活动</span><span class="sp" style="flex:1"></span>
      <span class="rowx" style="gap:6px"><span class="btn sm">‹</span><span class="btn sm" style="border-color:var(--brand);color:var(--brand)">1</span><span class="btn sm">›</span><span class="inp" style="height:28px;font-size:12px">6 项 / 页 ${IC('down', 12)}</span></span></div>
  </div>
</div>`;

/* ============ 活动详情 ============ */
const DETAIL_TABS = [['任务计划', null], ['基本信息', null], ['材料', 3], ['策划书', null], ['议程', 5], ['座位表', null], ['评分', null], ['签到', null], ['推文', 2]];
const detailHead = (tab, step = 3) => `<div>
  <div class="lk" style="font-size:13px">‹ 返回活动列表</div>
  <div class="rowx" style="margin-top:8px;gap:10px"><span data-el="statuschip">${chip('策划审核', 'warn')}</span><span class="sm mute">ACT-2026-002</span></div>
  <div class="rowx" style="margin-top:4px"><h1 style="font-size:28px;font-weight:700;letter-spacing:-.01em">十月主题党日活动</h1><span class="sp" style="flex:1"></span>
    ${btn('编辑活动', { ic: 'edit' })}${btn('推进至执行中', { pri: 1 })}</div>
  <div class="rowx sm mute" style="gap:18px;margin-top:4px"><span class="rowx" style="gap:5px">${IC('cal', 14)}2026-10-14 19:00 — 20:30</span><span class="rowx" style="gap:5px">${IC('flag', 14)}党员活动室</span><span class="rowx" style="gap:5px">${IC('team', 14)}党建办公室 / 林同学</span></div>
</div>
<div class="card stepper">${[['已下达', 1], ['排期中', 2], ['策划审核', 3], ['执行中', 4], ['已完成', 5], ['已归档', 6]].map(([t, n], i) => `<div class="step ${n < step ? 'done' : n === step ? 'on' : ''}"><span class="dot">${n < step ? IC('check', 12, 2.4) : n}</span>${t}</div>${i < 5 ? '<span class="ln"></span>' : ''}`).join('')}</div>
${tabs(DETAIL_TABS.map(([t, n]) => [t, n, t === tab]))}`;

const P_PLAN = () => `<div class="pg">
  ${detailHead('策划书')}
  <div class="card" style="flex:1;display:flex;flex-direction:column;min-height:0;overflow:hidden">
    <div class="rowx" style="padding:14px 18px"><div><div class="h2">活动策划书</div><div class="sm mute">按原稿阅读、检查与审核</div></div><span class="sp" style="flex:1"></span>
      <span class="inp" style="width:128px;justify-content:space-between"><b style="color:var(--text)">v3 · 当前版本</b>${IC('down', 13)}</span>
      ${btn('打开 Word')}${btn('下载 Word', { ic: 'dl' })}${btn('审核与版本')}${btn('编辑策划', { pri: 1 })}</div>
    <div class="banner warn" style="margin:0 18px;border-radius:8px" data-el="banner">
      <span class="rowx" style="flex:1;gap:10px" data-el="b0">${chip('待审核', 'warn')}<span>v3 / 林同学 更新于 2026-10-12 16:40</span></span>
      <span class="rowx" style="flex:1;gap:10px;display:none" data-el="b1">${chip('已通过', 'ok')}<span>v3 · 林同学 提交于 10-12 16:40 · 审核人 陈同学 已通过</span></span>
      <span class="sp"></span>${btn('驳回', { id: 'reject' })}<span class="btn pri" data-el="approve">通过审核</span></div>
    <div style="display:flex;flex:1;min-height:0;margin-top:12px;border-top:1px solid var(--line)">
      <div style="width:186px;padding:14px 16px;border-right:1px solid var(--line);flex:none">
        <div class="h3">文档目录</div>
        ${['活动背景', '活动目的', '活动安排', '责任分工', '经费预算', '注意事项', '应急预案'].map((t, i) => `<div class="sm" style="padding:7px 0;color:${i === 1 ? 'var(--brand)' : 'var(--text2)'};font-weight:${i === 1 ? 600 : 400}">${t}</div>`).join('')}
        <div style="height:1px;background:var(--line);margin:10px 0"></div>
        <div class="sm mute">A4 纵向</div><div class="sm mute">210 × 297 mm</div>
      </div>
      <div style="flex:1;display:flex;flex-direction:column;min-width:0;background:var(--soft)">
        <div class="rowx" style="padding:8px 14px;gap:14px"><span class="rowx" style="gap:6px"><span class="sm" style="font-weight:600">活动策划书.docx</span>${chip('排版示例', 'mute', { nodot: 1 })}</span><span class="sp" style="flex:1"></span>
          <span class="sm mute">缩放</span><span class="inp" style="height:26px;font-size:12px">适合宽度 ${IC('down', 12)}</span><span class="icb">${IC('grid', 14)}</span></div>
        <div style="flex:1;display:flex;justify-content:center;padding:6px 20px 0;overflow:hidden">
          <div style="width:560px;background:#fff;box-shadow:var(--sh2);padding:34px 48px;font-size:12px;color:#263243;line-height:1.75" data-el="paper">
            <div class="sm mute" style="font-size:10px">十月主题党日活动 / 活动策划书</div>
            <div style="height:1px;background:var(--line);margin:8px 0 22px"></div>
            <div style="text-align:center;font-size:19px;font-weight:700">十月主题党日活动</div>
            <div style="text-align:center;font-size:17px;font-weight:700;margin-top:2px">活动策划书</div>
            <div style="text-align:center;font-size:11px;color:var(--text3);margin-top:12px">党建办公室</div>
            <div style="text-align:center;font-size:11px;color:var(--text3)">2026-10-14　版本 v3</div>
            <div style="font-size:13px;font-weight:700;margin-top:20px">一、活动背景</div>
            <div>为持续推进学院组织建设，结合本学期工作安排，组织开展本次集中学习与交流活动。</div>
            <div style="font-size:13px;font-weight:700;margin-top:14px">二、活动目的</div>
            <div>加强理论学习，提升思想认识，推动学习成果转化为服务师生、参与学院建设的具体行动。</div>
            <div style="font-size:13px;font-weight:700;margin-top:14px">三、活动安排</div>
            <div>活动时间：2026-10-14 19:00 — 20:30</div>
            <div>活动地点：党员活动室</div>
            <div>面向对象：本院党员及入党积极分子</div>
            <table class="tbl" style="margin-top:10px;font-size:11px"><thead><tr><th style="padding:6px 8px">时间</th><th style="padding:6px 8px">活动环节</th><th style="padding:6px 8px">负责人</th></tr></thead>
              <tbody><tr><td style="padding:6px 8px">18:30</td><td style="padding:6px 8px">参会签到与入场</td><td style="padding:6px 8px">周同学</td></tr><tr><td style="padding:6px 8px">19:00</td><td style="padding:6px 8px">主持人开场</td><td style="padding:6px 8px">周同学</td></tr><tr><td style="padding:6px 8px">19:05</td><td style="padding:6px 8px">主题学习与交流</td><td style="padding:6px 8px">张老师</td></tr></tbody></table>
          </div>
        </div>
        <div class="rowx sm mute" style="padding:8px 14px"><span>共 2 页</span><span class="sp" style="flex:1"></span><span>A4 纵向 · 白色纸张</span><span style="margin-left:14px">100%</span></div>
      </div>
    </div>
  </div>
</div>`;

/* ============ 任务计划（甘特图） ============ */
const GANTT_ROWS = [
  ['党建办公室', '3 / 3 完成', [['01', '确认活动目标与分工', '林同学', '已完成', 'ok', 4, 5, 100], ['02', '策划初稿编写', '林同学', '已完成', 'ok', 6, 6, 100], ['03', '策划定稿确认', '林同学', '已完成', 'ok', 8, 4, 100]]],
  ['组织部', '0 / 2 完成', [['04', '场地与设备确认', '周同学', '已逾期', 'danger', 6, 6, 60], ['05', '核对参会名单', '陈同学', '执行中 · 前置冲突', 'danger', 8, 6, 75]]],
];
const P_GANTT = () => `<div class="pg">
  ${detailHead('任务计划')}
  <div class="card" style="flex:1;display:flex;flex-direction:column;min-height:0">
    <div class="rowx" style="padding:12px 18px"><span style="font-size:20px;font-weight:700">3</span><span class="sm mute">/ 12 项完成</span><span style="width:120px">${bar(25)}</span><span class="sm mute">25%</span>
      <span class="sp" style="flex:1"></span>${chip('全部 12', '', { nodot: 1 })}${chip('逾期 1', 'mute', { nodot: 1 })}${chip('前置冲突 3', 'mute', { nodot: 1 })}${chip('未排期 1', 'mute', { nodot: 1 })}</div>
    <div class="banner warn" style="margin:0 18px" data-el="risk">${IC('flag', 15)}<span>1 项任务已逾期，3 项存在前置冲突，1 项尚未排期。建议先处理会影响活动筹备的任务。</span><span class="sp"></span><span class="lk" style="color:inherit">查看风险</span></div>
    <div class="rowx" style="padding:12px 18px;gap:10px"><span class="inp" style="width:220px">${IC('search')}<b style="color:var(--text3)">搜索任务、负责人</b></span>
      <span class="inp" style="width:110px;justify-content:space-between"><b style="color:var(--text)">全部部门</b>${IC('down', 13)}</span><span class="sp" style="flex:1"></span>
      <span class="seg"><span>列表</span><span class="on">甘特图</span></span>
      <span class="inp" style="width:96px;justify-content:space-between"><b style="color:var(--text)">日视图</b>${IC('down', 13)}</span>${btn('定位今日', { sm: 1, id: 'today' })}${btn('适合全部', { sm: 1 })}</div>
    <div style="flex:1;min-height:0;margin:0 18px 14px;border:1px solid var(--line);border-radius:8px;overflow:hidden;display:flex;flex-direction:column" data-el="gantt">
      <div class="rowx" style="padding:8px 14px;border-bottom:1px solid var(--line);background:var(--soft)"><span class="sm">10/3 — 10/21</span><span class="sp" style="flex:1"></span><span class="sm mute">‹ 前一周　后一周 ›</span><span class="rowx sm" style="gap:5px;margin-left:14px"><i style="width:12px;height:12px;border-radius:3px;background:var(--brand);display:inline-block"></i>依赖线</span></div>
      <div style="display:flex;flex:1;min-height:0">
        <div style="width:330px;flex:none;border-right:1px solid var(--line)">
          <div class="rowx sm mute" style="height:38px;padding:0 14px;border-bottom:1px solid var(--line)">任务 / 负责人 / 状态</div>
          ${GANTT_ROWS.map(g => `<div class="rowx" style="height:26px;padding:0 14px;background:var(--soft);border-bottom:1px solid var(--line)"><span class="sm" style="font-weight:600">${g[0]}</span><span class="sp" style="flex:1"></span><span class="sm mute">${g[1]}</span></div>
            ${g[2].map(r => `<div class="rowx" style="height:36px;padding:0 14px;gap:10px;border-bottom:1px solid var(--line)"><span class="sm mute" style="width:18px">${r[0]}</span><span style="flex:1;min-width:0"><div style="font-size:13px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">${r[2] === '林同学' && r[0] === '03' ? '◇ ' : ''}${r[1]}</div><div class="sm" style="color:var(--${r[4] === 'ok' ? 'ok' : r[4] === 'danger' ? 'danger' : 'text3'})">${r[2]}　${r[3]}</div></span>${avatar(r[2][0], 22)}</div>`).join('')}`).join('')}
        </div>
        <div style="flex:1;position:relative;overflow:hidden">
          <div style="display:flex;height:38px;border-bottom:1px solid var(--line)">
            ${['3', '4', '5', '6', '7', '8', '9', '10', '11', '12', '13', '14', '15', '16', '17', '18', '19'].map((d, i) => `<div style="flex:1;border-right:1px solid var(--line);text-align:center;padding-top:4px;${i === 9 ? 'background:var(--today-bg,#F0F7FF)' : ''}"><div class="sm" style="font-size:11px;color:${i === 9 ? 'var(--brand)' : 'var(--text3)'};font-weight:${i === 9 ? 700 : 400}">${d}</div><div class="sm" style="font-size:10px;color:var(--text3)">${['六', '日', '一', '二', '三', '四', '五', '六', '日', '一', '二', '三', '四', '五', '六', '日', '一', '二', '三'][i]}</div></div>`).join('')}
          </div>
          <div style="position:absolute;left:${(9 + 0.5) / 19 * 100}%;top:38px;bottom:0;width:1px;background:var(--brand);opacity:.5"></div>
          <div style="position:absolute;left:${(11 + 0.5) / 19 * 100}%;top:38px;bottom:0;width:1px;background:var(--danger);opacity:.45"></div>
          ${GANTT_ROWS.map(g => `<div style="height:26px;border-bottom:1px solid var(--line);background:var(--soft)"></div>${g[2].map(r => `<div style="height:36px;border-bottom:1px solid var(--line);position:relative">
            <div data-a="grow" data-d="${0.15 + r[5] * 0.03}" style="position:absolute;left:${r[5] / 19 * 100}%;width:${r[6] / 19 * 100}%;top:8px;height:20px;border-radius:4px;background:var(--${r[4]}-bg);border:1px solid var(--${r[4]});display:flex;align-items:center;padding:0 8px;gap:6px;overflow:hidden">
              <span style="font-size:11px;font-weight:600;color:var(--${r[4]});white-space:nowrap">${r[1]}</span><span class="sp" style="flex:1"></span><span style="font-size:11px;font-weight:700;color:var(--${r[4]})">${r[7]}%</span></div></div>`).join('')}`).join('')}
        </div>
      </div>
      <div class="rowx sm mute" style="padding:8px 14px;border-top:1px solid var(--line);gap:16px"><span class="rowx" style="gap:5px"><i style="width:14px;height:5px;border-radius:3px;background:var(--ok);display:inline-block"></i>已完成</span><span class="rowx" style="gap:5px"><i style="width:14px;height:5px;border-radius:3px;background:var(--brand);display:inline-block"></i>进行中</span><span class="rowx" style="gap:5px"><i style="width:14px;height:5px;border-radius:3px;background:var(--danger);display:inline-block"></i>逾期 / 冲突</span><span class="rowx" style="gap:5px"><i style="width:14px;height:5px;border-radius:3px;background:var(--dis);display:inline-block"></i>待开始</span><span class="sp" style="flex:1"></span><span>显示 5 / 12 项任务</span></div>
    </div>
  </div>
</div>`;

/* ============ 座位表 ============ */
const SEATS = [
  ['张老师', '李老师', '王老师', '赵老师', '刘同学', '李同学', '陈同学', '林同学'],
  ['周同学', '王同学', '刘同学', '李同学', '陈同学', '林同学', '周同学', '王同学'],
  ['刘同学', '李同学', '陈同学', '林同学', '周同学', '王同学', '刘同学', '李同学'],
  ['陈同学', '林同学', '周同学', '王同学', '刘同学', '李同学', '陈同学', '林同学'],
  ['周同学', '王同学', '刘同学', '李同学', '陈同学', '林同学', '周同学', '王同学'],
  ['刘同学', '李同学', '', '', '', '', '', ''],
];
const P_SEAT = () => `<div class="pg">
  ${detailHead('座位表')}
  <div style="display:flex;gap:14px;flex:1;min-height:0">
    <div class="card" style="flex:1;display:flex;flex-direction:column;min-width:0">
      <div class="rowx" style="padding:14px 18px"><div><div class="h2">座位安排</div><div class="sm mute">共 48 座 / 已分配 42 座 / 空余 6 座</div></div><span class="sp" style="flex:1"></span><span class="seg"><span class="on">座位图</span><span>名单</span></span></div>
      <div style="flex:1;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:10px;padding:0 20px 16px" data-el="seats">
        <div style="width:340px;height:36px;border-radius:6px;background:var(--soft);border:1px solid var(--line);display:flex;align-items:center;justify-content:center;font-size:13px;color:var(--text2)">讲 台 / 主 席 台</div>
        ${SEATS.map((row, i) => `<div class="rowx" style="gap:10px"><span class="sm mute" style="width:34px;text-align:right">${i + 1} 排</span>
          ${row.map((n, j) => `<span${i === 1 && j === 1 ? ' data-el="seat11"' : ''} data-a="pop" data-d="${0.1 + (i * 8 + j) * 0.012}" style="width:74px;height:40px;border-radius:6px;display:flex;align-items:center;justify-content:center;font-size:12px;${n ? (i === 0 ? 'background:var(--doc-bg);color:var(--doc);border:1px solid rgba(193,123,32,.3)' : 'background:var(--act-bg);color:var(--act);border:1px solid rgba(22,104,220,.2)') + (i === 0 && j === 0 ? 'outline:2px solid var(--brand);outline-offset:2px' : '') : 'border:1px dashed rgba(38,50,67,.25);color:var(--text3)'}">${n || '空座'}</span>`).join('')}
          ${i < 5 ? '<span style="width:26px"></span>' : ''}
        </div>`).join('')}
        <div class="rowx sm mute" style="gap:18px;margin-top:4px"><span class="rowx" style="gap:5px"><i style="width:10px;height:10px;border-radius:3px;background:var(--doc-bg);border:1px solid rgba(193,123,32,.4);display:inline-block"></i>嘉宾区</span><span class="rowx" style="gap:5px"><i style="width:10px;height:10px;border-radius:3px;background:var(--act-bg);border:1px solid rgba(22,104,220,.3);display:inline-block"></i>参会区</span><span class="rowx" style="gap:5px"><i style="width:10px;height:10px;border-radius:3px;border:1px dashed rgba(38,50,67,.3);display:inline-block"></i>空座</span></div>
      </div>
    </div>
    <div style="width:290px;display:flex;flex-direction:column;gap:14px">
      <div class="card pad"><div class="h2">当前座位</div><div class="sm mute" style="margin-top:2px" data-el="curpos">1 排 1 座</div>
        <div class="rowx" style="margin-top:14px"><span class="sm mute" style="width:76px">所属区域</span><span style="font-weight:600" data-el="curzone">嘉宾区</span></div>
        <div class="rowx" style="margin-top:10px"><span class="sm mute" style="width:76px">已分配人员</span><span style="font-weight:600" data-el="curname">张老师</span></div>
        <div class="rowx" style="margin-top:14px;gap:10px">${btn('分配人员', { pri: 1, sm: 1, id: 'assign' })}<span class="lk">清空座位</span></div></div>
      <div class="card pad" style="flex:1"><div class="h2">布局设置</div>
        ${[['布局类型', '剧院式'], ['排数 / 每排座位', '6 排 / 8 座'], ['过道', '第 4 座后']].map(([k, v]) => `<div class="rowx" style="margin-top:12px"><span class="sm mute" style="width:96px">${k}</span><span style="font-weight:600">${v}</span></div>`).join('')}
        <div class="sm mute" style="margin-top:14px;line-height:1.7">点击座位后分配人员；名单视图适合逐项核对。正式布局编辑保留现有画布与表格编辑能力。</div></div>
    </div>
  </div>
</div>`;

/* ============ 评分 ============ */
const P_SCORE = () => `<div class="pg">
  ${detailHead('评分')}
  <div class="card pad" data-el="rule"><div class="rowx"><div><div class="h2">评分规则</div><div class="sm mute">按维度分别录入，当前总分 100 分</div></div><span class="sp" style="flex:1"></span>${btn('新增维度', { sm: 1 })}</div>
    <div style="display:flex;gap:0;margin-top:14px;border:1px solid var(--line);border-radius:8px;overflow:hidden">
      ${[['内容质量', 40], ['现场表现', 35], ['协作配合', 25]].map(([t, n], i) => `<div style="flex:1;padding:16px 20px;${i ? 'border-left:1px solid var(--line)' : ''}"><div class="h3">${t}</div><div style="font-size:24px;font-weight:700;margin-top:6px">${n}<span class="sm mute" style="font-weight:400"> 分</span></div><div class="sm mute" style="margin-top:6px">满分 ${n} 分　<span class="lk">编辑</span></div></div>`).join('')}
    </div></div>
  <div class="card" style="flex:1;display:flex;flex-direction:column;min-height:0" data-el="scoretable">
    <div class="rowx" style="padding:14px 18px"><div><div class="h2">评分结果</div><div class="sm mute">4 条记录 / 同分同名次</div></div><span class="sp" style="flex:1"></span>${btn('录入评分', { pri: 1, ic: 'plus', id: 'addscore' })}</div>
    ${tbl([{ w: '8%', t: '名次' }, { w: '20%', t: '参评对象' }, { w: '14%', t: '分组' }, { w: '13%', t: '内容质量 /40' }, { w: '13%', t: '现场表现 /35' }, { w: '13%', t: '协作配合 /25' }, { w: '11%', t: '总分' }, { w: '8%', t: '操作' }],
      [['1', '第一学习小组', '计科2301', 37, 32, 24, 93], ['2', '第二学习小组', '软件2302', 35, 33, 23, 91], ['2', '第三学习小组', '计科2302', 36, 31, 24, 91], ['4', '第四学习小组', '软件2301', 34, 30, 23, 87]].map((r, i) => [`<span style="display:inline-flex;width:26px;height:26px;border-radius:6px;align-items:center;justify-content:center;font-weight:700;${i === 0 ? 'background:var(--doc-bg);color:var(--doc)' : 'background:var(--soft2);color:var(--text2)'}">${r[0]}</span>`, `<span style="font-weight:600">${r[1]}</span>`, r[2], r[3], r[4], r[5], `<span style="font-weight:700">${r[6]}</span><div class="t2">满分 100</div>`, '<span class="lk">查看</span>']), { rowid: 1, extra: `<tr data-el="newrow" style="display:none;background:var(--info-bg)"><td><span style="display:inline-flex;width:26px;height:26px;border-radius:6px;align-items:center;justify-content:center;font-weight:700;background:var(--soft2);color:var(--text2)">5</span></td><td><span style="font-weight:600">第五学习小组</span></td><td>计科2303</td><td>35</td><td>31</td><td>22</td><td><span style="font-weight:700">88</span><div class="t2">满分 100</div></td><td><span class="lk">查看</span></td></tr>` })}
    <div class="sm mute" style="padding:12px 18px;border-top:1px solid var(--line)">每个维度限制在 0 至该维度满分之间。总分按维度相加，名次采用同分同名次（如 1、2、2、4）。</div>
  </div>
</div>`;

/* ============ 活动排班（含签到现场） ============ */
const RT_TABS = [['排班', '/routine/schedules'], ['我的排班', '/routine/my-schedules'], ['活动排班', '/routine/activity-schedules'], ['考勤', '/routine/attendance'], ['无课表制作', '/routine/course-schedule'], ['无课表', '/routine/free-schedules']];
const rtTabs = (active) => `<div style="display:flex;gap:26px;border-bottom:1px solid var(--line);padding:0 4px">${RT_TABS.map(([t, k]) => `<span class="tab ${k === active ? 'on' : ''}" style="height:36px">${t}</span>`).join('')}</div>`;
const aschedHead = (tab) => `<div class="pt"><div><h1>活动排班</h1><p>把无课人员安排到活动各节次，复核草稿后发布并进入考勤。</p></div><span class="sp"></span>${btn('人工排班', { ic: 'plus' })}${btn('生成排班', { pri: 1, ic: 'spark', id: 'gen' })}</div>
  <div class="card pad" style="display:flex;align-items:center;gap:16px">${chip('关联活动', '')}<div><div class="h2">第四十期入党积极分子培训班</div><div class="sm mute" style="margin-top:2px">组织部　学术报告厅　<span class="lk">查看活动详情</span></div></div><span class="sp" style="flex:1"></span>
    <span class="inp" style="width:250px;justify-content:space-between"><b style="color:var(--text)">第四十期入党积极分子培训班</b>${IC('down', 13)}</span></div>
  ${stats([['活动班次', '2', '', '当前活动'], ['待发布草稿', '0', '', '需要复核'], ['已发布', '2', '', '进入考勤'], ['已结束', '0', '', '可查看考勤']])}
  <div style="display:flex;gap:26px;border-bottom:1px solid var(--line);padding:0 4px"><span class="tab ${tab === 'shift' ? 'on' : ''}" style="height:36px">班次安排</span><span class="tab ${tab === 'signin' ? 'on' : ''}" style="height:36px">签到现场</span></div>`;

const P_ASCHED = () => `<div class="pg">${rtTabs('/routine/activity-schedules')}${aschedHead('shift')}
  <div style="display:flex;gap:14px;flex:1;min-height:0">
    ${[['10月14日 14:00 — 15:40', '学术报告厅 · 签到与入场', 6, 6, '已发布', 'ok', ['陈同学', '林同学', '周同学', '王同学', '李同学', '刘同学']], ['10月14日 15:40 — 17:20', '学术报告厅 · 主题学习', 4, 4, '已发布', 'ok', ['陈同学', '林同学', '周同学', '王同学']]].map((s, i) => `<div class="card pad" style="flex:1;display:flex;flex-direction:column" data-a="up" data-d="${0.1 + i * 0.1}">
      <div class="rowx"><div><div class="h2">${s[0]}</div><div class="sm mute" style="margin-top:2px">${s[1]}</div></div><span class="sp" style="flex:1"></span>${chip(s[4], s[5])}</div>
      <div class="rowx" style="margin-top:12px;gap:8px"><span class="sm mute">需要 ${s[2]} 人</span>${bar(Math.round(s[3] / s[2] * 100), 'var(--ok)')}<span class="sm">已排 ${s[3]} / ${s[2]}</span></div>
      <div style="margin-top:14px;display:flex;flex-wrap:wrap;gap:8px">${s[6].map(n => `<span class="rowx" style="gap:6px;height:30px;padding:0 10px;border-radius:6px;background:var(--soft);border:1px solid var(--line);font-size:12px">${avatar(n[0], 20)}${n}</span>`).join('')}</div>
      <div class="rowx" style="margin-top:auto;padding-top:14px;border-top:1px solid var(--line)"><span class="sm mute">来源：结合无课表自动匹配</span><span class="sp" style="flex:1"></span><span class="lk">查看班次</span></div>
    </div>`).join('')}
    <div class="card pad" style="width:300px;flex:none" data-a="up" data-d="0.3">
      <div class="h2">排班依据</div>
      <div class="sm mute" style="margin-top:4px">2026-2027-1 · 组织部无课表</div>
      ${[['共同空闲', '周四 第 3 节', '12 人可参与'], ['冲突提示', '2 个班次重叠', '需人工复核'], ['生成结果', '2 个班次草稿', '确认后发布']].map(([k, v, s]) => `<div style="margin-top:14px;padding:12px;border-radius:8px;background:var(--soft)"><div class="sm mute">${k}</div><div style="font-weight:600;margin-top:2px">${v}</div><div class="sm mute">${s}</div></div>`).join('')}
      <div class="banner info" style="margin-top:14px">${IC('spark', 15)}<span>自动排班不解决全部冲突，发布前需人工复核。</span></div>
    </div>
  </div>
</div>`;

const QR_BITS = (() => { let s = 20261205; const r = () => { s = (s * 1664525 + 1013904223) >>> 0; return s / 4294967296; }; const n = 21, g = []; for (let y = 0; y < n; y++) { g.push([]); for (let x = 0; x < n; x++) g[y].push(r() > 0.5 ? 1 : 0); } const finder = (ox, oy) => { for (let y = 0; y < 7; y++) for (let x = 0; x < 7; x++) { const e = x === 0 || x === 6 || y === 0 || y === 6, c = x >= 2 && x <= 4 && y >= 2 && y <= 4; g[oy + y][ox + x] = (e || c) ? 1 : 0; } }; finder(0, 0); finder(14, 0); finder(0, 14); return g; })();
const QR = (size) => { const c = size / 21; let r = ''; QR_BITS.forEach((row, y) => row.forEach((v, x) => { if (v) r += `<rect x="${(x * c).toFixed(2)}" y="${(y * c).toFixed(2)}" width="${(c + 0.4).toFixed(2)}" height="${(c + 0.4).toFixed(2)}" fill="#263243"/>`; })); return `<svg width="${size}" height="${size}" viewBox="0 0 ${size} ${size}">${r}</svg>`; };
const QR_BITS2 = (() => { let s = 77031; const r = () => { s = (s * 1664525 + 1013904223) >>> 0; return s / 4294967296; }; const n = 21, g = []; for (let y = 0; y < n; y++) { g.push([]); for (let x = 0; x < n; x++) g[y].push(r() > 0.5 ? 1 : 0); } const finder = (ox, oy) => { for (let y = 0; y < 7; y++) for (let x = 0; x < 7; x++) { const e = x === 0 || x === 6 || y === 0 || y === 6, c = x >= 2 && x <= 4 && y >= 2 && y <= 4; g[oy + y][ox + x] = (e || c) ? 1 : 0; } }; finder(0, 0); finder(14, 0); finder(0, 14); return g; })();
const QR2 = (size) => { const c = size / 21; let r = ''; QR_BITS2.forEach((row, y) => row.forEach((v, x) => { if (v) r += `<rect x="${(x * c).toFixed(2)}" y="${(y * c).toFixed(2)}" width="${(c + 0.4).toFixed(2)}" height="${(c + 0.4).toFixed(2)}" fill="#1668DC"/>`; })); return `<svg width="${size}" height="${size}" viewBox="0 0 ${size} ${size}">${r}</svg>`; };

const P_SIGNIN = () => `<div class="pg">${rtTabs('/routine/activity-schedules')}${aschedHead('signin')}
  <div style="display:flex;gap:14px;flex:1;min-height:0">
    <div class="card pad" style="width:300px;flex:none;display:flex;flex-direction:column;align-items:center" data-el="qrcard">
      <div class="h2">活动签到码</div>${chip('签到已开启', 'ok')}
      <div style="margin-top:14px;padding:10px;background:#fff;border:1px solid var(--line);border-radius:8px" data-el="qr"><span data-el="qr1">${QR(168)}</span><span data-el="qr2" style="display:none">${QR2(168)}</span></div>
      <div class="sm mute" style="margin-top:10px" data-el="qrexp">有效期至 10:30:00</div>
      <div class="rowx" style="gap:8px;margin-top:12px">${btn('刷新签到码', { sm: 1, ic: 'refresh', id: 'refreshqr' })}${btn('关闭签到', { sm: 1, dg: 1 })}</div>
      <div class="sm mute" style="margin-top:12px;padding:10px;border-radius:8px;background:var(--soft);line-height:1.6">活动使用统一签到码；刷新后旧码作废。班次发布后才进入排班考勤。</div>
    </div>
    <div style="flex:1;display:flex;flex-direction:column;gap:14px;min-width:0">
      <div class="card" style="flex:1;display:flex;flex-direction:column;min-height:0">
        <div class="rowx" style="padding:14px 18px"><div class="h2">签到记录</div><span class="sp" style="flex:1"></span>${btn('刷新', { sm: 1, ic: 'refresh' })}</div>
        ${tbl([{ w: '22%', t: '姓名' }, { w: '20%', t: '学号' }, { w: '22%', t: '签到时间' }, { w: '22%', t: '联系电话' }, { w: '14%', t: '来源' }],
          [['林同学', '20240001', '10-14 09:55', '13800000000', chip('扫码', '')], ['陈同学', '20240002', '10-14 09:57', '13800000001', chip('扫码', '')], ['周同学', '20240003', '10-14 09:58', '13800000002', chip('扫码', '')], ['王同学', '20240004', '10-14 10:01', '13800000003', chip('补签', 'warn')]].map(r => r), { rowid: 1 })}
        <div class="rowx" style="padding:12px 18px;border-top:1px solid var(--line)"><span class="sm mute">共 4 条</span><span class="sp" style="flex:1"></span><span class="btn sm">‹</span><span class="btn sm" style="border-color:var(--brand);color:var(--brand)">1</span><span class="btn sm">›</span></div>
      </div>
      <div class="card pad"><div class="h2">签到字段设置</div><div class="sm mute" style="margin-top:4px">按活动需要选择签到时采集的字段</div>
        <div class="rowx" style="gap:10px;margin-top:12px">${btn('签到字段设置', { sm: 1, ic: 'set' })}</div></div>
    </div>
  </div>
</div>`;
