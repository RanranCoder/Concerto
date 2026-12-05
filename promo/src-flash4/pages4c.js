/* 协奏篇 III · Concerto Agent / 移动端 / 影片卡 */

/* ============ Concerto Agent ============ */
const AGENT_TASKS = [
  ['十月主题党日筹备', '待确认', '10-12 16:40'],
  ['第四十期培训班排班', '已完成', '10-12 10:20'],
  ['核对培训班名单', '已完成', '10-11 19:05'],
  ['起草活动报道', '已完成', '10-10 21:30'],
  ['查活动归档要求', '已完成', '10-09 15:12'],
];
const agentSide = (sel = 0) => `<div style="width:250px;flex:none;border-right:1px solid var(--line);background:var(--canvas);display:flex;flex-direction:column;padding:14px 12px">
  <div class="rowx" style="gap:8px;padding:2px 4px"><span style="color:var(--brand)">${IC('spark', 18)}</span><span style="font-weight:600">Concerto Agent</span><span class="sp" style="flex:1"></span><span class="icb">${IC('side', 16)}</span></div>
  <div class="btn" style="margin-top:12px;justify-content:center">${IC('plus')}新建任务</div>
  <span class="inp" style="margin-top:10px;width:100%">${IC('search')}<b style="color:var(--text3)">搜索任务</b></span>
  <div class="seg" style="margin-top:10px"><span class="on">全部</span><span>待确认</span><span>已完成</span></div>
  <div class="sm mute" style="margin-top:12px;padding:0 4px">任务历史</div>
  <div style="margin-top:6px;display:flex;flex-direction:column;gap:2px">
    ${AGENT_TASKS.map((t, i) => `<div style="padding:9px 10px;border-radius:8px;background:${i === sel ? 'var(--brand-soft)' : 'transparent'}"><div class="rowx"><span style="font-weight:600;flex:1;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">${t[0]}</span>${t[1] === '待确认' ? chip('待确认', 'warn') : ''}</div><div class="sm mute" style="margin-top:2px">${t[1]} · ${t[2]}</div></div>`).join('')}
  </div>
  <div style="margin-top:auto;padding-top:10px;border-top:1px solid var(--line)">
    <div class="rowx" style="gap:8px"><span style="color:var(--text2)">${IC('shield', 16)}</span><span style="font-weight:600">能力与资料范围</span></div>
    <div class="sm mute" style="margin-top:4px;line-height:1.7">只引用当前账号有权查看的资料；写操作先预览、后确认。</div>
  </div>
</div>`;

const composer = (o = {}) => `<div class="card" style="padding:12px 14px;box-shadow:var(--sh1);border:1px solid var(--line)" data-el="composer">
  <div style="min-height:44px;color:${o.text ? 'var(--text)' : 'var(--text3)'}" data-el="say">${o.text || '说说你要准备什么，或补充当前任务的要求…'}</div>
  <div class="rowx" style="gap:8px;margin-top:8px">
    <span class="icb">${IC('plus', 16)}</span><span class="icb">${IC('clip', 16)}</span>
    <span class="inp" style="width:104px;height:30px;font-size:12px;justify-content:space-between"><b style="color:var(--text)">标准模式</b>${IC('down', 12)}</span>
    <span class="rowx sm" style="gap:6px"><i style="width:14px;height:14px;border-radius:3px;border:1px solid rgba(38,50,67,.3);display:inline-block"></i>自动协作</span>
    <span class="sp" style="flex:1"></span>
    <span class="rowx sm" style="gap:6px;color:var(--text2)"><i style="width:7px;height:7px;border-radius:4px;background:var(--ok);display:inline-block"></i>待命</span>
    <span data-el="send" style="width:34px;height:34px;border-radius:8px;background:var(--brand);color:#fff;display:flex;align-items:center;justify-content:center">${IC('send', 16)}</span>
  </div>
</div>`;

const P_AGENT_WELCOME = () => `<div style="position:absolute;inset:0;display:flex">
  ${agentSide(0)}
  <div style="flex:1;display:flex;flex-direction:column;min-width:0;padding:22px 28px 76px">
    <div style="flex:1;min-height:0;display:flex;flex-direction:column;align-items:center">
      <div style="width:100%;max-width:760px">
        <div class="rowx" style="gap:14px" data-a="up">
          <span style="width:48px;height:48px;border-radius:14px;background:var(--brand);display:flex;align-items:center;justify-content:center;flex:none">${LOGO(30, 'white')}</span>
          <div><div style="font-size:22px;font-weight:700">Concerto Agent</div><div class="mute" style="margin-top:2px">查待办、了解活动进展，或准备下一项工作。</div></div>
        </div>
        <div class="card" style="margin-top:18px;padding:16px 18px" data-a="up" data-d="0.08" data-el="board">
          <div class="rowx"><div class="h3">任务模板</div><span class="sp" style="flex:1"></span><span class="sm mute">点击填入输入框，发送前可编辑</span></div>
          <div class="rowx" style="gap:8px;margin-top:12px">${['业务查询', '草稿与预览', '资料与文档', '组织工作包'].map((t, i) => `<span class="btn sm" style="${i === 0 ? 'border-color:var(--brand);color:var(--brand);background:var(--brand-soft)' : ''}">${IC(['search', 'edit', 'book', 'apt'][i], 13)}${t}</span>`).join('')}</div>
          <div style="display:flex;flex-wrap:wrap;gap:10px;margin-top:12px">
            ${[['查看我的待办', '待处理任务、审批等工作台事项'], ['查看近期活动', '未来两周的活动安排和当前状态'], ['核对活动任务进度', '查看负责人、截止时间和未完成项'], ['查看未读通知', '未读总数和最新未读消息'], ['起草活动策划书', '用活动信息整理议程、分工与准备事项'], ['预排活动值班', '按无课表匹配人员，列出缺员班次']].map(([t, s], i) => `<div data-el="tpl${i}" style="width:calc(50% - 5px);padding:12px 14px;border:1px solid var(--line);border-radius:8px;display:flex;align-items:center;gap:10px;background:var(--canvas)"><span style="flex:1"><div style="font-weight:600">${t}</div><div class="sm mute" style="margin-top:2px">${s}</div></span><span style="color:var(--text3)">${IC('edit', 15)}</span></div>`).join('')}
          </div>
        </div>
        <div class="card" data-el="teamcard" style="margin-top:18px;padding:16px 18px;display:none">
          <div class="rowx" style="gap:8px"><span style="color:var(--brand)">${IC('team', 16)}</span><span class="h3">协作进展</span>${chip('执行中', '')}<span class="sp" style="flex:1"></span><span class="sm mute">6 位专家 · 正在分工</span></div>
          <div style="display:flex;flex-wrap:wrap;gap:10px;margin-top:12px">
            ${TEAM.map((t, i) => `<div class="tm" style="width:calc(50% - 5px);padding:12px 14px;border:1px solid var(--line);border-radius:8px;display:flex;align-items:center;gap:10px"><span style="width:30px;height:30px;border-radius:8px;background:var(--ast-bg);color:var(--ast);display:flex;align-items:center;justify-content:center;flex:none">${IC(t[3], 15)}</span><span style="flex:1;min-width:0"><div style="font-weight:600">${t[0]}</div><div class="sm mute" style="white-space:nowrap;overflow:hidden;text-overflow:ellipsis">${t[1]}</div></span><span class="tmdot" style="width:8px;height:8px;border-radius:4px;background:var(--brand);flex:none"></span></div>`).join('')}
          </div>
          <div class="sm mute" style="margin-top:12px">已读取活动资料、成员名单与无课表；写操作将在确认后执行。</div>
        </div>
        <div style="margin-top:16px" data-a="up" data-d="0.16" data-el="recents">
          <div class="h3" style="margin-bottom:8px">最近任务</div>
          ${[['第四十期培训班排班', '已完成'], ['核对培训班名单', '已完成']].map(([t, s]) => `<div class="rowx" style="padding:10px 14px;border-radius:8px;background:var(--canvas);box-shadow:var(--sh1);margin-top:8px"><span style="font-weight:600;flex:1">${t}</span><span style="color:var(--ok)">${IC('check', 14, 2.4)}</span><span class="sm mute">${s}</span><span style="color:var(--text3)">${IC('right', 14)}</span></div>`).join('')}
        </div>
      </div>
    </div>
    <div style="width:100%;max-width:760px;margin:14px auto 0">${composer()}</div>
  </div>
</div>`;

const TEAM = [
  ['检索专家', '检索活动资料与制度出处', 'ok', 'search'],
  ['策划专家', '拆解任务计划与依赖', 'ok', 'apt'],
  ['写作专家', '起草策划与报道初稿', 'ok', 'edit'],
  ['排班专家', '按无课表匹配班次人员', 'ok', 'clock'],
  ['事务专家', '核对名单、通知与待办', 'ok', 'team'],
  ['审查专家', '复核结果与权限边界', 'ok', 'shield'],
];
const P_AGENT_PLAN = () => `<div style="position:absolute;inset:0;display:flex">
  ${agentSide(0)}
  <div style="flex:1;display:flex;flex-direction:column;min-width:0;border-right:1px solid var(--line)">
    <div style="flex:1;min-height:0;padding:20px 24px;display:flex;flex-direction:column;gap:14px;overflow:hidden">
      <div style="display:flex;justify-content:flex-end"><div style="max-width:420px;background:var(--brand);color:#fff;border-radius:12px 12px 2px 12px;padding:10px 14px;font-size:13px;line-height:1.6">为十月主题党日活动生成任务计划，并分配给组织部、文秘部和宣传部。</div></div>
      <div style="display:flex;gap:12px">
        <span style="width:34px;height:34px;border-radius:10px;background:var(--brand);display:flex;align-items:center;justify-content:center;flex:none">${LOGO(22, 'white')}</span>
        <div style="flex:1;min-width:0">
          <div class="rowx" style="gap:8px"><span style="font-weight:600">Concerto Agent</span><span class="sm mute">已完成 6/6 项任务</span></div>
          <div style="margin-top:4px;line-height:1.7">已根据活动方案生成 12 项任务，并按部门分组。写入前请确认以下变更：</div>
          <div class="card" style="margin-top:12px;border:1px solid rgba(193,123,32,.35);background:var(--doc-bg);box-shadow:none;padding:14px 16px" data-el="preview">
            <div class="rowx"><span style="color:var(--doc)" data-el="pvicon">${IC('exp', 16)}</span><span style="font-weight:600" data-el="pvtitle">执行计划预览</span><span class="sp" style="flex:1"></span><span class="sm" style="color:var(--doc)" data-el="pvsub">先预览，再确认执行</span></div>
            <div style="display:flex;gap:10px;margin-top:12px">
              <div style="flex:1;background:#fff;border-radius:8px;padding:10px 12px"><div class="sm mute">将跳过</div><div style="font-size:20px;font-weight:700;color:var(--warn)">2</div><div class="sm mute">已有同名任务</div></div>
              <div style="flex:1;background:#fff;border-radius:8px;padding:10px 12px"><div class="sm mute">将执行</div><div style="font-size:20px;font-weight:700;color:var(--ok)">12</div><div class="sm mute">新增任务与分工</div></div>
            </div>
            <div style="margin-top:10px;background:#fff;border-radius:8px;padding:4px 12px">
              ${[['创建任务', '确认活动目标与分工', '林同学'], ['创建任务', '核对参会名单', '陈同学'], ['创建任务', '预热推文发布', '林同学'], ['跳过', '现场会务准备（已存在）', '周同学']].map((r, i) => `<div class="rowx" style="padding:8px 0;${i ? 'border-top:1px solid var(--line)' : ''}"><span style="width:56px;font-size:12px;color:${r[0] === '跳过' ? 'var(--warn)' : 'var(--ok)'}">${r[0]}</span><span style="flex:1">${r[1]}</span><span class="sm mute">${r[2]}</span></div>`).join('')}
            </div>
            <div class="rowx" style="margin-top:12px;gap:8px"><span class="sp" style="flex:1"></span><span class="lk">查看全文</span>${btn('取消')}${btn('确认执行', { pri: 1, id: 'confirm' })}</div>
          </div>
          <div class="rowx sm mute" style="margin-top:12px;gap:8px"><span style="color:var(--brand)">${IC('team', 15)}</span><span>6 位专家协作完成 · 检索资料、拆解任务、核对名单</span><span class="sp" style="flex:1"></span><span>已完成 6/6 项任务</span></div>
        </div>
      </div>
    </div>
    <div style="padding:0 24px 76px">${composer({ text: '补充要求：把「核对参会名单」的截止时间提前到 10 月 13 日。' })}</div>
  </div>
  <div style="width:400px;flex:none;display:flex;flex-direction:column;background:var(--canvas)">
    <div class="rowx" style="padding:12px 16px;gap:18px;border-bottom:1px solid var(--line)"><span class="sm mute">工作台</span><span style="font-weight:600;border-bottom:2px solid var(--brand);padding-bottom:10px;margin-bottom:-12px">任务计划</span></div>
    <div style="padding:14px 16px;flex:1;min-height:0;overflow:hidden">
      <div class="rowx sm mute"><span>正在准备 · 已完成 12 / 12</span><span class="sp" style="flex:1"></span><span>100%</span></div>
      <div style="margin-top:6px">${bar(100)}</div>
      <div style="font-size:18px;font-weight:700;margin-top:16px">任务计划草稿</div>
      <div class="sm mute" style="margin-top:2px">10月12日 周一 16:40 · 12 项 · 1 个里程碑</div>
      ${[['党建办公室', [['确认活动目标与分工', '林同学', '10-03'], ['策划初稿编写', '林同学', '10-08'], ['策划定稿确认', '林同学', '10-11']]], ['组织部', [['场地与设备确认', '周同学', '10-10'], ['核对参会名单', '陈同学', '10-13'], ['现场会务准备', '周同学', '10-13']]], ['宣传部', [['预热推文发布', '林同学', '10-12']]]].map(([g, ts], gi) => `<div style="margin-top:14px"><div class="rowx"><span style="font-weight:600">${g}</span><span class="sp" style="flex:1"></span><span class="sm mute">${ts.length} 项</span></div>
        ${ts.map((t, i) => `<div class="rowx" style="gap:10px;padding:9px 0;border-bottom:1px solid var(--line)" data-a="right" data-d="${0.3 + gi * 0.12 + i * 0.06}"><span style="width:16px;height:16px;border-radius:4px;border:1px solid rgba(38,50,67,.3);flex:none"></span><span style="flex:1">${t[0]}</span><span class="sm mute">${t[1]}</span><span class="sm mute" style="width:38px;text-align:right">${t[2]}</span></div>`).join('')}
      </div>`).join('')}
      <div class="rowx" style="gap:10px;margin-top:14px;padding:10px 12px;border-radius:8px;background:var(--act-bg)"><span style="color:var(--brand)">${IC('flag', 15)}</span><span style="font-weight:600">里程碑 · 活动开始</span><span class="sp" style="flex:1"></span><span class="sm">10月14日 19:00</span></div>
    </div>
  </div>
</div>`;

const P_AGENT_DONE = () => `<div style="position:absolute;inset:0;display:flex">
  ${agentSide(0)}
  <div style="flex:1;display:flex;flex-direction:column;min-width:0">
    <div style="flex:1;min-height:0;padding:20px 24px;display:flex;flex-direction:column;gap:14px;overflow:hidden">
      <div style="display:flex;justify-content:flex-end"><div style="max-width:420px;background:var(--brand);color:#fff;border-radius:12px 12px 2px 12px;padding:10px 14px;font-size:13px;line-height:1.6">为十月主题党日活动生成任务计划，并分配给组织部、文秘部和宣传部。</div></div>
      <div style="display:flex;gap:12px">
        <span style="width:34px;height:34px;border-radius:10px;background:var(--brand);display:flex;align-items:center;justify-content:center;flex:none">${LOGO(22, 'white')}</span>
        <div style="flex:1;min-width:0">
          <div class="rowx" style="gap:8px"><span style="font-weight:600">Concerto Agent</span>${chip('已完成', 'ok')}<span class="sm mute">10-12 16:41</span></div>
          <div class="card" style="margin-top:10px;border:1px solid rgba(123,200,159,.35);background:var(--ok-bg);box-shadow:none;padding:14px 16px" data-el="receipt">
            <div class="rowx"><span style="color:var(--ok)">${IC('check', 18, 2.4)}</span><span style="font-weight:600;color:var(--ok)">已执行 12 项变更</span><span class="sp" style="flex:1"></span><span class="sm" style="color:var(--ok)">全部成功</span></div>
            <div class="sm" style="margin-top:8px;color:var(--text2);line-height:1.8">任务计划已写入十月主题党日活动 · 3 个部门 · 12 项任务 · 1 个里程碑</div>
            <div style="display:flex;gap:10px;margin-top:12px">${btn('查看任务计划', { pri: 1, id: 'viewplan' })}${btn('查看变更记录')}</div>
          </div>
          <div style="display:flex;gap:12px;margin-top:12px">
            <div class="card" style="flex:1;box-shadow:none;border:1px solid var(--line);padding:12px 14px"><div class="h3">未执行与待补事项</div>
              ${[['跳过 2 项', '已存在同名任务，未重复创建'], ['待补 1 项', '宣传物料尺寸待确认']].map(([t, s]) => `<div style="margin-top:10px"><div style="font-weight:600">${t}</div><div class="sm mute">${s}</div></div>`).join('')}</div>
            <div class="card" style="flex:1;box-shadow:none;border:1px solid var(--line);padding:12px 14px"><div class="h3">变更记录</div>
              ${[['创建任务 12 项', '16:41'], ['跳过 2 项', '16:41'], ['写入里程碑 1 项', '16:41']].map(([t, s]) => `<div class="rowx" style="margin-top:10px"><span style="flex:1">${t}</span><span class="sm mute">${s}</span></div>`).join('')}</div>
          </div>
          <div class="sm mute" style="margin-top:12px">所有写操作均已记录，可在活动详情的变更记录中追溯。</div>
        </div>
      </div>
    </div>
    <div style="padding:0 24px 76px">${composer()}</div>
  </div>
</div>`;

/* ============ 移动端 ============ */
const PHONE_1 = () => `<div class="ph">
  <div style="height:44px;flex:none;display:flex;align-items:center;justify-content:space-between;padding:0 22px;font-size:12px;font-weight:600"><span>9:41</span><span class="rowx" style="gap:5px"><i style="width:16px;height:10px;border:1px solid #263243;border-radius:3px;display:inline-block"></i></span></div>
  <div style="padding:6px 18px 0;display:flex;align-items:center;gap:10px">${LOGO(26)}<div style="line-height:1.2"><div style="font-weight:700">Concerto · 协奏</div><div style="font-size:11px;color:var(--text3)">党建办公室</div></div><span class="sp" style="flex:1"></span>${avatar('林', 30)}</div>
  <div style="padding:14px 16px 0;flex:1;display:flex;flex-direction:column;gap:12px;overflow:hidden">
    <div style="background:var(--brand);border-radius:14px;padding:16px;color:#fff"><div style="font-size:12px;opacity:.85">10月14日 周三</div><div style="font-size:22px;font-weight:700;margin-top:2px">4 项安排</div><div style="font-size:12px;opacity:.9;margin-top:6px">第四十期培训班 · 学术报告厅</div></div>
    <div style="display:flex;gap:10px">${[['活动', '3'], ['执行中', '2'], ['排班', '1'], ['待办', '1']].map(([t, n]) => `<div style="flex:1;background:var(--canvas);border-radius:12px;padding:10px 12px;box-shadow:var(--sh1)"><div style="font-size:11px;color:var(--text3)">${t}</div><div style="font-size:18px;font-weight:700">${n}</div></div>`).join('')}</div>
    <div style="background:var(--canvas);border-radius:14px;padding:14px;box-shadow:var(--sh1)"><div style="font-weight:600">今日安排</div>
      ${[['活动', '第四十期培训班', '14:00 · 学术报告厅'], ['活动', '十月主题党日', '19:00 · 党员活动室'], ['排班', '办公室值班', '09:00 · 陈同学']].map(([k, t, s], i) => `<div class="rowx" style="gap:10px;padding:10px 0;${i ? 'border-top:1px solid var(--line)' : ''}"><i style="width:3px;height:28px;border-radius:2px;background:var(--${k === '活动' ? 'act' : 'sch'});display:inline-block"></i><span style="flex:1"><div style="font-weight:600">${t}</div><div style="font-size:11px;color:var(--text3)">${s}</div></span><span style="color:var(--text3)">${IC('right', 13)}</span></div>`).join('')}
    </div>
    <div style="background:var(--canvas);border-radius:14px;padding:12px 14px;box-shadow:var(--sh1)"><div class="rowx"><span style="font-weight:600">待处理</span><span class="sp" style="flex:1"></span>${chip('1 项', 'warn')}</div>
      <div class="rowx" style="gap:10px;margin-top:8px"><span style="width:34px;height:34px;border-radius:10px;background:var(--warn-bg);color:var(--warn);display:flex;align-items:center;justify-content:center;flex:none">${IC('exp', 16)}</span><span style="flex:1"><div style="font-weight:600">核对培训班名单</div><div style="font-size:11px;color:var(--text3)">陈同学 · 截止 10-14</div></span><span style="color:var(--text3)">${IC('right', 13)}</span></div>
    </div>
    <div style="background:var(--canvas);border-radius:14px;padding:12px 14px;box-shadow:var(--sh1)"><div class="rowx"><span style="font-weight:600">通知公告</span><span class="sp" style="flex:1"></span><span style="font-size:11px;color:var(--brand)">全部</span></div>
      <div class="rowx" style="gap:10px;margin-top:8px"><span style="width:34px;height:34px;border-radius:10px;background:var(--info-bg);color:var(--info);display:flex;align-items:center;justify-content:center;flex:none">${IC('bell', 16)}</span><span style="flex:1"><div style="font-weight:600">策划书待审核</div><div style="font-size:11px;color:var(--text3)">您被选为审核人 · 10-28 09:00</div></span></div>
    </div>
  </div>
  <div style="height:58px;flex:none;border-top:1px solid var(--line);background:var(--canvas);display:flex;align-items:center;justify-content:space-around">${[['grid', '工作台', 1], ['cal', '活动'], ['robot', 'Concerto'], ['user', '我的']].map(([i, t, on]) => `<div style="text-align:center;color:${on ? 'var(--brand)' : 'var(--text3)'}">${IC(i, 19)}<div style="font-size:10px;margin-top:2px">${t}</div></div>`).join('')}</div>
</div>`;
const PHONE_2 = () => `<div class="ph">
  <div style="height:44px;flex:none;display:flex;align-items:center;justify-content:space-between;padding:0 22px;font-size:12px;font-weight:600"><span>9:41</span><span class="rowx" style="gap:5px"><i style="width:16px;height:10px;border:1px solid #263243;border-radius:3px;display:inline-block"></i></span></div>
  <div style="padding:6px 18px 0"><div style="font-size:12px;color:var(--brand)">‹ 返回活动列表</div><div style="font-size:20px;font-weight:700;margin-top:6px">十月主题党日活动</div>
    <div class="rowx" style="gap:8px;margin-top:6px">${chip('策划审核', 'warn')}<span style="font-size:11px;color:var(--text3)">10-14 19:00 · 党员活动室</span></div></div>
  <div style="padding:12px 16px 0;flex:1;display:flex;flex-direction:column;gap:12px;overflow:hidden">
    <div style="background:var(--canvas);border-radius:14px;padding:12px 14px;box-shadow:var(--sh1);display:flex;align-items:center;justify-content:space-between">${[['已下达', 1], ['排期中', 1], ['策划审核', 0], ['执行中', 0], ['已完成', 0]].map(([t, d], i) => `<div style="text-align:center"><span style="width:22px;height:22px;border-radius:11px;display:inline-flex;align-items:center;justify-content:center;font-size:11px;${d ? 'background:var(--ok-bg);color:var(--ok)' : i === 2 ? 'background:var(--brand);color:#fff' : 'border:1px solid rgba(38,50,67,.2);color:var(--text3)'}">${d ? IC('check', 12, 2.4) : i + 1}</span><div style="font-size:10px;color:var(--text3);margin-top:3px">${t}</div></div>`).join('')}</div>
    <div style="display:flex;gap:16px;border-bottom:1px solid var(--line)"><span style="font-size:13px;color:var(--brand);font-weight:600;padding-bottom:8px;border-bottom:2px solid var(--brand)">任务计划</span><span style="font-size:13px;color:var(--text2);padding-bottom:8px">材料</span><span style="font-size:13px;color:var(--text2);padding-bottom:8px">签到</span><span style="font-size:13px;color:var(--text2);padding-bottom:8px">评分</span></div>
    <div style="background:var(--canvas);border-radius:14px;padding:14px;box-shadow:var(--sh1)"><div class="rowx"><span style="font-weight:600">3 / 12 项完成</span><span class="sp" style="flex:1"></span><span style="font-size:12px;color:var(--text3)">25%</span></div><div style="margin-top:8px">${bar(25)}</div>
      ${[['确认活动目标与分工', '林同学', 1], ['策划初稿编写', '林同学', 1], ['场地与设备确认', '周同学', 0], ['核对参会名单', '陈同学', 0]].map(([t, u, d], i) => `<div class="rowx" style="gap:10px;padding:10px 0;${i ? 'border-top:1px solid var(--line)' : ''};margin-top:${i ? 0 : 8}px"><span style="width:18px;height:18px;border-radius:5px;display:inline-flex;align-items:center;justify-content:center;${d ? 'background:var(--ok);color:#fff' : 'border:1px solid rgba(38,50,67,.3)'}">${d ? IC('check', 12, 3) : ''}</span><span style="flex:1;${d ? 'color:var(--text3);text-decoration:line-through' : 'font-weight:600'}">${t}</span><span style="font-size:11px;color:var(--text3)">${u}</span></div>`).join('')}
    </div>
    <div style="background:var(--canvas);border-radius:14px;padding:12px 14px;box-shadow:var(--sh1)"><div class="rowx"><span style="font-weight:600">材料</span><span class="sp" style="flex:1"></span><span style="font-size:11px;color:var(--text3)">3 份</span></div>
      ${[['策划书', '十月主题党日策划书 v3.docx'], ['议程', '十月主题党日议程.docx'], ['名单', '培训班签到名单.xlsx']].map(([k, t], i) => `<div class="rowx" style="gap:10px;padding:8px 0;${i ? 'border-top:1px solid var(--line)' : ''}"><span style="font-size:11px;color:var(--text3);width:42px;white-space:nowrap">${k}</span><span style="flex:1;font-size:12px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">${t}</span><span style="color:var(--text3)">${IC('right', 13)}</span></div>`).join('')}
    </div>
    <div class="rowx" style="gap:10px"><span class="btn pri" style="flex:1;justify-content:center;height:40px;border-radius:12px">${IC('qr', 15)}现场签到</span><span class="btn" style="flex:1;justify-content:center;height:40px;border-radius:12px">${IC('dl', 15)}导出名单</span></div>
  </div>
  <div style="height:58px;flex:none;border-top:1px solid var(--line);background:var(--canvas);display:flex;align-items:center;justify-content:space-around">${[['grid', '工作台'], ['cal', '活动', 1], ['robot', 'Concerto'], ['user', '我的']].map(([i, t, on]) => `<div style="text-align:center;color:${on ? 'var(--brand)' : 'var(--text3)'}">${IC(i, 19)}<div style="font-size:10px;margin-top:2px">${t}</div></div>`).join('')}</div>
</div>`;
const PHONES = () => `<div class="film phones">
  <div class="phwrap" data-a="rise" data-d="0.05">${PHONE_1()}</div>
  <div class="phmid" data-a="fade" data-d="0.3">
    <div class="k">移动端</div>
    <div class="t">随时随地，<br>把组织工作<br>带在身上。</div>
    <div class="s">扫码签到 · 待办提醒 · 活动详情 · 任务进度</div>
    <div class="rowx" style="gap:10px;margin-top:26px">${chip('响应式布局', 'mute', { nodot: 1 })}${chip('同一套权限', 'mute', { nodot: 1 })}${chip('数据实时同步', 'mute', { nodot: 1 })}</div>
  </div>
  <div class="phwrap" data-a="rise" data-d="0.18">${PHONE_2()}</div>
</div>`;

/* ============ 影片卡 ============ */
const HERO = () => `<div class="film hero">
  <div class="heroLogo" data-a="pop">${LOGO(220)}</div>
  <div class="heroName" data-a="up" data-d="0.15"><span class="cn9">协奏</span><span class="en">Concerto</span></div>
  <div class="heroTag" data-a="up" data-d="0.3">众智协奏，事事闭环。</div>
  <div class="heroSub" data-a="fade" data-d="0.45">高校学生组织智能工作台</div>
</div>`;

/* 痛点卡背景：散落各处的消息与文件 */
const PAIN_FRAGS = [
  ['党建办工作群', '99+', 'chat', 6, 10, -5],
  ['名单.xlsx', 'v3', 'doc', 68, 7, 4],
  ['排班表.xlsx', 'v7', 'doc', 34, 20, 3],
  ['会议纪要.docx', '', 'doc', 84, 25, -4],
  ['谁来签到？', '', 'chat', 5, 80, 4],
  ['材料在哪？', '', 'chat', 29, 87, -3],
  ['活动照片.zip', '', 'doc', 61, 84, 5],
  ['通知还没发', '', 'chat', 85, 75, -4],
];
const PAIN = () => `<div class="film pain">
  <div class="frags">${PAIN_FRAGS.map(([t, b, k, x, y, r], i) => `<div class="frag ${k}" style="left:${x}%;top:${y}%;--r:${r}deg" data-i="${i}">${IC(k === 'chat' ? 'chat' : 'doc', 26)}<span>${t}</span>${b ? `<b>${b}</b>` : ''}</div>`).join('')}</div>
  <div class="painline" data-a="up">一个学期的组织工作，</div>
  <div class="painline" data-a="up" data-d="0.35">不该散落在十几个群里。</div>
  <div class="painrow" data-a="fade" data-d="0.8">
    ${[['活动', 'cal'], ['排班', 'clock'], ['材料', 'folder'], ['通知', 'bell'], ['成员', 'team'], ['权限', 'shield']].map(([t, i]) => `<span class="painchip">${IC(i, 26)}${t}</span>`).join('')}
  </div>
</div>`;

const MV = (roman, title, sub, chips = [], num = '01') => `<div class="film mvc">
  <div class="mvnum" data-a="fade">${num}</div>
  <div class="k" data-a="fade">${roman}</div>
  <div class="n" data-a="up" data-d="0.08">${title}</div>
  <div class="rule" data-a="grow" data-d="0.25"></div>
  <div class="s" data-a="up" data-d="0.3">${sub}</div>
  <div class="mvchips">${chips.map((c, i) => `<span data-a="pop" data-d="${0.45 + i * 0.06}">${c}</span>`).join('')}</div>
</div>`;

const EXPERTS = () => `<div class="film xps">
  <div class="xpsHead" data-a="up"><div class="k">Concerto Agent</div><div class="t">六位专家，<span class="hl">一位协调者。</span></div><div class="s">按任务需要自动组队，分工可见、过程可查、结果可审。</div></div>
  <div class="xpsGrid">
    ${[['检索专家', '检索资料与制度出处', 'search'], ['策划专家', '拆解任务与依赖', 'apt'], ['写作专家', '起草策划与报道', 'edit'], ['排班专家', '按无课表匹配人员', 'clock'], ['事务专家', '核对名单与待办', 'team'], ['审查专家', '复核结果与权限边界', 'shield']].map(([t, s, i], k) => `<div class="xp" data-a="pop" data-d="${0.15 + k * 0.07}"><span class="xpi">${IC(i, 26)}</span><div><div class="xpt">${t}</div><div class="xps2">${s}</div></div><span class="xpn">0${k + 1}</span></div>`).join('')}
  </div>
  <div class="xpsFoot" data-a="fade" data-d="0.7"><span class="xpco">${LOGO(30, 'white')}<span>协调助手 · 拆解任务、派发专家、汇总结论</span></span><span class="sp" style="flex:1"></span><span class="xpnum"><b>6</b> 位专家</span></div>
</div>`;

const TECH = () => `<div class="film tech">
  <div class="k" data-a="fade">技术底座</div>
  <div class="t" data-a="up" data-d="0.08">为真实业务而建的技术栈</div>
  <div class="tg">
    ${[['前端', ['React 18', 'TypeScript', 'Vite', 'Ant Design', 'Zustand']], ['后端', ['Spring Boot 4', 'Java 21', 'PostgreSQL', 'Flyway', 'gRPC']], ['智能', ['多 Agent 协作', '工具调用', '变更预览', '权限边界', 'Python · FastAPI']], ['工程', ['Docker', 'Nginx', 'GitHub Actions', 'Playwright']]].map(([g, list], k) => `<div class="tcard" data-a="up" data-d="${0.12 + k * 0.08}"><div class="tgl">${g}</div><div class="tgl2">${list.map(x => `<span>${x}</span>`).join('')}</div></div>`).join('')}
  </div>
  <div class="ts" data-a="fade" data-d="0.5">30 个功能入口 · 6 位专家 Agent · 细粒度权限码 · 全流程留痕</div>
</div>`;

const CLOSING = () => `<div class="film closing">
  <div class="cl1" data-a="up">为高校学生组织而建</div>
  <div class="cl2" data-a="up" data-d="0.25">众智协奏，<span class="hl">事事闭环。</span></div>
  <div class="cl3" data-a="fade" data-d="0.55">活动 · 排班 · 考勤 · 党务 · 成员 · 档案 · 知识库 · 权限 · Concerto Agent</div>
</div>`;

const GITHUB = () => `<div class="film gh">
  <div class="ghLogo" data-a="pop">${LOGO(120)}</div>
  <div class="ghName" data-a="up" data-d="0.12"><span class="cn9">协奏</span> Concerto</div>
  <div class="ghDesc" data-a="up" data-d="0.24">通用学生组织智能工作台</div>
  <div class="ghBox" data-a="up" data-d="0.4">
    <span class="ghi">${IC('link', 30)}</span><span class="ght">github.com/RanranCoder/Concerto</span><span class="ghb">开源仓库</span>
  </div>
  <div class="ghFoot" data-a="fade" data-d="0.6">RanranCoder / Concerto</div>
</div>`;
