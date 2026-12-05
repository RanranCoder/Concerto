/* 协奏篇 III · 页面重建（续） */

/* ============ 无课表制作 ============ */
const P_COURSE = () => `<div class="pg">${rtTabs('/routine/course-schedule')}
  <div class="pt"><div><h1>无课表制作</h1><p>维护个人课表，查找共同空闲，或批量制作部门无课表。</p></div></div>
  <div class="card" style="flex:1;display:flex;flex-direction:column;min-height:0">
    <div style="padding:8px 18px 0">${tabs([['我的课表', null], ['共同空闲分析', null], ['批量导入', null, 1]])}</div>
    <div style="display:flex;gap:14px;flex:1;min-height:0;padding:14px 18px 18px">
      <div style="flex:1;display:flex;flex-direction:column;gap:12px;min-width:0">
        <div class="card" style="border:1px solid var(--line);box-shadow:none;padding:14px 16px">
          <div class="rowx" style="gap:10px" data-el="steps">${[['选择部门与文件', 1], ['核对生成结果', 2], ['用于排班', 3]].map(([t, n], i) => `<div class="step ${n === 1 ? 'on' : ''}" data-el="st${n}"><span class="dot">${n}</span>${t}</div>${i < 2 ? '<span class="ln"></span>' : ''}`).join('')}</div>
          <div class="rowx" style="gap:16px;margin-top:14px">
            <div><div class="sm mute">目标部门</div><span class="inp" style="width:150px;margin-top:6px;justify-content:space-between"><b style="color:var(--text)">文秘部</b>${IC('down', 13)}</span></div>
            <div><div class="sm mute">学期</div><span class="inp" style="width:150px;margin-top:6px;justify-content:space-between"><b style="color:var(--text)">2026-2027-1</b>${IC('down', 13)}</span></div>
            <div class="sm mute" style="margin-top:22px">按文件名或表内姓名识别成员</div>
          </div>
          <div data-el="drop" style="margin-top:16px;border:1px dashed rgba(38,50,67,.28);border-radius:10px;background:var(--soft);padding:26px;display:flex;flex-direction:column;align-items:center;gap:8px">
            <span style="color:var(--brand)">${IC('upload', 26, 1.5)}</span>
            <div style="font-size:15px;font-weight:600">批量导入成员课表</div>
            <div class="sm mute">点击选择或拖入文件，支持 .xls、.xlsx，可一次选择多个文件</div>
            ${btn('选择课表文件', { ic: 'upload', id: 'pick' })}
            <div class="sm" style="color:var(--ok);margin-top:4px" data-el="picked">已选择 3 份课表 · 组织部 12 人</div>
          </div>
          <div class="rowx" style="margin-top:14px"><span class="sm mute">已选择 <b style="color:var(--text)">3</b> 份课表</span><span class="sp" style="flex:1"></span>${btn('生成无课表', { pri: 1, id: 'genfree' })}</div>
          <div class="banner ok" style="margin-top:12px;opacity:0" data-el="genresult">${IC('check', 15, 2.4)}<span>生成完成 · 组织部 12 人 · 2026-2027-1 无课表已更新</span><span class="sp"></span><span class="lk" style="color:inherit">查看无课表</span></div>
        </div>
      </div>
      <div class="card pad" style="width:300px;flex:none">
        <div class="h2">导入前检查</div>
        ${[['文件包含姓名与课程信息', '无法识别姓名时，修改文件名后重传'], ['周次、单双周与分段课程', '结果显示每位成员的无课周次'], ['相同部门和学期重新生成', '覆盖最新无课表，请先核对目标部门']].map(([t, s]) => `<div style="padding:12px 0;border-bottom:1px solid var(--line)"><div style="font-weight:600">${t}</div><div class="sm mute" style="margin-top:2px">${s}</div></div>`).join('')}
        <div class="sm mute" style="margin-top:12px;padding:10px;border-radius:8px;background:var(--soft)">成功文件会生成最新结果；失败文件需要修正后重新导入。</div>
      </div>
    </div>
  </div>
</div>`;

/* ============ 无课表 ============ */
const FREE_CELL = [['林同学', '1-20'], ['陈同学', '1-19 单'], ['周同学', '2-20 双']];
const P_FREE = () => `<div class="pg">${rtTabs('/routine/free-schedules')}
  <div class="pt"><div><h1>无课表</h1><p>查看部门本学期最新无课结果，按周次核对可参与人员。</p></div><span class="sp"></span>${btn('重新制作无课表', { id: 'redo' })}</div>
  <div class="card" style="flex:1;display:flex;flex-direction:column;min-height:0">
    <div class="rowx" style="padding:12px 18px;gap:12px">
      <div><div class="sm mute">部门</div><span class="inp" style="width:150px;margin-top:6px;justify-content:space-between"><b style="color:var(--text)">组织部</b>${IC('down', 13)}</span></div>
      <div><div class="sm mute">学期</div><span class="inp" style="width:150px;margin-top:6px;justify-content:space-between"><b style="color:var(--text)">2026-2027-1</b>${IC('down', 13)}</span></div>
      <div><div class="sm mute">查看周次</div><span class="inp" style="width:150px;margin-top:6px;justify-content:space-between"><b style="color:var(--text3)">全部周次</b>${IC('down', 13)}</span></div>
      <span class="sp" style="flex:1"></span><span style="margin-top:20px" class="rowx">${btn('刷新', { ic: 'refresh' })}${btn('导出当前结果', { ic: 'dl' })}${btn('用于活动排班', { pri: 1, id: 'usefree' })}</span>
    </div>
    <div style="padding:0 18px 12px"><div class="rowx"><div><div class="h2">组织部无课表</div><div class="sm mute">2026-2027-1 / 姓名后显示无课周次</div></div><span class="sp" style="flex:1"></span>${chip('最新结果', 'ok')}</div>
      <div class="rowx sm mute" style="margin-top:8px"><span>最近生成：2026-10-12 18:30</span><span class="sp" style="flex:1"></span><span>单 = 单数周 / 双 = 双数周</span></div></div>
    <div style="flex:1;min-height:0;margin:0 18px 14px;border:1px solid var(--line);border-radius:8px;overflow:hidden">
      <table class="tbl" style="table-layout:fixed"><colgroup><col style="width:110px">${'<col>'.repeat(5)}</colgroup>
        <thead><tr><th>节次 / 时间</th>${['周一', '周二', '周三', '周四', '周五'].map(d => `<th>${d}</th>`).join('')}</tr></thead>
        <tbody>${[['第1-2节', '上午'], ['第3-4节', '上午'], ['第5-6节', '下午'], ['第7-8节', '下午']].map(([t, p], r) => `<tr><td><div style="font-weight:600">${t}</div><div class="t2">${p}</div></td>
          ${[0, 1, 2, 3, 4].map(c => `<td style="padding:10px 14px;${r === 2 && c === 3 ? 'background:var(--ok-bg)' : ''}" data-el="cell${r}${c}">${FREE_CELL.map(([n, w]) => `<div class="rowx" style="gap:6px"><span style="font-weight:600">${n}</span><span class="t2">${w}</span></div>`).join('')}</div></td>`).join('')}</tr>`).join('')}
        </tbody></table>
    </div>
    <div class="rowx sm mute" style="padding:0 18px 12px"><span>节次 × 周一至周五 / 只读结果</span><span class="sp" style="flex:1"></span><span>同部门、同学期只保留最新一份</span></div>
  </div>
</div>`;

/* ============ 考勤中心 ============ */
const ATT_ROWS = [
  ['林同学', '20240001', '第四十期入党积极分子培训班', '2026-10-13 14:00—15:40', ['正常', 'ok'], '14:05', '1 次签到', '自动判定'],
  ['陈同学', '20240002', '第四十期入党积极分子培训班', '2026-10-13 14:00—15:40', ['迟到', 'warn'], '14:05', '1 次签到', '自动判定'],
  ['周同学', '20240003', '第四十期入党积极分子培训班', '2026-10-13 14:00—15:40', ['缺勤', 'danger'], '—', '0 次签到', '自动判定'],
  ['王同学', '20240004', '第四十期入党积极分子培训班', '2026-10-13 14:00—15:40', ['请假', ''], '—', '0 次签到', '人工修正'],
  ['李同学', '20240005', '第四十期入党积极分子培训班', '2026-10-13 14:00—15:40', ['补签', ''], '14:05', '1 次签到', '人工修正'],
  ['刘同学', '20240006', '第四十期入党积极分子培训班', '2026-10-13 14:00—15:40', ['早退', 'warn'], '—', '0 次签到', '人工修正'],
  ['林同学', '20240001', '十月主题党日', '2026-10-14 14:00—15:40', ['待签到', 'mute'], '—', '0 次签到', '自动判定'],
];
const P_ATTEND = () => `<div class="pg">${rtTabs('/routine/attendance')}
  <div class="pt"><div><h1>考勤中心</h1><p>查看排班对应的签到结果，人工修正保留原因和完整操作记录。</p></div><span class="sp"></span>${btn('导出明细', { ic: 'dl' })}</div>
  ${stats([['当前记录', '8', '', '筛选范围'], ['已签到', '3', '', '正常 · 迟到 · 补签'], ['待签到', '1', '', '活动结束前'], ['缺勤 · 迟到', '2', '', '需要核实']])}
  <div class="card" style="flex:1;display:flex;flex-direction:column;min-height:0" data-el="atttable">
    <div style="padding:8px 18px 0">${tabs([['考勤管理', null, 1], ['我的考勤', null]])}</div>
    <div class="rowx" style="padding:12px 18px;gap:10px">
      <span class="inp" style="width:190px;justify-content:space-between"><b style="color:var(--text3)">全部活动</b>${IC('down', 13)}</span>
      <span class="inp" style="width:150px;justify-content:space-between"><b style="color:var(--text3)">请选择日期</b>${IC('cal', 13)}</span>
      <span class="inp" style="width:190px">${IC('search')}<b style="color:var(--text3)">输入姓名或学号</b></span>
      <span class="inp" style="width:120px;justify-content:space-between"><b style="color:var(--text3)">全部状态</b>${IC('down', 13)}</span>
      <span class="lk">重置</span><span class="lk">更多筛选</span><span class="sp" style="flex:1"></span><span class="sm mute">摘要随筛选更新</span>
    </div>
    <div class="rowx sm" style="padding:0 18px 10px;gap:16px;color:var(--text2)">${[['正常', 1], ['迟到', 1], ['缺勤', 1], ['请假', 1], ['补签', 1], ['早退', 1], ['取消', 1]].map(([t, n]) => `<span>${t} ${n}</span>`).join('')}</div>
    ${tbl([{ w: '14%', t: '成员 / 学号' }, { w: '28%', t: '活动 / 班次' }, { w: '12%', t: '考勤结果' }, { w: '12%', t: '签到时间' }, { w: '14%', t: '来源' }, { w: '10%', t: '操作' }],
      ATT_ROWS.map((r, i) => [`<div style="font-weight:600">${r[0]}</div><div class="t2">${r[1]}</div>`, `<div>${r[2]}</div><div class="t2">${r[3]}</div>`, chip(r[4][0], r[4][1]), `<div>${r[5]}</div><div class="t2">${r[6]}</div>`, r[7], `<span class="rowx" style="gap:10px"><span class="lk">详情</span><span class="lk"${i === 2 ? ' data-el="fix"' : ''}>修正</span></span>`]), { rowid: 1 })}
  </div>
</div>`;

/* ============ 材料与档案 ============ */
const MAT_ROWS = [
  ['DOCX', '培训班活动策划书.docx', '策划书 / 工作材料', '第四十期入党积极分子培训班', '文秘部', '林晓', '2026-10-14'],
  ['XLSX', '培训班签到名单.xlsx', '签到表 / 工作材料', '第四十期入党积极分子培训班', '组织部', '陈禾', '2026-10-13'],
  ['ZIP', '培训班现场照片.zip', '照片 / 现场记录', '第四十期入党积极分子培训班', '新媒体中心', '周宁', '2026-10-12'],
  ['DOCX', '十月主题党日议程.docx', '其他 / 工作材料', '十月主题党日活动', '文秘部', '林晓', '2026-10-11'],
  ['XLSX', '志愿服务考勤表.xlsx', '考勤表 / 工作材料', '校园志愿服务活动', '青年科技部', '王悦', '2026-10-10'],
  ['DOCX', '培训班新闻稿.docx', '新闻稿 / 工作材料', '第四十期入党积极分子培训班', '新媒体中心', '周宁', '2026-10-09'],
];
const P_MATERIALS = () => `<div class="pg">
  <div class="pt"><div><h1>材料与档案</h1><p>按活动与业务类型归档材料，复用模板，查阅组织工作档案。</p></div><span class="sp"></span>${btn('上传材料', { pri: 1, ic: 'upload', id: 'upload' })}</div>
  <div style="display:flex;gap:26px;border-bottom:1px solid var(--line);padding:0 4px">${['材料库', '模板库', '素拓加分', '通知公告', '群聊管理'].map((t, i) => `<span class="tab ${i === 0 ? 'on' : ''}" style="height:36px">${t}</span>`).join('')}</div>
  <div style="display:flex;gap:14px;flex:1;min-height:0">
    <div class="card pad" style="width:230px;flex:none">
      <div class="h3">材料分类</div>
      ${[['全部材料', 7, 1], ['策划书', 1], ['签到表', 1], ['排班表', 0], ['考勤表', 1], ['新闻稿', 1], ['推文', 0], ['照片', 1], ['PPT', 0], ['发票', 0], ['名单', 1], ['其他', 1]].map(([t, n, on]) => `<div class="rowx" style="padding:7px 10px;margin-top:2px;border-radius:6px;${on ? 'background:var(--brand-soft);color:var(--brand-text);font-weight:600' : ''}"><span style="flex:1">${t}</span><span class="sm ${on ? '' : 'mute'}">${n}</span></div>`).join('')}
      <div style="height:1px;background:var(--line);margin:10px 0"></div>
      <div class="sm mute">党建办公室</div><div class="sm mute">信息与智能工程学院</div>
    </div>
    <div class="card" style="flex:1;display:flex;flex-direction:column;min-width:0" data-el="mattable">
      <div class="rowx" style="padding:12px 16px;gap:10px"><span class="inp" style="width:260px">${IC('search')}<b style="color:var(--text3)">搜索文件、标签或上传人</b></span>
        <span class="inp" style="width:150px;justify-content:space-between"><b style="color:var(--text)">全部活动</b>${IC('down', 13)}</span><span class="lk">重置</span></div>
      ${tbl([{ w: '30%', t: '文件' }, { w: '26%', t: '关联活动' }, { w: '13%', t: '所属部门' }, { w: '15%', t: '上传人 / 时间' }, { w: '16%', t: '操作' }],
        MAT_ROWS.map(r => [`<div class="rowx" style="gap:10px"><span style="width:34px;height:34px;border-radius:6px;background:var(--doc-bg);color:var(--doc);display:flex;align-items:center;justify-content:center;font-size:10px;font-weight:700;flex:none">${r[0]}</span><span><div style="font-weight:600">${r[1]}</div><div class="t2">${r[2]}</div></span></div>`, r[3], r[4], `<div>${r[5]}</div><div class="t2">${r[6]}</div>`, `<span class="rowx" style="gap:10px"><span class="lk">预览</span><span class="lk">编辑</span></span>`]), { rowid: 1, extra: `<tr data-el="matnew" style="display:none;background:var(--info-bg)"><td><div class="rowx" style="gap:10px"><span style="width:34px;height:34px;border-radius:6px;background:var(--doc-bg);color:var(--doc);display:flex;align-items:center;justify-content:center;font-size:10px;font-weight:700;flex:none">DOCX</span><span><div style="font-weight:600">十月主题党日策划书 v3.docx</div><div class="t2">策划书 / 工作材料</div></span></div></td><td>十月主题党日活动</td><td>文秘部</td><td><div>林晓</div><div class="t2">2026-10-14</div></td><td><span class="rowx" style="gap:10px"><span class="lk">预览</span><span class="lk">编辑</span></span></td></tr>` })}
      <div class="rowx" style="padding:12px 16px;border-top:1px solid var(--line)"><span class="sm mute">共 7 份材料</span><span class="sp" style="flex:1"></span><span class="sm mute">已显示全部演示结果</span></div>
    </div>
  </div>
</div>`;

/* ============ 党务台账 ============ */
const PARTY_ROWS = [
  ['陈禾', '2024240208 / 计算机2402', '学生第一党支部', ['入党积极分子', 'mute'], '第40期'],
  ['林晓', '2024240101 / 软件工程2401', '学生第二党支部', ['预备党员', 'mute'], '第40期'],
  ['周宁', '2024240312 / 数字媒体2401', '学生第二党支部', ['重点发展对象', 'mute'], '第40期'],
  ['王悦', '2025250116 / 人工智能2501', '学生第一党支部', ['入党申请人', 'mute'], '第40期'],
  ['吴桐', '2023230318 / 数字媒体2301', '学生第二党支部', ['正式党员', 'ok'], '第40期'],
  ['李知', '2025250221 / 软件工程2502', '学生第二党支部', ['入党积极分子', 'mute'], '第40期'],
];
const P_PARTY = () => `<div class="pg">
  <div class="pt"><div><h1>党务台账</h1><p>围绕个人发展历程维护台账，集中查阅名册与专项记录。</p></div><span class="sp"></span>${btn('导入名册', { ic: 'upload' })}${btn('新增人员', { pri: 1, ic: 'plus', id: 'newp' })}</div>
  <div style="display:flex;gap:26px;border-bottom:1px solid var(--line);padding:0 4px"><span class="tab on" style="height:36px">发展台账</span><span class="tab" style="height:36px">名册管理</span></div>
  ${stats([['入党申请人', '1', '', ''], ['入党积极分子', '2', '', ''], ['重点发展对象', '1', '', ''], ['预备党员', '1', '', ''], ['正式党员', '1', '', '']])}
  <div class="card" style="flex:1;display:flex;flex-direction:column;min-height:0" data-el="partytable">
    <div class="rowx" style="padding:12px 16px;gap:10px"><span class="inp" style="width:280px">${IC('search')}<b style="color:var(--text3)">搜索姓名、学号、班级或支部</b></span>
      <span class="inp" style="width:120px;justify-content:space-between"><b style="color:var(--text)">全部阶段</b>${IC('down', 13)}</span><span class="lk">重置</span><span class="sp" style="flex:1"></span><span class="sm mute">当前共 6 人</span></div>
    ${tbl([{ w: '26%', t: '人员' }, { w: '22%', t: '所在支部' }, { w: '18%', t: '发展阶段' }, { w: '14%', t: '期次' }, { w: '20%', t: '操作' }],
      PARTY_ROWS.map((r, i) => [`<div style="font-weight:600">${r[0]}</div><div class="t2">${r[1]}</div>`, r[2], chip(r[3][0], r[3][1]), r[4], `<span class="rowx" style="gap:10px"><span class="lk"${i === 0 ? ' data-el="view0"' : ''}>查看台账</span><span class="lk">编辑</span></span>`]), { rowid: 1 })}
    <div class="rowx" style="padding:12px 16px;border-top:1px solid var(--line)"><span class="sm mute">共 6 人</span><span class="sp" style="flex:1"></span><span class="sm mute">已显示全部演示结果</span></div>
  </div>
  <div data-el="drawer" style="position:absolute;top:0;right:0;bottom:0;width:430px;background:var(--canvas);box-shadow:var(--sh2);padding:20px 22px;transform:translateX(104%);z-index:6;display:flex;flex-direction:column">
    <div class="rowx"><div><div class="h2">陈禾 · 发展台账</div><div class="sm mute">学生第一党支部 · 2024240208</div></div><span class="sp" style="flex:1"></span><span class="icb">${IC('close', 16)}</span></div>
    <div class="rowx" style="gap:8px;margin-top:12px">${chip('入党积极分子', 'mute')}${chip('第40期', 'mute', { nodot: 1 })}</div>
    <div style="margin-top:16px;flex:1">
      ${[['2025-09-12', '递交入党申请书', '已完成'], ['2025-10-20', '团支部推优', '已完成'], ['2025-11-08', '确定为入党积极分子', '已完成'], ['2026-03-15', '参加第40期培训班', '进行中'], ['2026-06-01', '确定为发展对象', '待办']].map(([d, t, s], i) => `<div class="rowx" style="gap:12px;align-items:flex-start;padding:10px 0"><span style="width:10px;height:10px;border-radius:5px;margin-top:5px;flex:none;background:${s === '已完成' ? 'var(--ok)' : s === '进行中' ? 'var(--brand)' : 'var(--dis)'}"></span><span style="width:86px" class="sm mute">${d}</span><span style="flex:1"><div style="font-weight:600">${t}</div><div class="sm mute">${s}</div></span></div>`).join('')}
      <div style="margin-top:14px;padding:14px 16px;border-radius:8px;background:var(--soft);border:1px solid var(--line)">
        <div class="rowx"><span class="h3">发展进度</span><span class="sp" style="flex:1"></span><span class="sm mute">已完成 3 / 5 步</span></div>
        <div style="margin-top:10px"><div class="pbar"><i style="width:60%"></i></div></div>
        <div class="rowx sm mute" style="margin-top:10px;gap:16px"><span>材料 6 份</span><span>谈话记录 2 次</span><span>最近更新 2026-03-15</span></div>
      </div>
      <div style="margin-top:12px;padding:12px 16px;border-radius:8px;background:var(--info-bg);display:flex;align-items:center;gap:10px"><span style="color:var(--brand)">${IC('bell', 16)}</span><span class="sm" style="flex:1;color:var(--brand-text)">下一步：确定为发展对象 · 需在 6 月前完成</span></div>
    </div>
    <div class="rowx" style="gap:10px;border-top:1px solid var(--line);padding-top:14px">${btn('编辑台账', { pri: 1 })}${btn('导出记录', { ic: 'dl' })}</div>
  </div>
</div>`;

/* ============ 成员管理 ============ */
const MEM_ROWS = [
  ['林晓', '2024240101', '文秘部', '部长', '软件工程2401', ['在职', 'ok'], ['已关联', 'mute']],
  ['陈禾', '2024240208', '组织部', '部长', '计算机2402', ['在职', 'ok'], ['已关联', 'mute']],
  ['周宁', '2024240312', '新媒体中心', '副部长', '数字媒体2401', ['在职', 'ok'], ['已关联', 'mute']],
  ['王悦', '2025250116', '青年科技部', '干事', '人工智能2501', ['在职', 'ok'], ['未关联', 'warn']],
  ['李知', '2025250221', '文秘部', '干事', '软件工程2502', ['在职', 'ok'], ['未关联', 'warn']],
  ['赵明', '2025250105', '组织部', '干事', '计算机2501', ['退部', 'mute'], ['已关联', 'mute']],
];
const P_MEMBERS = () => `<div class="pg">
  <div class="pt"><div><h1>成员管理</h1><p>按届别维护组织成员，衔接账号、排班与工作履历。</p></div><span class="sp"></span>${btn('导入成员', { ic: 'upload' })}${btn('新增成员', { pri: 1, ic: 'plus' })}</div>
  <div class="rowx" style="gap:12px"><span class="sm mute">查看届别</span><span class="inp" style="width:140px;justify-content:space-between"><b style="color:var(--text)">2026—2027届</b>${IC('down', 13)}</span><span class="lk">管理届别</span><span class="sm mute">成员档案与系统登录账号分别维护</span></div>
  ${stats([['本届成员', '6', '人', ''], ['在职', '5', '人', ''], ['所属部门', '4', '个', ''], ['未关联账号', '2', '人', '']])}
  <div style="display:flex;gap:26px;border-bottom:1px solid var(--line);padding:0 4px"><span class="tab on" style="height:36px">名册</span><span class="tab" style="height:36px">账号关联</span></div>
  <div style="display:flex;gap:14px;flex:1;min-height:0">
    <div class="card pad" style="width:230px;flex:none">
      <div class="h3">部门</div>
      ${[['全部部门', 6, 1], ['组织部', 2], ['文秘部', 2], ['新媒体中心', 1], ['青年科技部', 1]].map(([t, n, on]) => `<div class="rowx" style="padding:8px 10px;margin-top:2px;border-radius:6px;${on ? 'background:var(--brand-soft);color:var(--brand-text);font-weight:600' : ''}"><span style="flex:1">${t}</span><span class="sm ${on ? '' : 'mute'}">${n}</span></div>`).join('')}
      <div style="height:1px;background:var(--line);margin:12px 0"></div>
      <div class="sm mute">党建办公室</div><div class="sm mute">信息与智能工程学院</div>
    </div>
    <div class="card" style="flex:1;display:flex;flex-direction:column;min-width:0" data-el="memtable">
      <div class="rowx" style="padding:12px 16px;gap:10px"><span class="inp" style="width:240px">${IC('search')}<b style="color:var(--text3)">搜索姓名、学号或班级</b></span>
        <span class="inp" style="width:110px;justify-content:space-between"><b style="color:var(--text)">全部状态</b>${IC('down', 13)}</span><span class="lk">重置</span><span class="sp" style="flex:1"></span><span class="lk">紧凑密度</span><span class="lk">导出名单</span></div>
      ${tbl([{ w: '24%', t: '成员' }, { w: '18%', t: '部门 / 职务' }, { w: '18%', t: '班级' }, { w: '12%', t: '状态' }, { w: '14%', t: '账号' }, { w: '14%', t: '操作' }],
        MEM_ROWS.map((r, i) => [`<div class="rowx" style="gap:10px">${avatar(r[0][0], 28)}<span><div style="font-weight:600">${r[0]}</div><div class="t2">${r[1]}</div></span></div>`, `<div>${r[2]}</div><div class="t2">${r[3]}</div>`, r[4], chip(r[5][0], r[5][1]), `<span data-el="acct${i}">${chip(r[6][0], r[6][1])}</span>`, `<span class="rowx" style="gap:10px"><span class="lk">详情</span><span class="lk">编辑</span></span>`]), { rowid: 1 })}
      <div class="rowx" style="padding:12px 16px;border-top:1px solid var(--line)"><span class="sm mute">共 6 位成员</span><span class="sp" style="flex:1"></span><span class="sm mute">已显示全部演示结果</span></div>
    </div>
  </div>
</div>`;

/* ============ 知识库 ============ */
const KB_ROWS = [
  ['中国共产党发展党员工作细则', '人工录入 · 党员发展 · 12 个分块', '全员可见'],
  ['2026 年秋季入党积极分子培训方案', '活动资料 · 教育培训 · 6 个分块', '按来源权限'],
  ['2026 届成员结构概览', '成员管理 · 组织成员 · 1 个分块', '按来源权限'],
  ['党员发展阶段汇总', '党务台账 · 党务台账 · 1 个分块', '部长及以上'],
  ['关于开展十月份主题党日活动的通知', '通知公告 · 组织生活 · 2 个分块', '全员可见'],
  ['学生组织活动材料归档指引', '人工录入 · 材料归档 · 5 个分块', '全员可见'],
];
const P_KNOW = () => `<div class="pg">
  <div class="pt"><div><h1>知识库</h1><p>管理 Concerto Agent 可引用的资料，核对内容来源、数据时效与检索结果。</p></div><span class="sp"></span>${btn('维护工具', { ic: 'set' })}${btn('录入文档', { pri: 1, ic: 'plus', id: 'kbadd' })}</div>
  <div class="card pad rowx" style="gap:10px">${IC('check', 16, 2.2)}<span style="font-weight:600">全文检索可用</span><span class="sm mute">资料随业务变更自动更新</span><span class="sp" style="flex:1"></span><span class="sm mute">最近成功更新 10-19 09:30</span><span class="lk">查看知识源</span></div>
  ${stats([['资料条目', '8', '', '按当前账号可见范围统计'], ['检索分块', '31', '', '来自 6 类知识源'], ['事实快照', '2', '', '最新数据截至 10-19 02:00'], ['我的未答复记录', '3', '', '累计 5 次检索']])}
  <div style="display:flex;gap:14px;flex:1;min-height:0">
    <div class="card pad" style="width:230px;flex:none">
      <div class="h3">按来源浏览</div>
      ${[['全部资料', 8, 1], ['制度与指引', 2], ['活动资料', 1], ['通知公告', 1], ['宣传内容', 1], ['材料与模板', 1], ['业务快照', 2]].map(([t, n, on]) => `<div class="rowx" style="padding:8px 10px;margin-top:2px;border-radius:6px;${on ? 'background:var(--brand-soft);color:var(--brand-text);font-weight:600' : ''}"><span style="flex:1">${t}</span><span class="sm ${on ? '' : 'mute'}">${n}</span></div>`).join('')}
      <div style="height:1px;background:var(--line);margin:12px 0"></div>
      <div class="sm mute" style="line-height:1.7">来源权限同步生效。资料数量不包含当前账号无权访问的内容。</div>
    </div>
    <div class="card" style="flex:1;display:flex;flex-direction:column;min-width:0" data-el="kbtable">
      <div style="padding:8px 16px 0">${tabs([['内容台账', null, 1], ['事实快照', null], ['检索记录', null], ['我的', null]])}</div>
      <div class="rowx" style="padding:12px 16px;gap:10px"><span class="inp" style="width:240px">${IC('search')}<b style="color:var(--text3)" data-el="kbtext">搜索标题、正文、条款</b></span>
        <span class="sm mute">检索</span><span class="inp" style="width:110px;justify-content:space-between"><b style="color:var(--text)">全部方式</b>${IC('down', 13)}</span>
        <span class="sm mute">排序</span><span class="inp" style="width:110px;justify-content:space-between"><b style="color:var(--text)">最近更新</b>${IC('down', 13)}</span><span class="sp" style="flex:1"></span><span class="lk">重置</span></div>
      ${tbl([{ w: '40%', t: '资料名称 / 来源' }, { w: '18%', t: '检索方式' }, { w: '16%', t: '可见范围' }, { w: '14%', t: '更新于' }, { w: '12%', t: '操作' }],
        KB_ROWS.map(r => [`<div class="rowx" style="gap:10px"><span style="width:32px;height:32px;border-radius:6px;background:var(--doc-bg);color:var(--doc);display:flex;align-items:center;justify-content:center;flex:none">${IC('doc', 16)}</span><span><div style="font-weight:600">${r[0]}</div><div class="t2">${r[1]}</div></span></div>`,
          `<span>${chip('全文检索', '', { nodot: 1 })}</span><div class="t2" style="margin-top:2px">正文可作为引用</div>`, chip(r[2], 'mute', { nodot: 1 }), '10-19<div class="t2">09:30</div>', '<span class="lk">查看</span>']), { rowid: 1, extra: `<tr data-el="kbnew" style="display:none;background:var(--info-bg)"><td><div class="rowx" style="gap:10px"><span style="width:32px;height:32px;border-radius:6px;background:var(--doc-bg);color:var(--doc);display:flex;align-items:center;justify-content:center;flex:none">${IC('doc', 16)}</span><span><div style="font-weight:600">发展党员工作流程图解（2026 修订）</div><div class="t2">人工录入 · 党员发展 · 4 个分块</div></span></div></td><td><span>${chip('全文检索', '', { nodot: 1 })}</span><div class="t2" style="margin-top:2px">正文可作为引用</div></td><td>${chip('全员可见', 'mute', { nodot: 1 })}</td><td>10-19<div class="t2">09:42</div></td><td><span class="lk">查看</span></td></tr>` })}
      <div class="rowx" style="padding:12px 16px;border-top:1px solid var(--line)"><span class="sm mute">1–6 条，共 8 条</span><span class="sp" style="flex:1"></span><span class="btn sm">‹</span><span class="btn sm" style="border-color:var(--brand);color:var(--brand)">1</span><span class="btn sm">2</span><span class="btn sm">›</span></div>
    </div>
  </div>
</div>`;

/* ============ 通知中心 ============ */
const P_NOTIFY = () => `<div class="pg">
  <div class="pt"><div><h1>通知中心</h1><p>集中查看协作消息，及时处理相关事项</p></div><span class="sp"></span>${btn('通知设置', { ic: 'set' })}${btn('全部已读', { ic: 'check' })}</div>
  <div style="display:flex;gap:12px"><span class="seg" style="height:32px"><span class="on" style="height:30px">消息记录</span><span style="height:30px">待我处理</span></span></div>
  <div class="card" style="flex:1;display:flex;flex-direction:column;min-height:0">
    <div class="rowx" style="padding:12px 16px;gap:10px"><span class="inp" style="width:200px;justify-content:space-between"><b style="color:var(--text3)">全部类型</b>${IC('down', 13)}</span><span class="sp" style="flex:1"></span>${btn('刷新', { sm: 1, ic: 'refresh' })}</div>
    ${[['策划书待审核', '您被选为审核人，请查看本次提交版本', '策划书　提交人　10-28 09:00', '去审核', 1], ['排班草稿待发布', '第四十期培训班 2 个班次草稿已生成，请复核后发布', '活动排班　系统　10-27 18:30', '去复核', 1], ['考勤异常待核实', '1 条缺勤记录需要人工核实', '考勤　系统　10-27 16:05', '去核实', 0], ['知识库更新完成', '新增 2 条制度资料，Concerto Agent 已可引用', '知识库　系统　10-26 09:12', '查看', 0]].map((r, i) => `<div class="rowx" style="padding:16px;gap:14px;border-top:1px solid var(--line);${i === 0 ? 'background:var(--info-bg)' : ''}" data-a="up" data-d="${0.08 + i * 0.07}" data-el="n${i}">
      <span data-el="dot${i}" style="width:8px;height:8px;border-radius:4px;background:${r[4] ? 'var(--brand)' : 'transparent'};flex:none"></span>
      <span style="flex:1"><div style="font-weight:600">${r[0]}</div><div style="margin-top:2px">${r[1]}</div><div class="sm mute" style="margin-top:4px">${r[2]}</div></span>
      <span class="lk" data-el="go${i}">${r[3]}</span><span class="lk" style="color:var(--text2)">标记已读</span></div>`).join('')}
    <div class="rowx" style="padding:12px 16px;border-top:1px solid var(--line)"><span class="sm mute">共 4 条</span><span class="sp" style="flex:1"></span><span class="btn sm">‹</span><span class="btn sm" style="border-color:var(--brand);color:var(--brand)">1</span><span class="btn sm">›</span><span class="inp" style="height:28px;font-size:12px">10 条/页 ${IC('down', 12)}</span></div>
  </div>
</div>`;

/* ============ 组织架构 ============ */
const P_ORG = () => `<div class="pg">
  <div class="pt"><div><h1>组织架构</h1><p>从组织到部门，让每一份分工和归属清晰可见。</p></div><span class="sp"></span>${btn('登录页预览', { ic: 'eye' })}${btn('添加一级节点', { pri: 1, ic: 'plus' })}</div>
  <div class="card pad rowx" style="gap:14px"><span style="width:44px;height:44px;border-radius:10px;background:var(--brand);color:#fff;display:flex;align-items:center;justify-content:center">${IC('grid', 22)}</span>
    <div><div class="h2">信息与智能工程学院党建办公室</div><div class="sm mute">党建办公室 · 创建组织时建立 · 党建包已启用</div></div><span class="sp" style="flex:1"></span>
    <div class="rowx" style="gap:26px">${[['9', '架构节点'], ['7', '组织账号'], ['3', '待设负责人']].map(([n, t], i) => `<div style="text-align:center;${i ? 'padding-left:26px;border-left:1px solid var(--line)' : ''}"><div style="font-size:20px;font-weight:700">${n}</div><div class="sm mute">${t}</div></div>`).join('')}<span class="lk">组织资料</span></div></div>
  <div style="display:flex;gap:14px;flex:1;min-height:0">
    <div class="card pad" style="width:260px;flex:none">
      <div class="rowx"><div class="h3">组织层级 <span class="mute sm">9</span></div><span class="sp" style="flex:1"></span><span class="lk sm">收起全部</span></div>
      <span class="inp" style="width:100%;margin-top:10px">${IC('search')}<b style="color:var(--text3)">搜索部门 / 小组</b></span>
      <div style="margin-top:10px">
        <div class="rowx" style="padding:8px 10px"><span style="color:var(--text3)">${IC('grid', 14)}</span><span style="flex:1">党建办公室</span><span class="sm mute">7</span></div>
        <div class="rowx" style="padding:8px 10px;background:var(--brand-soft);color:var(--brand-text);border-radius:6px;font-weight:600"><span>${IC('down', 12)}</span><span style="color:var(--text3)">${IC('folder', 14)}</span><span style="flex:1">组织部</span><span class="sm">3</span></div>
        ${[['培训组', 1, 1], ['组织建设组', 1, 0], ['宣传组', 0, 1]].map(([t, n, ind]) => `<div class="rowx" style="padding:8px 10px 8px ${ind ? 34 : 10}px"><span style="color:var(--text3)">${IC('team', 14)}</span><span style="flex:1">${t}</span><span class="sm mute">${n}</span></div>`).join('')}
        <div class="rowx" style="padding:8px 10px"><span>${IC('down', 12)}</span><span style="color:var(--text3)">${IC('folder', 14)}</span><span style="flex:1">文秘部</span><span class="sm mute">1</span></div>
        <div class="rowx" style="padding:8px 10px 8px 34px"><span style="color:var(--text3)">${IC('team', 14)}</span><span style="flex:1">综合事务组</span><span class="sm mute">0</span></div>
        <div class="rowx" style="padding:8px 10px"><span>${IC('down', 12)}</span><span style="color:var(--text3)">${IC('folder', 14)}</span><span style="flex:1">新媒体中心</span><span class="sm mute">2</span></div>
        <div class="rowx" style="padding:8px 10px 8px 34px"><span style="color:var(--text3)">${IC('team', 14)}</span><span style="flex:1">采编组</span><span class="sm mute">1</span></div>
        <div class="rowx" style="padding:8px 10px 8px 34px"><span style="color:var(--text3)">${IC('team', 14)}</span><span style="flex:1">视觉组</span><span class="sm mute">0</span></div>
        <div class="rowx" style="padding:8px 10px"><span style="width:12px"></span><span style="color:var(--text3)">${IC('folder', 14)}</span><span style="flex:1">青年科技部</span><span class="sm mute">1</span></div>
      </div>
      <div style="margin-top:12px;border:1px dashed rgba(38,50,67,.25);border-radius:8px;padding:10px;text-align:center" class="sm">＋ 添加一级节点</div>
    </div>
    <div class="card pad" style="flex:1;min-width:0" data-el="node">
      <div class="sm mute">党建办公室 › 组织部</div>
      <div class="rowx" style="margin-top:6px"><div style="font-size:22px;font-weight:700">组织部</div>${chip('部门', 'mute')}<span class="sp" style="flex:1"></span>${btn('编辑节点')}${btn('添加下级', { pri: 1, ic: 'plus', id: 'addsub' })}</div>
      <div class="sm mute" style="margin-top:4px">属于党建办公室，当前有 2 个直属下级节点。</div>
      <div class="rowx" style="margin-top:12px;gap:18px">${avatar('陈', 26)}<span style="font-weight:600">陈禾</span><span class="lk sm">更换</span><span class="sm mute">直属账号 <b style="color:var(--text)">1</b></span><span class="sm mute">含下级账号 <b style="color:var(--text)">3</b></span></div>
      <div style="display:flex;gap:26px;border-bottom:1px solid var(--line);margin-top:14px;padding:0 2px"><span class="tab on" style="height:34px">下级节点 2</span><span class="tab" style="height:34px">直属账号 1</span><span class="tab" style="height:34px">节点信息</span></div>
      <div class="rowx sm mute" style="margin-top:12px"><span>直属下级</span><span class="sp" style="flex:1"></span><span>按排序值排列，可点击查看</span></div>
      <div style="display:flex;gap:12px;margin-top:10px" data-el="subcards">
        ${[['培训组', '小组', '李知', '1 人'], ['组织建设组', '小组', null, '待设置负责人']].map(([t, k, u, n]) => `<div class="card" style="flex:1;padding:14px 16px;border:1px solid var(--line);box-shadow:none">
          <div class="rowx"><span style="color:var(--text3)">${IC('team', 16)}</span><span style="font-weight:600">${t}</span>${chip(k, 'mute', { nodot: 1 })}<span class="sp" style="flex:1"></span><span style="color:var(--text3)">${IC('right', 12)}</span></div>
          <div class="rowx" style="margin-top:14px">${u ? `${avatar(u[0], 24)}<span>${u}</span>` : `<span class="sm" style="color:var(--warn)">待设置负责人</span>`}<span class="sp" style="flex:1"></span><span class="sm mute">${n}</span></div></div>`).join('')}
        <div class="card" data-el="subnew" style="flex:1;padding:14px 16px;border:1px solid rgba(22,104,220,.35);background:var(--info-bg);box-shadow:none;display:none">
          <div class="rowx"><span style="color:var(--brand)">${IC('team', 16)}</span><span style="font-weight:600">宣传组</span>${chip('小组', 'mute', { nodot: 1 })}<span class="sp" style="flex:1"></span><span style="color:var(--brand)">${IC('check', 14, 2.4)}</span></div>
          <div class="rowx" style="margin-top:14px"><span class="sm" style="color:var(--brand)">新添加 · 待设置负责人</span><span class="sp" style="flex:1"></span><span class="sm mute">0 人</span></div></div>
      </div>
      <div class="card" style="margin-top:12px;padding:14px 16px;background:var(--soft);box-shadow:none"><div class="rowx"><span style="color:var(--brand)">${IC('team', 16)}</span><span style="font-weight:600">让分工与成员归属保持一致</span><span class="sp" style="flex:1"></span><span class="lk">成员与账号入口</span></div>
        <div class="sm mute" style="margin-top:4px">花名册在成员管理中维护；账号归属与角色在用户管理中设置。</div></div>
      <div class="rowx sm mute" style="margin-top:14px"><span>节点与账号归属使用部门数据；负责人不自动获得权限。</span><span class="sp" style="flex:1"></span><span class="lk">删除节点</span></div>
    </div>
  </div>
</div>`;

/* ============ 角色与权限 ============ */
const PERM_MODS = ['全部业务', '活动管理', '活动议程', '推文编辑', '考勤核验', '群聊资料', '活动签到', '新闻与宣传', '课表与空闲', '文件读取', '知识库', '材料档案', '成员资料', '组织公告', '业务通知', '党务台账', '策划编审', '素拓加分', '排班管理', '活动评分', '座位安排', '任务执行', '公共模板'];
const PERM_ROWS = [
  ['查看策划书', '当前版本仅作者和指定审核人可见；历史版本沿用组织只读规则。', '依据：查看活动', 1, '本组织（受业务规则约束）', 'plan:view'],
  ['编辑策划书', '作者创建、修改和修订自己的当前策划版本。', '依据：查看策划书', 0, '—', 'plan:edit'],
  ['提交策划审核', '作者选择审核人并提交当前策划版本，不包含修改正文。', '依据：查看策划书', 0, '—', 'plan:submit'],
  ['审核策划版本', '仅指定审核人可审核通过或驳回，并留痕。', '依据：查看策划书', 1, '本组织（受业务规则约束）', 'plan:review'],
];
const P_PERM = () => `<div class="pg">
  <div class="pt"><div><h1>角色与权限</h1><p>业务角色与管理身份分别授权</p></div><span class="sp"></span>
    <span class="inp" style="width:170px;justify-content:space-between"><b style="color:var(--text3)">查询人员有效权限</b>${IC('down', 13)}</span>${btn('治理记录')}${btn('设置组织管理员')}${btn('新建角色', { pri: 1, ic: 'plus' })}</div>
  <div style="display:flex;gap:26px;border-bottom:1px solid var(--line);padding:0 4px">${['业务角色', '管理身份', '变更记录', '迁移核对'].map((t, i) => `<span class="tab ${i === 0 ? 'on' : ''}" style="height:36px">${t}</span>`).join('')}</div>
  <div style="display:flex;gap:14px;flex:1;min-height:0">
    <div class="card pad" style="width:250px;flex:none;display:flex;flex-direction:column;gap:8px">
      <span class="inp" style="width:100%">${IC('search')}<b style="color:var(--text3)">搜索角色或职责</b></span>
      <span class="inp" style="width:100%;justify-content:space-between"><b style="color:var(--text)">全部状态</b>${IC('down', 13)}</span>
      <div class="rowx sm" style="gap:6px"><i style="width:14px;height:14px;border:1px solid rgba(38,50,67,.3);border-radius:3px;display:inline-block"></i>仅看有工作稿</div>
      ${[['指导老师', '1 个账号 · 80 项生效权限'], ['主任', '2 个账号 · 80 项生效权限'], ['组织部长', '1 个账号 · 71 项生效权限'], ['文秘部长', '1 个账号 · 71 项生效权限'], ['新媒体部长', '1 个账号 · 74 项生效权限'], ['青年科技部长', '1 个账号 · 71 项生效权限']].map(([t, s], i) => `<div style="padding:10px 12px;border-radius:8px;background:${i === 0 ? 'var(--soft)' : 'transparent'};border:1px solid ${i === 0 ? 'var(--line)' : 'transparent'}"><div class="rowx"><span style="font-weight:600">${t}</span><span class="sp" style="flex:1"></span><span class="sm" style="color:var(--text3)">启用</span></div><div class="sm mute" style="margin-top:2px">尚未填写职责说明</div><div class="sm mute">${s}</div><div class="sm mute">存量迁移 · 历史记录</div></div>`).join('')}
    </div>
    <div class="card" style="flex:1;display:flex;flex-direction:column;min-width:0" data-el="permtable">
      <div class="rowx" style="padding:12px 16px;gap:10px"><span style="font-size:15px;font-weight:700">策划审核员-0755</span>${chip('启用', 'ok')}<span class="sm mute" data-el="ver">版本 2 · 使用账号 0 人</span><span class="sp" style="flex:1"></span>
        ${btn('修改信息')}${btn('复制角色')}${btn('停用', { dg: 1 })}${btn('查看引用清单')}</div>
      <div class="rowx" style="padding:0 16px 12px;gap:10px"><span class="sm mute" style="width:112px;white-space:nowrap">变更原因（选填）</span>
        <span class="inp" style="flex:1;height:36px;color:var(--text3)">如：职责调整、人员交接；原因会随预览绑定并留存在审计记录中</span></div>
      <div style="padding:0 16px">${tabs([['权限配置', null, 1], ['使用用户', null], ['发布历史', null]])}</div>
      <div class="sm mute" style="padding:10px 16px 0">当前显示已发布配置，正在生效。本期授权范围为本组织，仍受作者、指定审核人和业务状态限制。</div>
      <div class="rowx" style="padding:10px 16px;gap:12px"><span class="seg"><span class="on">已发布配置</span><span>工作稿</span></span><span class="sp" style="flex:1"></span>
        <span class="rowx sm" style="gap:6px"><i style="width:14px;height:14px;border:1px solid rgba(38,50,67,.3);border-radius:3px;display:inline-block"></i>仅看已授权</span>
        <span class="rowx sm" style="gap:6px"><i style="width:14px;height:14px;border:1px solid rgba(38,50,67,.3);border-radius:3px;display:inline-block"></i>仅看改动</span>
        <span class="rowx sm" style="gap:6px"><i style="width:14px;height:14px;border:1px solid rgba(38,50,67,.3);border-radius:3px;display:inline-block"></i>重点影响操作</span></div>
      <div style="display:flex;flex-wrap:wrap;gap:8px;padding:0 16px 10px">${PERM_MODS.map((m, i) => `<span class="chip ${i === 16 ? '' : 'mute'}" style="height:28px;padding:0 12px;${i === 16 ? '' : 'border:1px solid var(--line);background:var(--canvas)'}">${m}</span>`).join('')}</div>
      <div class="rowx" style="padding:0 16px 10px"><span class="inp" style="width:100%">${IC('search')}<b style="color:var(--text3)">搜索模块、操作或权限码</b></span></div>
      ${tbl([{ w: '14%', t: '模块' }, { w: '38%', t: '操作' }, { w: '8%', t: '允许' }, { w: '18%', t: '数据范围' }, { w: '22%', t: '说明' }],
        PERM_ROWS.map((r, i) => ['策划编审', `<div style="font-weight:600">${r[0]}</div><div class="t2">${r[1]}</div><div class="t2">${r[2]}</div>`,
          `<span data-el="chk${i}" style="width:18px;height:18px;border-radius:4px;display:inline-flex;align-items:center;justify-content:center;${r[3] ? 'background:var(--brand);color:#fff' : 'border:1px solid rgba(38,50,67,.3)'}">${r[3] ? IC('check', 12, 3) : ''}</span>`,
          r[4], `<span class="num" style="font-size:12px;color:var(--text2)">${r[5]}</span>`]), { rowid: 1 })}
      <div class="rowx" style="padding:12px 16px;border-top:1px solid var(--line)"><span class="sm">已选 <b data-el="seln">3</b> 项 · 待发布 <b data-el="pend">0</b> 项</span><span class="sp" style="flex:1"></span>
        ${btn('差异预览')}${btn('保存工作稿')}${btn('发布权限', { pri: 1, id: 'publish' })}</div>
      <div data-el="toast" style="position:absolute;left:50%;bottom:74px;transform:translate(-50%,20px);opacity:0;display:flex;align-items:center;gap:10px;height:44px;padding:0 18px;border-radius:10px;background:#263243;color:#fff;font-size:13px;box-shadow:var(--sh2);z-index:6"><span style="color:#7BC89F">${IC('check', 16, 2.4)}</span><span>权限已发布 · 版本 3 生效中</span><span style="opacity:.6">已记录到变更记录</span></div>
    </div>
  </div>
</div>`;

/* ============ 领域包（系统设置 · 扩展功能） ============ */
const PACKS = [
  ['党建工作包', '党务台账', '维护党员档案、发展阶段与党务记录。', ['党员发展台账', '党务名册', '组织关系与函调记录'], 1],
  ['团建工作包', '团务工作', '管理团员与团支部，开展组织生活和推优入党。', ['团员与支部', '组织生活', '教育评议', '推优入党'], 1],
  ['志愿服务包', '志愿服务', '从活动签到核定服务时长，审核与导出服务记录。', ['志愿活动', '服务时长核定', '服务记录审核与导出'], 0],
];
const P_PACKS = () => `<div class="pg">
  <div class="pt"><div><h1>系统设置</h1><p>按组织需要启用专项功能，术语与菜单随领域包装配。</p></div></div>
  <div style="display:flex;gap:26px;border-bottom:1px solid var(--line);padding:0 4px">${['偏好设置', '扩展功能', '通知策略', 'AI 服务', '运行诊断'].map((t, i) => `<span class="tab ${i === 1 ? 'on' : ''}" style="height:36px">${t}</span>`).join('')}</div>
  <div class="card pad" data-el="packlist"><div class="h2">扩展功能</div><div class="sm mute">为当前组织启用所需的专项功能。关闭后，原有记录与配置会保留。</div>
    <div style="margin-top:12px">
      ${PACKS.map((p, i) => `<div class="rowx" style="padding:16px 0;gap:16px;${i ? 'border-top:1px solid var(--line)' : ''}" data-a="up" data-d="${0.1 + i * 0.1}">
        <span style="width:44px;height:44px;border-radius:10px;background:var(--brand-soft);color:var(--brand);display:flex;align-items:center;justify-content:center;flex:none">${IC(['idc', 'apt', 'team'][i], 22)}</span>
        <div style="flex:1"><div class="rowx" style="gap:8px"><span style="font-size:15px;font-weight:600">${p[0]}</span>${chip(p[1], 'mute', { nodot: 1 })}</div><div class="sm mute" style="margin-top:2px">${p[2]}</div>
          <div class="rowx" style="gap:8px;margin-top:8px">${p[3].map(f => chip(f, 'mute', { nodot: 1 })).join('')}</div></div>
        <span data-el="packchip${i}">${chip(p[4] ? '已启用' : '未启用', p[4] ? '' : 'mute', { nodot: 1 })}</span>${btn(p[4] ? '管理' : '查看', { sm: 1, id: 'pack' + i })}</div>`).join('')}
    </div></div>
  <div style="display:flex;gap:14px;flex:1;min-height:0">
    <div class="card pad" style="flex:1"><div class="h2">术语自定义</div><div class="sm mute" style="margin-top:2px">不同组织对同一业务的称呼不同，启用领域包后可逐项替换。</div>
      ${[['活动管理', '活动 / 主题党日 / 志愿服务'], ['党务台账', '党员发展台账'], ['材料与档案', '材料库 / 模板库 / 素拓加分']].map(([k, v]) => `<div class="rowx" style="margin-top:12px"><span class="sm mute" style="width:96px">${k}</span><span class="inp" style="flex:1;height:30px"><b style="color:var(--text)">${v}</b></span></div>`).join('')}</div>
    <div class="card pad" style="width:340px"><div class="h2">启用效果</div>
      <div class="sm mute" style="margin-top:8px;line-height:1.65">· 侧边栏按包显示对应工作台<br>· 菜单文案随组织术语变化<br>· 权限码与角色不受影响<br>· 关闭后历史记录保留</div>
      <div class="banner info" style="margin-top:10px">${IC('shield', 15)}<span>只改变可见功能，不放大权限。</span></div></div>
  </div>
</div>`;
