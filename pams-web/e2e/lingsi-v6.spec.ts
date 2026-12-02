import { test, expect, type Locator, type Page } from '@playwright/test'
import { mkdirSync } from 'node:fs'
import { resolve } from 'node:path'

test.use({channel:process.platform==='win32'?'msedge':undefined,viewport:{width:1600,height:1000},timezoneId:'Asia/Shanghai'})
const output=resolve('..','docs','ui-v6-lingsi-implementation',process.env.PAMS_E2E_ARTIFACT_SUBDIR ?? '')
const user={id:1,username:'teacher',realName:'林老师',roleCode:'TEACHER',roleLevel:5,deptId:1,deptName:'文秘部',orgId:1,permissions:['activity:view','activity:edit','plan:edit','content:view','notice:view','schedule:view','schedule:generate','material:view','member:view','kb:read','quality:activity_add']}
const skipped=[{label:'10月16日 16:00–17:40',sub:'未分配',reason:'空闲人员不足，尚缺 2 人'}]
const plan={planId:10,summary:'培训班 · 保存策划草稿',total:2,items:[{id:null,label:'活动目的',sub:'专题学习与交流'},{id:null,label:'准备事项',sub:'场地、名单与会务'}],skipped,detailLines:['关联活动：第四十期培训班','__args__:{"internal":"hidden"}'],reversible:true,confirmToken:'test-one-time-token',needsConfirm:true,preview:'## 第四十期培训班策划初稿\n\n### 活动目的\n专题学习与交流。\n\n### 准备事项\n核对场地、名单与会务。'}
const form={taskId:30,formKey:'generateSchedule',toolName:'generateActivitySchedule',title:'补充排班条件',description:'请选择日期、时段和参与部门',fields:[{name:'startDate',label:'开始日期',type:'date',required:true},{name:'endDate',label:'结束日期',type:'date',required:true},{name:'department',label:'参与部门',type:'text',required:true}],values:{startDate:'2026-10-15',endDate:'2026-10-16',department:'文秘部'}}
async function setup(page:Page, options: { permissions?: string[]; packs?: string[] } = {}) {
  const account = { ...user, permissions: options.permissions ?? user.permissions }
  const requests:{path:string,body:Record<string,unknown>}[]=[]
  // Import the same store instance as the page, including Vite's HMR version.
  let agentModuleURL = ''
  page.on('request', request=>{
    if(new URL(request.url()).pathname==='/src/stores/agent.ts')agentModuleURL=request.url()
  })
  let status='PENDING_CONFIRM', formPending=true
  const errors:string[]=[];page.on('pageerror',e=>errors.push(e.message))
  await page.clock.setFixedTime(new Date('2026-10-14T10:00:00+08:00'))
  await page.addInitScript(account=>{
    localStorage.setItem('pams_token',JSON.stringify({state:{token:'test-token',user:account},version:1}))
    localStorage.setItem('pams_theme',JSON.stringify({state:{mode:'light'},version:0}))
  },account)
  const baseMessage={id:100,conversationId:1,role:'ASSISTANT',sensitivity:'normal',streamId:'stream-1',provider:'deepseek',durationMs:800,createdAt:'2026-10-14T09:31:00',toolCalls:[{tool:'queryActivityOverview',label:'查询活动概览',status:'OK',durationMs:120,write:false,sensitivity:'normal',argsJson:'{"activityName":"第四十期培训班"}'}],thinking:[{round:0,text:'先核对已有资料，再整理本期需要准备的内容。',ts:1}],thinkingNotes:[],references:[],artifacts:[],citations:[],form:null,plan:null}
  const artifact={entityType:'plan',entityId:5,name:'培训班策划书',path:'/activities/1?tab=plan'}
  const result={status,taskId:10,message:status==='CANCELLED'?'已取消该操作':'策划草稿已保存',skipped,artifacts:[artifact]}
  await page.route(url => url.pathname.startsWith('/api/'),async route=>{
    const req=route.request(),url=new URL(req.url()),path=url.pathname
    if(req.method()==='POST')requests.push({path,body:req.postDataJSON()||{}})
    let data:unknown=[]
    if(path==='/api/auth/me')data=account
    else if(path==='/api/orgs/current')data={id:1,name:'党建办公室',themeJson:null,enabledPacks:JSON.stringify(options.packs ?? []),terminologyJson:null}
    else if(path==='/api/notifications/unread-count')data=0
    else if(path==='/api/agent/conversations')data={records:[
      {id:1,title:'准备培训班策划初稿',status,pendingTaskCount:status==='PENDING_CONFIRM'?1:0,createdAt:'2026-10-14T09:30:00',updatedAt:'2026-10-14T09:31:00'},
      {id:2,title:'查询归档要求',status:'COMPLETED',pendingTaskCount:0,createdAt:'2026-10-13T16:30:00',updatedAt:'2026-10-13T16:40:00'},
      {id:3,title:'补充排班生成条件',status:formPending?'WAITING_INPUT':'PENDING_CONFIRM',pendingTaskCount:formPending?0:1,createdAt:'2026-10-12T09:30:00',updatedAt:'2026-10-12T09:31:00'},
    ],total:3,current:1,size:50,pendingTaskCount:(status==='PENDING_CONFIRM'?1:0)+(formPending?0:1)}
    else if(path==='/api/agent/conversations/1/messages')data={records:[{...baseMessage,id:99,role:'USER',content:'参考历史策划准备培训班初稿。'}, {...baseMessage,content:'已整理初稿，请先预览，再核对变更。',plan:status==='PENDING_CONFIRM'?plan:null,taskResult:status==='PENDING_CONFIRM'?null:{...result,status},artifacts:status==='SUCCESS'?[artifact]:[]}],total:2}
    else if(path==='/api/agent/conversations/2/messages')data={records:[{...baseMessage,role:'USER',content:'活动需要归档哪些材料？'},{...baseMessage,content:'需要归档策划、签到与总结材料。[1]',citations:[{index:1,sourceType:'manual',sourceId:5,sourceTitle:'活动材料归档指引',path:'材料清单',snippet:'活动结束后整理策划、签到与总结材料。',link:'/knowledge'}]}],total:2}
    else if(path==='/api/agent/conversations/3/messages')data={records:[{...baseMessage,role:'USER',content:'帮我安排培训班值班。'},{...baseMessage,content:'请先补齐排班条件。',form:formPending?form:null,plan:formPending?null:{...plan,planId:30}}],total:2}
    else if(path==='/api/agent/tasks/10/confirm'){status='SUCCESS';data={id:10,status,summary:plan.summary,result:{...result,status,affectedCount:2},artifacts:[artifact]}}
    else if(path==='/api/agent/tasks/10/cancel'){status='CANCELLED';data=null}
    else if(path==='/api/agent/tasks/30/input'){formPending=false;data={status:'PLAN',plan:{...plan,planId:30}}}
    else if(path==='/api/agent/chat')data={...baseMessage,messageId:200,conversationId:1,reply:'已整理本次要求，请核对清单。',plan,form:null,pendingTaskCount:1,degraded:false,mode:req.postDataJSON().mode}
    else if(path==='/api/agent/tools')data=[{name:'queryActivityOverview',label:'活动概况',description:'查询活动进展',write:false,sensitivity:'NORMAL'}]
    else if(path==='/api/activities')data={records:[{id:1,name:'第四十期培训班',startDate:'2026-10-13',status:'EXECUTING'}],total:1}
    await route.fulfill({json:{code:200,data}})
  })
  mkdirSync(output,{recursive:true})
  await page.goto('/agent')
  await expect(page.locator('.lingsi-main-title')).toBeVisible()
  return {requests,errors,agentModule:()=>{
    if(!agentModuleURL)throw new Error('Agent store module was not loaded')
    return agentModuleURL
  }}
}
const task=(page:Page,title:string)=>page.locator('.lingsi-conv-select').filter({hasText:title})

test('会话通过 SSE 先逐段展示推理摘要，再逐段展示正文并更新状态图标', async ({ page }) => {
  const streamId = 'reply-stream'
  await page.addInitScript(streamId => {
    const fetchNormally = window.fetch.bind(window)
    window.fetch = (input, init) => {
      if (input !== `/api/agent/streams/${streamId}/events`) return fetchNormally(input, init)
      const stream = new ReadableStream<Uint8Array>({
        start(controller) {
          window.addEventListener('test-agent-frame', event => {
            const frame = (event as CustomEvent<string>).detail
            controller.enqueue(new TextEncoder().encode(frame))
          }, { signal: init?.signal ?? undefined })
          document.documentElement.dataset.testAgentConnected = 'true'
        },
      })
      return Promise.resolve(new Response(stream, { headers: { 'Content-Type': 'text/event-stream' } }))
    }
  }, streamId)
  await setup(page)
  const finalReply = '已找到活动资料。接下来可以核对归档要求。'
  let requestId = ''
  let complete = false
  await page.route('**/api/agent/chat', async route => {
    requestId = route.request().postDataJSON().requestId
    await route.fulfill({ json: { code: 200, data: { accepted: true, requestId, streamId } } })
  })
  await page.route('**/api/agent/requests/*', route => route.fulfill({ json: { code: 200, data: {
    requestId, streamId, conversationId: 1, status: complete ? 'SUCCESS' : 'RUNNING', cancelled: false,
    message: complete ? { id: 20, role: 'ASSISTANT', streamId, content: finalReply } : null,
  } } }))
  const editor = page.getByRole('textbox', { name: '任务内容' })
  await editor.fill('请核对活动资料。')
  await editor.press('Enter')
  await expect(page.locator('html')).toHaveAttribute('data-test-agent-connected', 'true')

  const emit = async (seq: number, type: string, payload: object) => {
    const data = JSON.stringify({ seq, type, streamId, payload: { ...payload, requestId }, ts: 1 })
    await page.evaluate(frame => window.dispatchEvent(new CustomEvent('test-agent-frame', { detail: frame })),
      `id:${seq}\nevent:${type}\ndata:${data}\n\n`)
  }
  const status = page.locator('.lingsi-status-chip')
  const reply = page.locator('.lingsi-reply').last()
  const reasoning = page.getByRole('region', { name: '推理摘要' })
  await expect(status).toHaveText('进行中')
  const runningIcon = await status.locator('svg').innerHTML()
  const firstSummary = '先核对活动资料。'
  const secondSummary = '\n\n接下来比对签到表、活动总结和归档要求，确认有哪些材料需要补齐。'
  await emit(1, 'THINKING_DELTA', { round: 0, text: firstSummary })
  await expect(reasoning).toBeVisible()
  await expect(reasoning).toHaveText(firstSummary)
  await expect(reasoning.locator('.pams-stream-pending, .pams-stream-char')).toHaveCount(0)
  await expect(page.locator('.lingsi-status-sweep')).toHaveText('正在推理…')
  await expect(reply).toBeHidden()

  await emit(2, 'THINKING_DELTA', { round: 0, text: secondSummary })
  await expect(reasoning).toHaveText(firstSummary + secondSummary)
  await expect(reasoning.locator('.pams-stream-pending, .pams-stream-char')).toHaveCount(0)
  await expect(reply).toBeHidden()

  await emit(3, 'MESSAGE_DELTA', { round: 0, text: '已找到活动资料。' })
  await expect(reply).toBeVisible()
  await expect(reply).toHaveText('已找到活动资料。')
  await expect(page.locator('.lingsi-status-sweep')).toHaveText('正在生成结果…')

  await emit(4, 'MESSAGE_DELTA', { round: 0, text: '接下来可以核对归档要求。' })
  await expect(reply).toHaveText(finalReply)
  await expect(status).toHaveText('进行中')

  complete = true
  await emit(5, 'MESSAGE_DONE', { messageId: 20, reply: finalReply })
  await expect(status).toHaveText('已完成')
  await expect(status.locator('svg')).toHaveAttribute('aria-hidden', 'true')
  expect(await status.locator('svg').innerHTML()).not.toBe(runningIcon)
  await expect(reply).toHaveText(finalReply)
})

test('输出期间侧栏保持可用，切回原任务后继续显示同一轮输出', async ({ page }) => {
  const { agentModule, errors } = await setup(page)
  const first = task(page, '准备培训班策划初稿')
  const second = task(page, '查询归档要求')
  const list = page.locator('.lingsi-sider-list')
  const reply = page.locator('.lingsi-reply').last()
  const streamId = 'switching-turn'
  let requestId = ''
  let completed = false
  let refreshCount = 0
  let releaseRefresh!: () => void
  const refreshPending = new Promise<void>(resolve => { releaseRefresh = resolve })
  const finalMessage = { id: 201, role: 'ASSISTANT', streamId, content: '原任务已继续运行并完成。' }

  await first.click()
  await expect(reply).toContainText('已整理初稿')
  await expect(page.locator('.agent-content-inner')).toHaveCSS('animation-name', 'none')
  await second.hover()
  const hover = await second.locator('..').evaluate(row => getComputedStyle(row).backgroundColor)
  const selected = await first.locator('..').evaluate(row => getComputedStyle(row).backgroundColor)
  await expect(page.getByRole('button', { name: '全部', exact: true })).toHaveCSS('background-color', selected)
  expect(hover).toBe('rgb(240, 240, 238)')
  expect(selected).not.toBe(hover)
  await expect(first.locator('..')).toHaveCSS('box-shadow', 'none')
  await page.getByRole('button', { name: '已完成', exact: true }).hover()
  await expect(page.getByRole('button', { name: '已完成', exact: true })).toHaveCSS('background-color', hover)

  await page.route('**/api/agent/chat', route => {
    requestId = route.request().postDataJSON().requestId
    return route.fulfill({ json: { code: 200, data: { accepted: true, requestId, streamId } } })
  })
  await page.route('**/api/agent/requests/*', route => route.fulfill({ json: { code: 200, data: {
    requestId, streamId, conversationId: 1, status: completed ? 'SUCCESS' : 'RUNNING', cancelled: false,
    message: completed ? finalMessage : null,
  } } }))
  await page.route(`**/api/agent/streams/${streamId}/events`, route => {
    const delta = { streamId, seq: 1, ts: 1, type: 'MESSAGE_DELTA', payload: { requestId, round: 0, text: '正在核对活动材料。' } }
    return route.fulfill({ contentType: 'text/event-stream', body: `id:1\nevent:MESSAGE_DELTA\ndata:${JSON.stringify(delta)}\n\n` })
  })
  await page.route(url => url.pathname === '/api/agent/conversations/1/messages', route => route.fulfill({ json: { code: 200, data: {
    records: [
      { id: 200, role: 'USER', content: '核对活动材料', streamId, activeRequestId: completed ? undefined : requestId },
      ...(completed ? [finalMessage] : []),
    ],
  } } }))
  await page.route(url => url.pathname === '/api/agent/conversations', async route => {
    refreshCount++
    await refreshPending
    await route.fallback()
  })

  const editor = page.getByRole('textbox', { name: '任务内容' })
  await editor.fill('核对活动材料')
  await editor.press('Enter')
  await expect(reply).toHaveText('正在核对活动材料。')
  await expect(page.getByRole('button', { name: '停止任务' })).toBeEnabled()

  const secondBeforeRefresh = (await second.elementHandle())!
  try {
    await page.evaluate(async url => {
      const { useAgentStore } = await import(url)
      useAgentStore.getState().applyTaskDone({ runId: 999, conversationId: 3 })
    }, agentModule())
    await expect.poll(() => refreshCount).toBe(1)
    await expect(list.locator('.lingsi-sider-loading')).toHaveCount(0)
    await second.click()
    await expect(second).toHaveAttribute('aria-current', 'page')
    await expect(reply).toContainText('需要归档策划')
    expect(await secondBeforeRefresh.evaluate(element => element.isConnected)).toBe(true)

    await first.click()
    await expect(reply).toHaveText('正在核对活动材料。')
    await expect(page.getByRole('button', { name: '停止任务' })).toBeEnabled()

    await page.setViewportSize({ width: 390, height: 844 })
    await page.getByRole('button', { name: '打开任务列表' }).click()
    await second.click()
    await expect(list).toBeHidden()
    await expect(reply).toContainText('需要归档策划')

    completed = true
    await page.evaluate(async ({ url, streamId, requestId }) => {
      const { useAgentStore } = await import(url)
      useAgentStore.getState().applyStreamEvent({ streamId, seq: 2, ts: 2, type: 'MESSAGE_DONE', payload: { requestId, messageId: 201 } })
    }, { url: agentModule(), streamId, requestId })
    await expect.poll(() => refreshCount).toBe(2)
    await expect(reply).toContainText('需要归档策划')
  } finally {
    releaseRefresh()
  }

  await page.getByRole('button', { name: '打开任务列表' }).click()
  await first.click()
  await expect(reply).toHaveText(finalMessage.content)
  expect(errors).toEqual([])
})

test('工具记录按调用显示真实文件名，确认后用回执更新状态', async ({ page }) => {
  await setup(page)
  await page.route(url => url.pathname === '/api/agent/conversations/2/messages', route => route.fulfill({ json: { code: 200, data: {
    records: [
      { id: 19, role: 'USER', content: '先检索资料，再保存策划书。' },
      { id: 20, role: 'ASSISTANT', streamId: 'file-actions', content: '资料已检索，修订草稿已保存。', toolCalls: [
        { tool: 'searchMaterials', label: '材料检索', status: 'OK', argsJson: '{"limit":10}',
          resultSummary: '匹配到 4 项材料', targets: ['活动策划书.docx', '会议记录.pdf', '签到名单.xlsx', '活动总结.docx'] },
        { tool: 'readMaterialDocument', label: '读取材料正文', status: 'OK', targets: ['活动策划书.docx'] },
        { tool: 'preparePlanRevision', label: '准备策划书修订', status: 'OK', actionStatus: 'PENDING_CONFIRM', actionTaskId: 22 },
      ], taskResult: { status: 'SUCCESS', taskId: 22, artifacts: [
        { entityType: 'plan', entityId: 55, name: '修订草稿', fileName: '策划书修订草稿.docx' },
      ] } },
    ], total: 2,
  } } }))
  await task(page, '查询归档要求').click()
  await page.getByRole('button', { name: /执行过程/ }).click()
  const search = page.locator('.lingsi-tl-item').filter({ hasText: '材料检索' })
  const read = page.locator('.lingsi-tl-item').filter({ hasText: '读取材料正文' })
  const write = page.locator('.lingsi-tl-item').filter({ hasText: '准备策划书修订' })
  await expect(search).toContainText('匹配到 4 项材料')
  await expect(search.getByText('活动策划书.docx')).toBeVisible()
  await expect(search.getByText('活动总结.docx')).toHaveCount(0)
  await search.getByRole('button', { name: '查看其余 1 项' }).click()
  await expect(search.getByText('活动总结.docx')).toBeVisible()
  await expect(read.getByText('活动策划书.docx')).toBeVisible()
  await expect(write).toContainText('已执行')
  await expect(write.getByText('策划书修订草稿.docx')).toBeVisible()
  await expect(page.getByText('查看入参')).toHaveCount(0)
  await expect(page.locator('.lingsi-process pre')).toHaveCount(0)
  await page.setViewportSize({ width: 390, height: 844 })
  await expect(write.getByText('策划书修订草稿.docx')).toBeVisible()
})

test('后台受理后显示文字扫光，刷新会话后恢复推理摘要和最终答复', async ({ page }) => {
  await setup(page)
  await page.emulateMedia({ reducedMotion: 'no-preference' })
  let requestId = ''
  let submissions = 0
  let complete = false
  const streamId = 'background-turn'
  await page.route('**/api/agent/chat', async route => {
    submissions += 1
    const body = route.request().postDataJSON()
    expect(body.background).toBe(true)
    requestId = body.requestId
    await route.fulfill({ json: { code: 200, data: { accepted: true, requestId, streamId } } })
  })
  await page.route('**/api/agent/requests/*', route => route.fulfill({ json: { code: 200, data: {
    requestId, streamId, conversationId: 1, status: complete ? 'SUCCESS' : 'RUNNING', cancelled: false,
    message: complete ? { id: 20, role: 'ASSISTANT', streamId, provider: 'openai_responses', content: '后台任务已完成。',
      thinking: [{ round: 0, text: '先核对活动信息，再整理执行清单。' }] } : null,
  } } }))
  await page.route('**/api/agent/streams/*', route => route.fulfill({ json: { code: 200, data: { streamId, events: [] } } }))
  await page.route(url => url.pathname === '/api/agent/conversations/1/messages', route => route.fulfill({ json: { code: 200, data: {
    records: [{ id: 19, role: 'USER', content: '请核对活动信息。', streamId, activeRequestId: requestId }], total: 1,
  } } }))
  const editor = page.getByRole('textbox', { name: '任务内容' })
  await editor.fill('请核对活动信息。')
  await editor.press('Enter')
  const status = page.locator('.lingsi-status-sweep')
  await expect(status).toBeVisible()
  await expect(status).toHaveText('正在执行…')
  await expect(status).toHaveCSS('animation-name', 'lingsi-status-sweep')
  const highlightPosition = async (progress: number) => {
    await status.evaluate((element, position) => {
      const [animation] = element.getAnimations()
      animation.pause()
      animation.currentTime = Number(animation.effect!.getComputedTiming().duration) * position
    }, progress)
    const png = await status.screenshot({ scale: 'css' })
    // Measure the blue pixels in the rendered text, including their horizontal position.
    return page.evaluate(async (base64) => {
      const response = await fetch(`data:image/png;base64,${base64}`)
      const bitmap = await createImageBitmap(await response.blob())
      const { width, height } = bitmap
      const context = new OffscreenCanvas(width, height).getContext('2d')!
      context.drawImage(bitmap, 0, 0)
      const { data } = context.getImageData(0, 0, width, height)
      let count = 0
      let position = 0
      for (let offset = 0; offset < data.length; offset += 4) {
        if (data[offset + 2] - data[offset] > 75 && data[offset + 2] - data[offset + 1] > 35) {
          count++
          position += (offset / 4) % width
        }
      }
      return { count, position: position / Math.max(count, 1) / width }
    }, png.toString('base64'))
  }
  for (const theme of ['light', 'dark']) {
    await page.locator('html').evaluate((element, value) => element.setAttribute('data-theme', value), theme)
    const left = await highlightPosition(0.3)
    const right = await highlightPosition(0.7)
    expect(left.count).toBeGreaterThan(5)
    expect(right.count).toBeGreaterThan(5)
    expect(right.position - left.position).toBeGreaterThan(0.25)
  }
  await expect.poll(() => requestId).not.toBe('')
  await page.reload()
  await task(page, '准备培训班策划初稿').click()
  await expect(status).toBeVisible()
  expect(submissions).toBe(1)
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await expect(status).toHaveCSS('animation-name', 'none')
  await page.setViewportSize({ width: 390, height: 844 })
  await expect(status).toBeVisible()
  await expect(page.locator('.lingsi-cursor')).toHaveCount(0)
  complete = true
  await expect(page.locator('.lingsi-reply')).toHaveText('后台任务已完成。')
  await expect(status).toHaveCount(0)
  const process = page.getByRole('button', { name: /执行过程/ })
  if (await process.getAttribute('aria-expanded') === 'false') await process.click()
  await expect(page.locator('.lingsi-tl-label')).toHaveText('先核对活动信息，再整理执行清单。')
})

test('运行中可补充指令，失败重试保留文本和请求标识', async ({page}) => {
  const {agentModule,errors}=await setup(page)
  const submissions:{ inputId:string; text:string }[]=[]
  await page.route('**/api/agent/requests/steering-test/instructions',async route=>{
    submissions.push(route.request().postDataJSON())
    await route.fulfill({json:submissions.length===1
      ? {code:409,message:'暂时无法接收'}
      : {code:200,data:{position:1}}})
  })
  await page.evaluate(async source=>{
    const {useAgentStore}=await import(source)
    useAgentStore.setState({thinking:true,activeRequestId:'steering-test',mode:'standard'})
  },agentModule())
  const editor=page.getByRole('textbox',{name:'任务内容'})
  await editor.fill('先暂停查询，改为整理现有资料')
  await editor.press('Enter')
  await expect(page.getByText('暂未确认收到指令。输入已保留，可重试或在任务结束后发送。')).toBeVisible()
  await expect(editor).toHaveValue('先暂停查询，改为整理现有资料')
  await expect(page.getByRole('button',{name:'停止任务'})).toBeVisible()
  await page.getByRole('button',{name:'发送补充指令'}).click()
  await expect(editor).toHaveValue('')
  await expect(page.getByText('已收到补充指令，将在下一执行边界处理。')).toBeVisible()
  expect(submissions).toHaveLength(2)
  expect(submissions[0]).toEqual(submissions[1])
  expect(errors).toEqual([])
})

test('实时协作到快照与刷新始终使用同一概览', async ({page}) => {
  const {agentModule,errors}=await setup(page)
  await task(page,'准备培训班策划初稿').click()
  await expect(page.locator('.lingsi-plan')).toBeVisible()
  const run={id:910,streamId:'live-overview',conversationId:1,stateVersion:5,status:'WAITING_CONFIRM',actions:[],nodes:[
    {id:1,workItemId:31,agent:'planning',task:'整理策划初稿',status:'WAITING_CONFIRM',dependsOn:[],revision:1,attempt:1},
  ]}
  await page.route('**/api/agent/requests/live-request',route=>route.fulfill({json:{code:200,data:{requestId:'live-request',streamId:'live-overview',conversationId:1,status:'WAITING_CONFIRM',cancelled:false,run}}}))
  await page.evaluate(async source=>{
    const {useAgentStore}=await import(source)
    useAgentStore.setState((s:{outcomes:object[]})=>({activeRequestId:'live-request',activeStreamId:'live-overview',thinking:true,timeline:[],outcomes:s.outcomes.map((o,index)=>index===s.outcomes.length-1?{...o,run:undefined,requestId:'live-request',streamId:'live-overview',streaming:true,plan:null,reply:''}:o)}))
    useAgentStore.getState().applyStreamEvent({streamId:'live-overview',seq:1,type:'AGENT_START',ts:1,payload:{agent:'planning',displayName:'策划专家',requestId:'live-request'}})
  },agentModule())
  const overview=page.getByRole('region',{name:'协作概览'})
  await expect(overview).toContainText('已收到 1 项执行记录')
  await expect(page.locator('.lingsi-team')).toHaveCount(0)
  await overview.evaluate(el=>el.setAttribute('data-live-shell','retained'))
  await overview.getByRole('button',{name:/协作进展/}).click()
  await page.evaluate(async source=>{
    const {useAgentStore}=await import(source)
    useAgentStore.getState().applyTaskDone({type:'AGENT_RUN_UPDATED',runId:910,streamId:'live-overview',conversationId:1})
  },agentModule())
  await expect(overview).toContainText('0/1')
  await expect(overview).toHaveAttribute('data-live-shell','retained')
  await expect(overview.getByRole('button',{name:/协作进展/})).toHaveAttribute('aria-expanded','false')
  await expect(page.locator('.lingsi-team')).toHaveCount(0)
  await page.route('**/api/agent/conversations/1/messages**',route=>route.fulfill({json:{code:200,data:{records:[{id:1,role:'USER',content:'准备策划'},{id:2,role:'ASSISTANT',content:'请核对初稿',run,streamId:'live-overview',toolCalls:[],references:[],artifacts:[]}],total:2}}}))
  await page.reload()
  await task(page,'准备培训班策划初稿').click()
  await expect(overview).toContainText('0/1')
  await expect(overview).toContainText('整理策划初稿')
  await expect(page.locator('.lingsi-team')).toHaveCount(0)
  expect(errors).toEqual([])
})

for (const width of [1440,768,390]) test(`协作概览呈现分工与依赖 ${width}`, async ({page}) => {
  const {agentModule,errors} = await setup(page)
  await task(page,'准备培训班策划初稿').click()
  await expect(page.locator('.lingsi-plan')).toBeVisible()
  await page.evaluate(async source => {
    const {useAgentStore} = await import(source)
    const run = {id:810,streamId:'overview',conversationId:1,status:'WAITING_CONFIRM',actions:[],nodes:[
      {id:1,workItemId:21,agent:'retrieval',task:'检索往期培训班策划与归档要求',status:'SUCCESS',dependsOn:[],revision:1,attempt:1},
      {id:2,workItemId:22,agent:'planning',task:'整理培训班策划初稿',status:'WAITING_CONFIRM',dependsOn:[1],revision:1,attempt:1},
      {id:3,workItemId:23,agent:'scheduling',task:'核对会务人员与值班时段',status:'RUNNING',dependsOn:[],revision:1,attempt:1},
      {id:4,workItemId:24,agent:'reviewer',task:'检查策划内容与任务要求是否一致',status:'QUEUED',dependsOn:[2,3],revision:1,attempt:0},
    ]}
    useAgentStore.setState((s:{outcomes:object[]})=>({outcomes:s.outcomes.map((o,index)=>index===s.outcomes.length-1?{
      ...o,run,plan:null,reply:'## 培训班筹备进展\n\n已找到往期策划与归档要求，并整理了本期策划初稿。\n\n- **策划初稿**：等待你确认后保存。\n- **会务排班**：正在核对人员与时段。\n- **内容审查**：将在前置任务完成后开始。',
    }:o)}))
  },agentModule())
  await page.setViewportSize({width,height:1000})
  if(width===390)await page.getByRole('button',{name:'切换深色'}).click()
  const overview=page.getByRole('region',{name:'协作概览'})
  await overview.scrollIntoViewIfNeeded()
  await expect(page.locator('.lingsi-status-chip')).toHaveText('待确认')
  await expect(overview).toContainText('1/4')
  await expect(overview).toContainText('等待前置任务：整理培训班策划初稿、核对会务人员与值班时段')
  await expect(overview).toContainText('等待上游')
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=window.innerWidth)).toBe(true)
  await page.screenshot({path:resolve(output,`collaboration-overview-${width}.png`),animations:'disabled'})
  await overview.getByRole('button',{name:/查看待处理事项/}).click()
  await expect(page.locator('.lingsi-work-target')).toBeFocused()
  await expect(page.locator('.lingsi-work-items>details')).toHaveAttribute('open','')
  expect(errors).toEqual([])
})
/** 运行模式是自建下拉（非原生 select）：点触发器展开，再点选项 */
const pickMode=async(page:Page,label:string)=>{await page.getByRole('combobox',{name:'运行模式'}).click();await page.getByRole('option',{name:label,exact:true}).click()}

for (const dark of [false, true]) test(`输入区交互配色跟随系统主题（${dark ? '深色' : '浅色'}）`, async ({page}) => {
  const {agentModule, errors} = await setup(page)
  if (dark) await page.getByRole('button', {name:'切换深色'}).click()
  const capture = async (state:string) => {
    const bounds = (await page.locator('.lingsi-composer').boundingBox())!
    const y = Math.max(0, bounds.y - 130)
    await page.screenshot({path:resolve(output, `hover-${state}-${dark ? 'dark' : 'light'}.png`), animations:'disabled',
      clip:{x:bounds.x, y, width:bounds.width, height:bounds.y + bounds.height - y}})
  }
  const palette = await page.evaluate(() => {
    const probe = document.createElement('span')
    document.body.appendChild(probe)
    const values = Object.fromEntries(['soft-strong', 'canvas-elevated', 'text-primary', 'text-tertiary', 'brand-hover'].map(name => {
      probe.style.backgroundColor = `var(--${name})`
      return [name, getComputedStyle(probe).backgroundColor]
    }))
    probe.remove()
    return values
  })
  const contrast = (locator: Locator) => locator.evaluate(el => {
    const luminance = (color:string) => {
      const rgb = color.match(/[\d.]+/g)!.slice(0, 3).map(Number).map(value => {
        const channel = value / 255
        return channel <= .04045 ? channel / 12.92 : ((channel + .055) / 1.055) ** 2.4
      })
      return rgb[0] * .2126 + rgb[1] * .7152 + rgb[2] * .0722
    }
    const style = getComputedStyle(el)
    const a = luminance(style.color), b = luminance(style.backgroundColor)
    return (Math.max(a, b) + .05) / (Math.min(a, b) + .05)
  })
  const context = page.getByRole('button', {name:'附加上下文', exact:true})
  await context.hover()
  const tooltip = page.getByRole('tooltip', {name:'附加活动作为上下文', exact:true})
  await expect(tooltip).toBeVisible()
  expect(await contrast(tooltip)).toBeGreaterThanOrEqual(4.5)
  await expect(tooltip).toHaveCSS('background-color', palette['canvas-elevated'])
  await expect(tooltip).toHaveCSS('color', palette['text-primary'])
  await expect(context).toHaveCSS('background-color', palette['soft-strong'])
  await capture('tooltip')
  const mode = page.getByRole('combobox', {name:'运行模式'})
  await mode.hover()
  await expect(mode).toHaveCSS('background-color', palette['soft-strong'])
  await mode.click()
  await page.getByRole('option', {name:'只读模式', exact:true}).hover()
  await expect(page.getByRole('option', {name:'只读模式', exact:true})).toHaveCSS('background-color', palette['soft-strong'])
  await capture('mode')
  await mode.press('Escape')
  await page.locator('.lingsi-v6-collab').hover()
  await expect(page.locator('.lingsi-v6-collab')).toHaveCSS('background-color', palette['soft-strong'])
  await expect(page.locator('.lingsi-collab-switch')).toHaveCSS('background-color', palette['brand-hover'])
  await capture('collab')
  await page.getByRole('checkbox', {name:'自动协作'}).uncheck()
  await expect(page.locator('.lingsi-collab-switch')).toHaveCSS('background-color', palette['text-tertiary'])
  await page.getByRole('checkbox', {name:'自动协作'}).check()
  await page.evaluate(async source => {
    const {useAgentStore} = await import(source)
    useAgentStore.setState({pendingRefs:[{type:'activity', id:1, label:'培训班'}]})
  }, agentModule())
  const remove = page.locator('.lingsi-ref-chip-x')
  await remove.hover()
  await expect(remove).toHaveCSS('background-color', palette['soft-strong'])
  await expect(remove).toHaveCSS('color', palette['text-primary'])
  await remove.click()
  await page.getByRole('textbox', {name:'任务内容'}).fill('检查发送状态')
  await page.getByRole('button', {name:'发送任务', exact:true}).hover()
  await expect(page.getByRole('button', {name:'发送任务', exact:true})).toHaveCSS('background-color', palette['brand-hover'])
  await page.evaluate(async source => {
    const {useAgentStore} = await import(source)
    useAgentStore.setState({thinking:true, activeRequestId:'hover-state-request'})
  }, agentModule())
  const stop = page.getByRole('button', {name:'停止任务', exact:true})
  await stop.hover()
  expect(await contrast(stop)).toBeGreaterThanOrEqual(4.5)
  await expect(stop).toHaveCSS('background-color', palette['soft-strong'])
  await expect(stop).toHaveCSS('color', palette['text-primary'])
  await capture('stop')
  await mode.hover()
  await expect(mode).toBeDisabled()
  await expect(mode).toHaveCSS('background-color', 'rgba(0, 0, 0, 0)')
  await page.locator('.lingsi-v6-collab').hover()
  await expect(page.getByRole('checkbox', {name:'自动协作'})).toBeDisabled()
  await expect(page.locator('.lingsi-v6-collab')).toHaveCSS('background-color', 'rgba(0, 0, 0, 0)')
  expect(errors).toEqual([])
})

for (const phone of [false, true]) for (const dark of [false, true]) test(`输入区改版：模式、协作与上下文可用（${phone ? '手机' : '桌面'}${dark ? '深色' : '浅色'}）`, async ({page}) => {
  await page.setViewportSize(phone ? {width:390, height:844} : {width:1600, height:1000})
  const {requests, errors} = await setup(page)
  if (dark) await page.getByRole('button', {name:'切换深色'}).click()
  if (phone) await page.getByRole('button', {name:'打开任务列表'}).click()
  await task(page, '查询归档要求').click()
  const composer = page.locator('.lingsi-composer')
  const input = page.getByRole('textbox', {name:'任务内容'})
  const collab = page.getByRole('checkbox', {name:'自动协作'})
  await expect(page.getByRole('button', {name:'发送任务', exact:true})).toBeDisabled()
  await expect(collab).toBeChecked()
  await collab.uncheck()
  await pickMode(page, '只读模式')
  await expect(collab).toBeDisabled()
  await pickMode(page, '资料问答')
  await expect(input).toHaveAttribute('placeholder', /资料问题/)
  await pickMode(page, '标准模式')
  await expect(collab).not.toBeChecked()
  await collab.check()
  const theme = dark ? 'dark' : 'light'
  const device = phone ? 'phone' : 'desktop'
  await page.getByRole('heading', {name:'查询归档要求', exact:true}).click()
  await composer.screenshot({path:resolve(output, `composer-${device}-${theme}-empty.png`), animations:'disabled'})
  await page.getByRole('button', {name:'附加上下文', exact:true}).click()
  await page.locator('.lingsi-ref-picker .ant-select').click()
  await page.getByText('第四十期培训班（ID 1）', {exact:true}).click()
  await page.getByRole('button', {name:'附加上下文', exact:true}).click()
  await input.click()
  await input.fill('参考培训班的已有资料，整理活动筹备清单。')
  await input.press('Shift+Enter')
  await input.pressSequentially('时间和人员信息请保留待补，先让我核对。')
  await expect(input).toHaveValue(/清单。\n时间/)
  expect(requests.filter(r => r.path === '/api/agent/chat')).toHaveLength(0)
  await expect(page.locator('.lingsi-ref-chip')).toContainText('第四十期培训班')
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await composer.screenshot({path:resolve(output, `composer-${device}-${theme}-filled.png`), animations:'disabled'})
  await page.screenshot({path:resolve(output, `composer-${device}-${theme}-page.png`), animations:'disabled'})
  await input.press('Enter')
  await expect(page.getByRole('button', {name:'发送任务', exact:true})).toBeVisible()
  const body = requests.find(r => r.path === '/api/agent/chat')?.body
  expect(body).toMatchObject({mode:'standard', collab:true, refs:[{type:'activity', id:1, label:'第四十期培训班'}]})
  await expect(page.locator('.lingsi-ref-chip')).toHaveCount(0)
  await expect(input).toHaveValue('')
  if (phone) {
    await page.setViewportSize({width:320, height:720})
    expect(await composer.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
    await expect(page.getByRole('button', {name:'发送任务', exact:true})).toBeInViewport()
  } else {
    await page.setViewportSize({width:1280, height:900})
    await task(page, '准备培训班策划初稿').click()
    await page.getByRole('button', {name:'预览工作成果', exact:true}).click()
    await expect(page.locator('.lingsi-v6-panel')).toBeVisible()
    expect(await composer.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
    await expect(page.getByRole('button', {name:'发送任务', exact:true})).toBeInViewport()
    await composer.screenshot({path:resolve(output, `composer-preview-${theme}.png`), animations:'disabled'})
  }
  expect(errors).toEqual([])
})

for (const trigger of ['button', 'enter'] as const) test(`普通 HTTP 环境下通过${trigger === 'button' ? '按钮' : '回车'}连续发送消息`, async ({page}) => {
  // HTTP LAN deployments expose getRandomValues, but not randomUUID.
  await page.addInitScript(() => {
    Object.defineProperty(window.crypto, 'randomUUID', { configurable: true, value: undefined })
  })
  const {requests, errors} = await setup(page)
  const input = page.locator('.lingsi-composer-ta')
  for (const text of ['查询近期活动', '继续查询活动材料']) {
    await input.fill(text)
    if (trigger === 'button') await page.getByRole('button', {name:'发送任务', exact:true}).click()
    else await input.press('Enter')
    await expect(page.locator('.lingsi-user-bubble').filter({hasText:text})).toBeVisible()
    await expect(page.getByRole('button', {name:'发送任务', exact:true})).toBeVisible()
    await expect(input).toHaveValue('')
  }
  const chats = requests.filter(r => r.path === '/api/agent/chat')
  expect(chats).toHaveLength(2)
  expect(chats.map(r => r.body.message)).toEqual(['查询近期活动', '继续查询活动材料'])
  for (const {body} of chats) expect(body.requestId).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i)
  expect(chats[0].body.requestId).not.toBe(chats[1].body.requestId)
  expect(chats[1].body.conversationId).toBe(1)
  expect(errors).toEqual([])
})

for(const compact of [false,true])test(`协作清单独立确认、续跑及刷新恢复（${compact?'手机深色':'桌面浅色'}）`,async({page})=>{
  const {errors}=await setup(page)
  if(compact) {
    await page.getByRole('button',{name:'切换深色'}).click()
    await page.setViewportSize({width:390,height:844})
    await page.getByRole('button',{name:'打开任务列表'}).click()
  }
  const actions=[10,11].map(id=>({id,runId:80,workItemId:id,revision:1,toolName:'draftPlanSections',status:'PENDING_CONFIRM',summary:`独立任务${id}`,plan:{...plan,planId:id,summary:`独立任务${id}`},reversible:true,artifacts:[]}))
  const run=()=>({id:80,streamId:'durable-run',conversationId:1,status:actions.every(a=>a.status==='SUCCESS')?'SUCCESS':'WAITING_CONFIRM',
    nodes:actions.map((a,index)=>({id:index+1,workItemId:a.id,agent:index?'writing':'planning',task:`准备任务${index+1}`,status:a.status==='SUCCESS'?'SUCCESS':'WAITING_CONFIRM',dependsOn:[],revision:1,attempt:1})),actions})
  const confirmed:number[]=[]
  await page.route('**/api/agent/**',async route=>{
    const path=new URL(route.request().url()).pathname
    let data:unknown
    if(path==='/api/agent/conversations/1/messages')data={records:[{id:90,role:'USER',content:'分别准备两项任务'},{id:91,role:'ASSISTANT',content:'请分别核对两项预览。',run:run(),streamId:'durable-run',executionState:run().status,references:[],toolCalls:[],artifacts:[]}],total:2}
    else if(path==='/api/agent/team/runs/80')data=run()
    else if(/\/api\/agent\/tasks\/(10|11)\/confirm/.test(path)) {
      const id=Number(path.split('/')[4]);confirmed.push(id)
      const action=actions.find(a=>a.id===id)!; action.status='SUCCESS'
      data={...action,result:{message:'已保存'},executionState:run().status}
    } else return route.fallback()
    await route.fulfill({json:{code:200,data}})
  })
  await task(page,'准备培训班策划初稿').click()
  await expect(page.locator('.lingsi-plan')).toHaveCount(2)
  await page.locator('.lingsi-plan').first().getByRole('button',{name:/使用 Agent 生成的版本/}).click()
  await expect(page.locator('.lingsi-plan')).toHaveCount(1)
  await expect(page.locator('.lingsi-plan')).toContainText('独立任务11')
  await page.reload()
  if(compact) {
    await page.getByRole('button',{name:'切换深色'}).click()
    await page.getByRole('button',{name:'打开任务列表'}).click()
  }
  await task(page,'准备培训班策划初稿').click()
  await expect(page.locator('.lingsi-plan')).toHaveCount(1)
  await page.locator('.lingsi-plan').getByRole('button',{name:/使用 Agent 生成的版本/}).click()
  await expect(page.locator('.lingsi-plan')).toHaveCount(0)
  await expect(page.locator('.lingsi-work-items>details>summary')).toContainText('2/2 步完成')
  if(compact)await expect(page.locator('html')).toHaveAttribute('data-theme','dark')
  await page.locator('.lingsi-work-items>details>summary').click()
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true)
  await page.screenshot({path:resolve(output,`s2-durable-tasks-${compact?'dark-mobile':'light'}.png`),fullPage:true})
  expect(confirmed).toEqual([10,11]);expect(errors).toEqual([])
})

test('成果深链接定位指定稿件、材料与公告', async ({page}) => {
  const {errors}=await setup(page)
  await page.route('**/api/articles/91',route=>route.fulfill({json:{code:200,data:{
    id:91,title:'指定成果稿件',summary:'核对指定记录',content:'<p>指定稿件正文</p>',articleType:'REPORT',status:'DRAFT',
    activityId:1,activityName:'培训班',authorId:1,imageUrls:[],coverUrl:'',createdAt:null,updatedAt:null,
  }}}))
  await page.goto('/content/articles?id=91')
  await expect(page.getByRole('dialog')).toContainText('指定成果稿件')
  await page.route('**/api/materials/92',route=>route.fulfill({json:{code:200,data:{
    id:92,name:'指定成果材料',bizType:'PLAN',activityId:1,deptId:1,uploaderId:1,tag:'',description:'待核对材料',fileId:null,originFilename:null,createdAt:'2026-10-24',
  }}}))
  await page.goto('/archive/materials?id=92')
  await expect(page.getByRole('dialog')).toContainText('指定成果材料')
  await page.route('**/api/announcements',route=>route.fulfill({json:{code:200,data:[{
    id:93,title:'指定成果公告',content:'指定公告正文',publisherId:1,publishTime:null,createdAt:'2026-10-24',
  }]}}))
  await page.goto('/archive/announcements?id=93')
  await expect(page.getByRole('dialog')).toContainText('指定成果公告')
  expect(errors).toEqual([])
})

for(const phone of [false,true])test(`生成中离开底部显示动态返回按钮，点击跟随输出并尊重手动上翻（${phone?'手机深色':'桌面浅色'}）`,async({page})=>{
  if(phone)await page.setViewportSize({width:390,height:844})
  await page.emulateMedia({reducedMotion:'no-preference'})
  const {agentModule,errors}=await setup(page)
  if(phone){
    await page.getByRole('button',{name:'切换深色'}).click()
    await page.getByRole('button',{name:'打开任务列表'}).click()
  }
  await task(page,'查询归档要求').click()
  await expect(page.locator('.lingsi-reply')).toContainText('需要归档策划')
  const button=page.getByRole('button',{name:'回到底部',exact:true})
  await expect(button).toHaveCount(0)
  await page.evaluate(async source=>{
    const {useAgentStore}=await import(source)
    useAgentStore.setState((s:{outcomes:object[]})=>({thinking:true,activeStreamId:'scroll-indicator',outcomes:s.outcomes.map((o,index)=>index===s.outcomes.length-1?{
      ...o,streamId:'scroll-indicator',streaming:true,reply:'正在整理活动资料与审批要求。\n\n'.repeat(100)+'正在生成末段。',
    }:o)}))
  },agentModule())
  const scroll=page.locator('.lingsi-scroll')
  await expect(page.locator('.lingsi-reply')).toContainText('正在生成末段。')
  await scroll.evaluate(el=>el.scrollTo({top:0,behavior:'instant'}))
  await expect(button).toBeVisible()
  const box=await button.boundingBox(),composer=await page.locator('.lingsi-composer-box').boundingBox()
  expect(Math.abs(box!.x+box!.width/2-composer!.x-composer!.width/2)).toBeLessThan(1)
  expect(composer!.y-(box!.y+box!.height)).toBeGreaterThanOrEqual(8)
  expect(box!.width).toBe(48)
  const ring=button.locator('.lingsi-scroll-bottom-progress')
  expect(await ring.evaluate(el=>getComputedStyle(el).animationName)).toBe('lingsi-bottom-progress')
  await expect.poll(()=>ring.evaluate(el=>el.getAnimations().some(animation=>Number(animation.currentTime)>0))).toBe(true)
  await page.screenshot({path:resolve(output,phone?'scroll-indicator-dark-phone.png':'scroll-indicator-light-desktop.png')})
  if(phone){
    await page.emulateMedia({reducedMotion:'reduce'})
    await expect.poll(()=>ring.evaluate(el=>getComputedStyle(el).animationName)).toBe('none')
    await button.focus();await page.keyboard.press('Enter')
  }else await button.click()
  const bottomGap=()=>scroll.evaluate(el=>el.scrollHeight-el.clientHeight-el.scrollTop)
  await expect.poll(bottomGap).toBeLessThan(2)
  await expect(button).toHaveCount(0)
  const append=()=>page.evaluate(async source=>{
    const {useAgentStore}=await import(source)
    useAgentStore.setState((s:{outcomes:{reply:string}[]})=>({outcomes:s.outcomes.map((o,index)=>index===s.outcomes.length-1?{...o,reply:o.reply+'\n\n继续追加审批材料。'.repeat(30)}:o)}))
  },agentModule())
  await append()
  await expect.poll(bottomGap).toBeLessThan(2)
  await scroll.hover();await page.mouse.wheel(0,-500)
  await expect(button).toBeVisible()
  const reading=await scroll.evaluate(el=>el.scrollTop)
  await append()
  await expect.poll(()=>scroll.evaluate((el,position)=>Math.abs(el.scrollTop-position),reading)).toBeLessThan(2)
  await expect(button).toBeVisible()
  if(phone)await page.evaluate(async source=>{
    const {useAgentStore}=await import(source)
    useAgentStore.getState().applyStreamEvent({streamId:'scroll-indicator',seq:99,type:'MESSAGE_DONE',ts:99,
      payload:{reply:useAgentStore.getState().outcomes.at(-1).reply,citations:[]}})
  },agentModule())
  else await page.getByRole('button',{name:'停止任务',exact:true}).click()
  await expect(button).toHaveCount(0)
  expect(errors).toEqual([])
})

for (const phone of [false,true]) test(`发送后新消息自动移到对话区上方，手动阅读不被打断（${phone?'手机减少动态效果':'桌面平滑滚动'}）`, async ({page})=>{
  if(phone)await page.setViewportSize({width:390,height:844})
  await page.emulateMedia({reducedMotion:phone?'reduce':'no-preference'})
  const {agentModule}=await setup(page)
  await page.route(url=>url.pathname==='/api/agent/conversations/2/messages',route=>route.fulfill({json:{code:200,data:{
    records:Array.from({length:8},(_,index)=>[
      {id:500+index*2,role:'USER',content:`历史提问${index}`},
      {id:501+index*2,role:'ASSISTANT',content:'核对活动资料并整理筹备事项。'.repeat(18),toolCalls:[],thinking:[],citations:[]},
    ]).flat(),total:16,
  }}}))
  if(phone)await page.getByRole('button',{name:'打开任务列表'}).click()
  await task(page,'查询归档要求').click()
  await expect(page.locator('.lingsi-user-quote')).toHaveCount(8)
  const scroll=page.locator('.lingsi-scroll')
  const historyBottomGap=()=>scroll.evaluate(el=>el.scrollHeight-el.clientHeight-el.scrollTop)
  await expect.poll(historyBottomGap).toBeLessThan(2)
  await scroll.evaluate(el=>el.scrollTo({top:0,behavior:'instant'}))
  const question='请继续核对最新的活动安排。\n'.repeat(6).trim()
  await page.locator('.lingsi-composer-ta').fill(question)
  await page.getByRole('button',{name:'发送任务',exact:true}).click()
  const anchored=page.locator('[data-scroll-anchor="true"]')
  await expect(anchored.locator('.lingsi-user-quote-text')).toHaveText(question)
  const distance=()=>anchored.evaluate(el=>{
    const scroller=el.closest('.lingsi-scroll')!
    return Math.abs(el.getBoundingClientRect().top-scroller.getBoundingClientRect().top-parseFloat(getComputedStyle(scroller).paddingTop))
  })
  await expect.poll(distance).toBeLessThan(2)
  await expect(anchored.locator('.lingsi-reply')).toContainText('已整理本次要求')
  await expect.poll(distance).toBeLessThan(2)
  expect(await scroll.evaluate(el=>el.scrollTop)).toBeGreaterThan(200)
  await scroll.evaluate(el=>el.scrollTo({top:0,behavior:'instant'}))
  await page.evaluate(async source=>{
    const {useAgentStore}=await import(source)
    useAgentStore.setState((s:{outcomes:{reply:string}[]})=>({outcomes:s.outcomes.map((o,index)=>index===s.outcomes.length-1?{...o,reply:o.reply+'追加验证文本。'.repeat(100)}:o)}))
  },agentModule())
  await expect(anchored.locator('.lingsi-reply')).toContainText('追加验证文本。')
  expect(await scroll.evaluate(el=>el.scrollTop)).toBe(0)
  await page.locator('.lingsi-composer-ta').fill('再补充一条要求。')
  await page.locator('.lingsi-composer-ta').press('Enter')
  await expect(anchored).toHaveCount(1)
  await expect(anchored.locator('.lingsi-user-quote-text')).toHaveText('再补充一条要求。')
  await expect.poll(distance).toBeLessThan(2)
  if(phone)await page.getByRole('button',{name:'打开任务列表'}).click()
  await task(page,'查询归档要求').click()
  await expect(page.locator('.lingsi-user-quote')).toHaveCount(8)
  await expect(anchored).toHaveCount(0)
  await expect.poll(historyBottomGap).toBeLessThan(2)
})

test('长回复流式输出只维护显现窗口，保留已显示节点', async ({ page }) => {
  const {agentModule}=await setup(page)
  await page.emulateMedia({reducedMotion:'no-preference'})
  await task(page,'查询归档要求').click()
  await expect(page.locator('.lingsi-reply')).toContainText('需要归档策划、签到与总结材料。')
  const metrics = await page.evaluate(async source => {
    const {useAgentStore} = await import(source)
    const state = useAgentStore.getState()
    const original = state.outcomes.at(-1).reply
    const root = document.querySelector('.lingsi-reply > span')!
    const first = root.firstChild
    let maxAnimations = 0, maxNodes = 0
    const frames:number[] = []
    let last = performance.now(), recording = true
    const frame = (now:number) => {
      frames.push(now-last); last=now
      maxAnimations=Math.max(maxAnimations,root.getAnimations({subtree:true}).length)
      maxNodes=Math.max(maxNodes,root.querySelectorAll('*').length)
      if(recording)requestAnimationFrame(frame)
    }
    requestAnimationFrame(frame)
    let reply = original+'\n\n'+('核对活动资料并整理筹备事项。'.repeat(120))
    for(let i=0;i<20;i++){
      reply+='追加内容。'
      useAgentStore.setState({outcomes:state.outcomes.map((o:object,index:number)=>index===state.outcomes.length-1?{...o,reply,streaming:true}:o)})
      await new Promise(resolve=>setTimeout(resolve,60))
    }
    recording=false
    frames.sort((a,b)=>a-b)
    return {maxAnimations,maxNodes,p95FrameMs:frames[Math.floor(frames.length*.95)],maxFrameMs:frames.at(-1),preserved:first===root.firstChild}
  },agentModule())
  console.log('stream-reveal-performance',JSON.stringify(metrics))
  expect(metrics.maxAnimations).toBeLessThanOrEqual(12)
  expect(metrics.maxNodes).toBeLessThan(40)
  expect(metrics.preserved).toBe(true)
})

test('实时推理共用连续队列，展开收起不会重播已显示的文字', async ({ page }) => {
  const {agentModule}=await setup(page)
  await page.emulateMedia({reducedMotion:'no-preference'})
  await task(page,'查询归档要求').click()
  await expect(page.locator('.lingsi-reply')).toContainText('需要归档策划、签到与总结材料。')
  const reasoning = '先核对活动资料，再整理筹备事项，最后确认需要补充的条件。'.repeat(8)
  await page.evaluate(async ({text,source}) => {
    const {useAgentStore} = await import(source)
    const state = useAgentStore.getState()
    useAgentStore.setState({thinking:true,activeStreamId:'reveal-queue',timeline:[{
      key:'queue-reasoning',seq:1,kind:'thinking',round:0,label:text.slice(0,42)+'…',detail:text,completed:false,ts:1,
    }],outcomes:state.outcomes.map((o:object,i:number)=>i===state.outcomes.length-1 ? {...o,reply:'',streamId:'reveal-queue',streaming:true}:o)})
  },{text:reasoning,source:agentModule()})
  const headline = page.locator('.lingsi-tl-think-head .lingsi-tl-label').first()
  const body = page.locator('.lingsi-tl-think-body')
  await expect(page.getByRole('button',{name:'收起摘要',exact:true})).toBeVisible()
  await expect(body.locator('.pams-stream-pending, .pams-stream-char')).toHaveCount(0)
  await page.evaluate(async source => {
    const {useAgentStore} = await import(source)
    useAgentStore.getState().applyStreamEvent({streamId:'reveal-queue',seq:2,type:'THINKING_DELTA',ts:2,payload:{round:0,text:'追加片段。'.repeat(60)}})
  },agentModule())
  // The appended chunk remains behind the first chunk, with no offscreen
  // per-character animations created for that distant part of the queue.
  await expect(body.locator('.pams-stream-pending')).toContainText('追加片段。')
  expect(await body.locator('.pams-stream-char').count()).toBeLessThanOrEqual(12)
  await page.getByRole('button',{name:'收起摘要',exact:true}).click()
  await expect(headline).toBeVisible()
  expect(await headline.evaluate(el=>getComputedStyle(el).opacity)).toBe('1')
  expect(await headline.evaluate(el=>el.firstChild?.nodeType)).toBe(3)
  await page.getByRole('button',{name:'展开摘要',exact:true}).click()
  expect(await body.evaluate(el=>el.firstElementChild?.firstChild?.nodeType)).toBe(3)

  // A real tool transition must finish the preceding reveal before its status
  // appears, rather than queueing the tool or answer behind an animation.
  await page.evaluate(async source => {
    const {useAgentStore}=await import(source)
    const apply=useAgentStore.getState().applyStreamEvent
    apply({streamId:'reveal-queue',seq:3,type:'THINKING_DELTA',ts:3,payload:{round:0,text:'即将核对。'.repeat(80)}})
    apply({streamId:'reveal-queue',seq:4,type:'TOOL_START',ts:4,payload:{tool:'queryActivityOverview',label:'核对活动资料'}})
  },agentModule())
  await expect(page.locator('.lingsi-tl-item').filter({hasText:'核对活动资料'})).toBeVisible()
  await expect(body.locator('.pams-stream-char, .pams-stream-pending')).toHaveCount(0)
  await page.evaluate(async source => {
    const {useAgentStore}=await import(source)
    const apply=useAgentStore.getState().applyStreamEvent
    apply({streamId:'reveal-queue',seq:5,type:'TOOL_END',ts:5,payload:{tool:'queryActivityOverview',status:'OK'}})
    apply({streamId:'reveal-queue',seq:6,type:'THINKING_DELTA',ts:6,payload:{round:1,text:'整理下一轮的资料与结论。'.repeat(60)}})
  },agentModule())
  await expect(page.locator('.lingsi-tl-row-think')).toHaveCount(2)
  const result = await page.evaluate(async source => {
    const {useAgentStore,flushStreamDeltas}=await import(source)
    useAgentStore.getState().applyStreamEvent({streamId:'reveal-queue',seq:7,type:'MESSAGE_DELTA',ts:7,payload:{round:1,text:'资料已核对，下面是本次结论。'}})
    flushStreamDeltas()
    return useAgentStore.getState().timeline.filter((item:{kind:string})=>item.kind==='thinking').every((item:{completed:boolean})=>item.completed)
  },agentModule())
  expect(result).toBe(true)
  await expect(page.locator('.lingsi-reply')).toContainText('资料已核对，下面是本次结论。')
  await expect(page.locator('.lingsi-process-head')).toContainText('正在生成结果')
  await expect(page.locator('.lingsi-tl-row-think .pams-stream-char, .lingsi-tl-row-think .pams-stream-pending')).toHaveCount(0)
})

test('推理折叠不露正文，展开后不重复摘要', async ({ page }) => {
  await setup(page)
  const reasoning = '先核对活动资料，再确认筹备条件，最后整理需要用户核对的事项。'.repeat(6)
  await page.route(url=>url.pathname==='/api/agent/conversations/2/messages', route=>route.fulfill({json:{code:200,data:{records:[
    {id:301,role:'USER',content:'请核对活动筹备资料。'},
    {id:302,role:'ASSISTANT',streamId:'reasoning-regression',content:'已核对，请补充活动时间。',thinking:[{round:0,text:reasoning,durationMs:1300}],toolCalls:[],references:[],citations:[]}
  ],total:2}}}))
  await task(page,'查询归档要求').click()
  await page.locator('.lingsi-process-head').click()
  const body = page.locator('.lingsi-tl-think-body')
  await expect(body).not.toBeVisible()
  await page.getByRole('button',{name:'展开摘要',exact:true}).click()
  await expect(body).toBeVisible()
  await expect(body).toHaveText(reasoning)
  await expect(page.locator('.lingsi-tl-think-head .lingsi-tl-label:visible')).toHaveText('推理摘要')
  await page.setViewportSize({width:390,height:844})
  await expect(body).toBeVisible()
  const box = await body.boundingBox()
  expect(box!.x+box!.width).toBeLessThanOrEqual(390)
  await page.screenshot({path:resolve(output,'reasoning-expanded-fixed.png'),animations:'disabled'})
  await page.getByRole('button',{name:'收起摘要',exact:true}).click()
  await expect(body).not.toBeVisible()
})

test('非连续角标与历史策划 JSON 片段可读并可打开', async ({ page }) => {
  await setup(page)
  await page.route(url => url.pathname === '/api/agent/conversations/2/messages', route => route.fulfill({json:{code:200,data:{records:[
    {id:200,role:'USER',content:'预算依据是什么？',references:[]},
    {id:201,role:'ASSISTANT',streamId:'citation-audit',content:'经费参考历史预算[3]，请核对原文。',toolCalls:[],references:[],citations:[
      {index:3,sourceType:'activity_plan',sourceId:5,sourceTitle:'培训班策划书',path:'经费预算',snippet:'[{"item":"培训资料","quantity":200,"unitPrice":1.5,"totalPrice":300},{"item":"结业证…',link:'/activities/1?tab=plan'}
    ]}
  ],total:2}}}))
  await task(page,'查询归档要求').click()
  const cite = page.locator('.lingsi-reply .lingsi-cite')
  await expect(cite).toHaveText('3')
  const snippet = page.locator('.lingsi-source-snippet')
  await expect(snippet).toContainText('项目：培训资料；数量：200；单价：1.5；合计：300')
  await expect(snippet).not.toContainText('"item"')
  await cite.click()
  await expect(page.locator('.lingsi-preview-document')).toContainText('项目：培训资料')
  await expect(page.locator('.lingsi-preview-document')).toContainText('片段已截断')
  await page.screenshot({path:resolve(output,'citation-audit-fixed.png'),animations:'disabled'})
})

test('公共精修样式与复制反馈在明暗主题生效', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await setup(page)
  await task(page, '准备培训班策划初稿').click()
  const composer = page.locator('.lingsi-composer-box')
  const editor = page.locator('.lingsi-composer-ta')
  const glow = () => composer.evaluate(el => getComputedStyle(el, '::after').animationName)
  await editor.focus()
  await expect(composer).toHaveCSS('border-top-width', '1px')
  await expect(composer).toHaveCSS('border-top-color', 'rgb(22, 104, 220)')
  expect(await glow()).toBe('none')
  expect(await page.locator('.lingsi-main-title h1').evaluate(el => getComputedStyle(el).fontWeight)).toBe('600')
  await page.getByRole('button', { name: '切换深色' }).click()
  expect(await page.locator('.lingsi-main-title h1').evaluate(el => getComputedStyle(el).fontWeight)).toBe('560')
  expect(await page.locator('body').evaluate(el => getComputedStyle(el).fontVariantNumeric)).toBe('tabular-nums')
  await page.emulateMedia({ reducedMotion: 'no-preference' })
  await editor.focus()
  await expect(composer).toHaveCSS('border-top-color', 'rgb(134, 185, 255)')
  expect(await glow()).toBe('lingsi-composer-glow')
  await editor.blur()
  expect(await glow()).toBe('none')
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.evaluate(() => Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText: () => Promise.resolve() } }))
  const copy = page.locator('.lingsi-msg-actions .pams-copy')
  await copy.click()
  await expect(copy).toHaveAttribute('data-copied', 'true')
  await expect(copy).toHaveAttribute('data-copied', 'false', { timeout: 4000 })
  const detail = page.getByRole('button', { name: /查看明细/ })
  await detail.click()
  const collapse = page.locator('.lingsi-plan .pams-collapse')
  await expect(collapse).toHaveAttribute('data-open', 'true')
  await expect(collapse).not.toHaveAttribute('inert')
  await page.getByRole('button', { name: /收起明细/ }).click()
  await expect(collapse).toHaveAttribute('inert', '')
})

test('业务入口填入草稿、真实任务筛选、预览与确认门禁',async({page})=>{
  const {requests,errors}=await setup(page)
  await expect(page.getByRole('button', {name: /^查看我的待办/})).toBeVisible()
  await page.screenshot({path:resolve(output,'welcome-light.png'),animations:'disabled'})
  await page.getByRole('button', {name: '草稿与预览', exact: true}).click()
  await page.getByRole('button', {name: /^起草活动策划书/}).click()
  const input = page.getByRole('textbox', {name: '任务内容'})
  await expect(input).toHaveValue(/策划初稿/)
  await expect(input).toBeFocused()
  expect(requests.filter(r=>r.path==='/api/agent/chat')).toHaveLength(0)
  await page.locator('.lingsi-task-filters').getByRole('button',{name:'已完成'}).click()
  await expect(page.locator('.lingsi-conv-select')).toHaveCount(1)
  await page.locator('.lingsi-task-filters').getByRole('button',{name:'全部',exact:true}).click()
  await page.getByRole('textbox',{name:'搜索任务'}).fill('培训班')
  await expect(page.locator('.lingsi-conv-select')).toHaveCount(1)
  await page.getByRole('textbox',{name:'搜索任务'}).fill('')
  await task(page,'准备培训班策划初稿').click()
  await expect(page.locator('.lingsi-main-title h1')).toHaveText('准备培训班策划初稿')
  await page.getByRole('button',{name:'预览工作成果',exact:true}).click()
  await expect(page.locator('.lingsi-v6-panel')).toBeVisible()
  await expect(page.locator('.lingsi-preview-document')).toContainText('活动目的')
  await page.getByRole('tab',{name:'本次变更',exact:true}).click()
  await expect(page.locator('.lingsi-preview-scroll')).not.toContainText('__args__')
  await expect(page.locator('.lingsi-preview-scroll').getByRole('button',{name:/^(确认执行|确认写入|保存业务草稿|使用 Agent 生成的版本)$/})).toHaveCount(0)
  await page.getByRole('tab',{name:'内容预览',exact:true}).click()
  await page.screenshot({path:resolve(output,'plan-preview-light.png'),animations:'disabled'})
  await pickMode(page,'只读模式')
  await expect(page.getByRole('button',{name:/^(确认执行|确认写入|保存业务草稿|使用 Agent 生成的版本)$/,exact:true})).toBeDisabled()
  await expect(page.getByRole('checkbox',{name:'自动协作'})).toBeDisabled()
  await pickMode(page,'资料问答')
  await expect(page.getByRole('button',{name:/^(确认执行|确认写入|保存业务草稿|使用 Agent 生成的版本)$/,exact:true})).toBeDisabled()
  await pickMode(page,'标准模式')
  await page.getByRole('button',{name:/^(确认执行|确认写入|保存业务草稿|使用 Agent 生成的版本)$/,exact:true}).click()
  await expect(page.locator('.lingsi-notice')).toContainText('策划草稿已保存')
  await expect(page.locator('.lingsi-preserved-skips').first()).toContainText('尚缺 2 人')
  expect(requests.find(r=>r.path.endsWith('/confirm'))?.body).toEqual({confirmToken:'test-one-time-token',mode:'standard'})
  await page.reload();await task(page,'准备培训班策划初稿').click()
  await expect(page.locator('.lingsi-notice')).toContainText('策划草稿已保存')
  await expect(page.locator('.lingsi-preserved-skips')).toContainText('尚缺 2 人')
  await page.getByRole('button',{name:'切换深色'}).click()
  await expect(page.locator('html')).toHaveAttribute('data-theme','dark')
  await page.screenshot({path:resolve(output,'completed-dark.png'),animations:'disabled'})
  expect(errors).toEqual([])
})

test('模板按运行模式、操作权限和工作包展示，切换资料问答只填入草稿', async ({ page }) => {
  const { requests } = await setup(page, {
    permissions: ['activity:view', 'plan:view', 'plan:edit', 'kb:read', 'youth:view', 'party:view'],
    packs: ['youth', 'volunteer'],
  })
  const input = page.getByRole('textbox', { name: '任务内容' })
  const draftCategory = page.getByRole('button', { name: '草稿与预览', exact: true })

  await draftCategory.click()
  await expect(page.getByRole('button', { name: /^修订 Word 策划书/ })).toBeVisible()
  await expect(page.getByRole('button', { name: /^预排活动值班/ })).toHaveCount(0)
  await expect(page.getByRole('button', { name: /^起草活动报道/ })).toHaveCount(0)

  await pickMode(page, '只读模式')
  await expect(draftCategory).toHaveCount(0)
  await expect(page.getByRole('button', { name: /^查看近期活动/ })).toBeVisible()
  await page.getByRole('button', { name: '组织工作包', exact: true }).click()
  await expect(page.getByRole('button', { name: /^查看团务待办/ })).toBeVisible()
  await expect(page.getByRole('button', { name: /^汇总志愿服务/ })).toHaveCount(0)
  await expect(page.getByRole('button', { name: /^查询党员发展进度/ })).toHaveCount(0)

  await page.getByRole('button', { name: '资料与文档', exact: true }).click()
  await page.getByRole('button', { name: /^查活动归档要求/ }).click()
  await expect(page.getByRole('combobox', { name: '运行模式' })).toHaveText('资料问答')
  await expect(input).toHaveValue(/逐项注明出处/)
  await expect(input).toBeFocused()
  await expect(page.getByRole('button', { name: /^查活动审批流程/ })).toBeVisible()
  await expect(page.getByRole('button', { name: /^查看近期活动/ })).toHaveCount(0)
  expect(requests.filter(request => request.path.startsWith('/api/agent/chat'))).toHaveLength(0)
})

test('取消保留跳过事项，资料来源在同一成果面板回看',async({page})=>{
  await setup(page);await task(page,'准备培训班策划初稿').click()
  await page.locator('.lingsi-plan').getByRole('button',{name:/^取\s*消$/}).click()
  await expect(page.locator('.lingsi-notice')).toContainText('未执行写入')
  await expect(page.locator('.lingsi-preserved-skips')).toContainText('尚缺 2 人')
  await task(page,'查询归档要求').click()
  await page.getByRole('button',{name:'查看片段'}).click()
  await expect(page.locator('.lingsi-preview-document')).toContainText('活动结束后整理')
  await page.getByRole('tab',{name:'参考资料',exact:true}).click()
  await expect(page.locator('.lingsi-preview-scroll')).toContainText('活动材料归档指引')
  await page.screenshot({path:resolve(output,'source-light.png'),animations:'disabled'})
})

test('待补信息在对话内校验并提交，补齐后转换确认清单',async({page})=>{
  const {requests,errors}=await setup(page)
  await task(page,'补充排班生成条件').click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(page.locator('input[id="startDate"]')).toHaveValue('2026-10-15')
  await page.locator('input[id="department"]').fill('')
  await page.getByRole('button',{name:'补充并继续'}).click()
  await expect(page.getByText('参与部门为必填', {exact:true})).toBeVisible()
  expect(requests.filter(r=>r.path.endsWith('/input'))).toHaveLength(0)
  await page.locator('input[id="department"]').fill('文秘部')
  await page.screenshot({path:resolve(output,'input-needed-light.png'),animations:'disabled'})
  await page.getByRole('button',{name:'补充并继续'}).click()
  await expect(page.locator('.lingsi-plan')).toBeVisible()
  expect(requests.find(r=>r.path.endsWith('/input'))?.body).toEqual({values:{startDate:'2026-10-15',endDate:'2026-10-16',department:'文秘部'},mode:'standard'})
  expect(errors).toEqual([])
})

test('手机完整显示工作区，通过抽屉打开任务与成果',async({page})=>{
  await page.setViewportSize({width:390,height:844});await setup(page)
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBeTruthy()
  await page.screenshot({path:resolve(output,'welcome-mobile.png'),animations:'disabled'})
  await page.getByRole('button',{name:'打开任务列表',exact:true}).click()
  await task(page,'准备培训班策划初稿').click()
  await expect(page.locator('.lingsi-v6-task-drawer')).not.toBeVisible()
  await page.getByRole('button',{name:'预览工作成果',exact:true}).click()
  await expect(page.locator('.lingsi-v6-preview-drawer')).toBeVisible()
  await page.screenshot({path:resolve(output,'preview-mobile.png'),animations:'disabled'})
  await page.getByRole('button',{name:'关闭工作成果预览'}).click()
  await page.getByRole('button',{name:'切换深色'}).click()
  await page.screenshot({path:resolve(output,'conversation-mobile-dark.png'),animations:'disabled'})
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBeTruthy()
})


test('S3 审查问题显示原文位置，修订后才出现可确认的新清单',async({page})=>{
  const {agentModule,errors}=await setup(page)
  let run={id:80,streamId:'review-stream',conversationId:1,status:'REVIEW_REQUIRED',stateVersion:10,
    nodes:[{id:1,workItemId:801,agent:'writing',task:'日期应为2026-11-20',status:'REVIEW_REQUIRED',dependsOn:[],revision:1,attempt:1}],
    reviews:{'801':{status:'BLOCKED',issues:[{id:1,revision:1,attempt:1,severity:'BLOCKING',code:'CONTENT',location:'正文第 1 行，字符 5',quote:'2025-11-20',reason:'日期与任务不一致，请改为2026年。',sourceRef:'task'}]}},
    actions:[{id:81,runId:80,workItemId:801,revision:1,toolName:'draftArticleFromActivity',status:'REVIEW_REQUIRED',summary:'培训班推文',conversationId:1,expired:false,reversible:false,plan:{...plan,planId:81,confirmToken:'',preview:'活动在2025-11-20举行。'}}]}
  let revisionBody:unknown
  await page.route('**/api/agent/team/runs/80**',async route=>{
    if(route.request().method()==='POST' && route.request().url().endsWith('/revise')) {
      revisionBody=route.request().postDataJSON()
      run={...run,status:'WAITING_CONFIRM',stateVersion:11,
        nodes:[{...run.nodes[0],revision:2,attempt:2,status:'WAITING_CONFIRM'}],
        reviews:{'801':{status:'CHECKED',issues:[]}},
        actions:[{...run.actions[0],id:82,revision:2,status:'PENDING_CONFIRM',plan:{...plan,planId:82,confirmToken:'new-revision-token',preview:'活动在2026-11-20举行。'}}]}
    }
    await route.fulfill({json:{code:200,message:'成功',data:run}})
  })
  await page.evaluate(async ({source,run})=>{
    const {useAgentStore}=await import(source)
    const state=useAgentStore.getState()
    useAgentStore.setState({currentConversationId:1,userTexts:['请准备培训班推文'],outcomes:[{messageId:800,streamId:run.streamId,reply:'正文存在需要修订的问题。',run,executionState:run.status,toolCalls:[],plan:null,form:null,references:[],artifacts:[],provider:'test',degraded:false,durationMs:1,thinking:[],thinkingNotes:[],timeline:[],streaming:false}]})
  },{source:agentModule(),run})
  await expect(page.getByRole('region',{name:'内容审查'})).toContainText('正文第 1 行')
  await expect(page.getByRole('region',{name:'内容审查'})).toContainText('日期与任务不一致')
  await expect(page.getByRole('button',{name:/^(确认执行|确认写入|保存业务草稿|使用 Agent 生成的版本)$/,exact:true})).toHaveCount(0)
  await page.getByText('查看待修订正文',{exact:true}).click()
  await expect(page.locator('.lingsi-review-preview')).toContainText('活动在2025-11-20举行。')
  await page.screenshot({path:resolve(output,'s3-review-blocked-light.png'),animations:'disabled'})
  await page.setViewportSize({width:390,height:844})
  await page.getByRole('button',{name:'切换深色'}).click()
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBeTruthy()
  await page.screenshot({path:resolve(output,'s3-review-blocked-dark-mobile.png'),animations:'disabled'})
  await page.getByRole('button',{name:'修改任务说明',exact:true}).click()
  await page.getByRole('textbox',{name:'任务说明'}).fill('请将日期修订为2026-11-20')
  await page.getByRole('button',{name:'保存修订并继续'}).click()
  await expect(page.getByRole('button',{name:/^(确认执行|确认写入|保存业务草稿|使用 Agent 生成的版本)$/,exact:true})).toBeVisible()
  expect(revisionBody).toEqual({revision:1,instruction:'请将日期修订为2026-11-20'})
  await expect(page.getByRole('region',{name:'内容审查'})).toContainText('已完成自动审查')
  expect(errors).toEqual([])
})

test('S3 首帧前停止可点击，停止确认前保持等待状态',async({page})=>{
  const {agentModule,errors}=await setup(page)
  let release!:()=>void, requestId='', stopped=false
  const held=new Promise<void>(resolve=>release=resolve)
  await page.route('**/api/agent/chat',async route=>{
    requestId=route.request().postDataJSON().requestId
    await held
    await route.fulfill({json:{code:200,message:'成功',data:{requestId,streamId:'early-stop',conversationId:1,reply:'迟到的生成内容',toolCalls:[],references:[],plan:null,form:null}}})
  })
  await page.route('**/api/agent/requests/**',async route=>{
    const id=new URL(route.request().url()).pathname.split('/')[4]
    expect(id).toBe(requestId)
    const data=route.request().method()==='POST'?{status:'STOPPING',aborted:true}:{requestId,streamId:null,conversationId:null,status:stopped?'CANCELLED':'STOPPING',cancelled:true}
    await route.fulfill({json:{code:200,message:'成功',data}})
  })
  await page.locator('.lingsi-composer textarea').fill('测试首帧前停止')
  await page.getByRole('button',{name:'发送任务',exact:true}).click()
  await expect(page.getByRole('button',{name:'停止任务'})).toBeEnabled()
  await page.getByRole('button',{name:'停止任务'}).click()
  await expect(page.getByRole('button',{name:'停止任务'})).toBeDisabled()
  await expect(page.locator('.lingsi-notice')).toContainText('正在停止')
  stopped=true
  await page.evaluate(async source=>{const {useAgentStore}=await import(source);await useAgentStore.getState().reconcileConnection()},agentModule())
  await expect(page.locator('.lingsi-reply')).toContainText('本次生成已停止')
  release()
  await expect(page.locator('.lingsi-reply')).not.toContainText('迟到的生成内容')
  expect(requestId).toMatch(/^[a-zA-Z0-9-]{8,64}$/)
  expect(errors).toEqual([])
})


for(const phone of [false,true]) test(`S4 成果版本编辑、对比与确认恢复（${phone?'手机深色':'桌面浅色'}）`,async({page})=>{
  if(phone)await page.setViewportSize({width:390,height:844})
  const {agentModule,errors}=await setup(page)
  let current=1,status='PENDING_CONFIRM',rejectSave=false
  const versions:Record<number,{title:string,content:string}>={1:{title:'培训班报道',content:'活动日期为2025-11-20。'}}
  const descriptor=()=>({id:42,title:'培训班推文草稿',kind:'TEXT',currentVersion:current,taskId:80+current,runId:80,workItemId:801,status,toolName:'draftArticleFromActivity'})
  const currentPlan=()=>({...plan,planId:80+current,summary:'培训班推文草稿',confirmToken:`version-${current}-token`,preview:`# ${versions[current].title}\n\n${versions[current].content}`,skipped:[]})
  const action=()=>({id:80+current,artifactId:42,artifactVersion:current,runId:80,workItemId:801,revision:current,toolName:'draftArticleFromActivity',status,summary:'培训班推文草稿',conversationId:1,createdAt:'2026-10-25',confirmedAt:null,finishedAt:null,expired:false,reversible:true,plan:status==='PENDING_CONFIRM'?currentPlan():null,artifacts:status==='SUCCESS'?[{entityType:'article',entityId:9,name:versions[current].title,path:'/content/article?id=9'}]:[]})
  const run=()=>({id:80,streamId:'artifact-stream',conversationId:1,status:status==='PENDING_CONFIRM'?'WAITING_CONFIRM':'SUCCESS',stateVersion:10+current+(status==='SUCCESS'?10:0),
    nodes:[{id:1,workItemId:801,agent:'writing',task:'准备培训班推文草稿',status:status==='PENDING_CONFIRM'?'WAITING_CONFIRM':'SUCCESS',dependsOn:[],revision:current,attempt:current}],actions:[action()],artifacts:[descriptor()],reviews:{}})
  const detail=(v:number)=>({artifact:descriptor(),versions:Object.keys(versions).map(Number).sort((a,b)=>b-a).map(version=>({version,origin:version===1?'AGENT':'USER',createdAt:'2026-10-25',taskId:80+version})),version:v,origin:v===1?'AGENT':'USER',preview:`# ${versions[v].title}\n\n${versions[v].content}`,fields:versions[v],plan:{items:[{label:'正文',sub:versions[v].content}],skipped:[]},status:v===current?status:'CANCELLED',taskId:80+v,reviewStatus:'CHECKED',editable:v===current && status==='PENDING_CONFIRM',artifacts:status==='SUCCESS'?action().artifacts:[],sources:[{label:'任务要求',text:'请准备培训班报道。'}],sourceNotice:'本次任务与业务资料',issues:[]})
  await page.route('**/api/agent/artifacts**',async route=>{
    const path=new URL(route.request().url()).pathname
    if(path.endsWith('/artifacts'))return route.fulfill({json:{code:200,message:'成功',data:[descriptor()]}})
    if(route.request().method()==='POST') {
      const body=route.request().postDataJSON()
      if(rejectSave)return route.fulfill({json:{code:409,message:'已有新版本，请刷新核对',data:null}})
      expect(body.expectedVersion).toBe(current);expect(body.mode).toBe('standard')
      current++;versions[current]=body.fields
      return route.fulfill({json:{code:200,message:'成功',data:{detail:detail(current),task:action(),run:run()}}})
    }
    const v=Number(new URL(route.request().url()).searchParams.get('version') || current)
    return route.fulfill({json:{code:200,message:'成功',data:detail(v)}})
  })
  await page.route('**/api/agent/team/runs/80',route=>route.fulfill({json:{code:200,message:'成功',data:run()}}))
  await page.route('**/api/agent/tasks/*/confirm',async route=>{expect(route.request().postDataJSON().confirmToken).toBe(`version-${current}-token`);status='SUCCESS';await route.fulfill({json:{code:200,message:'成功',data:action()}})})
  await page.route('**/api/agent/conversations/1/messages**',route=>route.fulfill({json:{code:200,message:'成功',data:{records:[{id:1,role:'USER',content:'请准备培训班报道。',references:[]},{id:2,role:'ASSISTANT',content:'请核对成果后确认保存。',streamId:'artifact-stream',run:run(),references:[],toolCalls:[],artifacts:[],plan:null,form:null}],total:2}}}))
  if(phone){await page.getByRole('button',{name:'切换深色'}).click();await page.getByRole('button',{name:'打开任务列表',exact:true}).click()}
  await task(page,'准备培训班策划初稿').click()
  await expect(page.getByRole('combobox',{name:'成果版本'})).toBeVisible()
  await expect(page.locator('.lingsi-preview-document')).toContainText('2025-11-20')
  await page.getByRole('button',{name:'修改正文',exact:true}).click()
  await page.getByRole('textbox',{name:'正文',exact:true}).fill('活动日期为2026-11-20。用户已核对。')
  // A rejected save must preserve the editor content.
  rejectSave=true
  await page.getByRole('button',{name:'保存新版本并复核'}).click()
  await expect(page.getByRole('alert').filter({hasText:'保存未完成'})).toBeVisible()
  await expect(page.getByRole('textbox',{name:'正文',exact:true})).toHaveValue('活动日期为2026-11-20。用户已核对。')
  rejectSave=false
  await page.getByRole('button',{name:'保存新版本并复核'}).click()
  await expect(page.getByRole('combobox',{name:'成果版本'})).toHaveValue('2')
  await expect(page.locator('.lingsi-unsaved-prompt')).toHaveCount(0)
  await page.getByRole('tab',{name:'本次变更',exact:true}).click()
  await expect(page.locator('.lingsi-version-diff-removed')).toContainText('2025-11-20')
  await expect(page.locator('.lingsi-version-diff-added')).toContainText('2026-11-20')
  await page.screenshot({path:resolve(output,phone?'s4-workbench-dark-mobile.png':'s4-workbench-light-desktop.png'),animations:'disabled'})
  await page.getByRole('tab', { name: '参考资料', exact: true }).click()
  await expect(page.getByRole('tabpanel')).toContainText('请准备培训班报道。')
  await page.getByRole('combobox',{name:'成果版本'}).selectOption('1')
  await page.getByRole('tab',{name:'内容预览',exact:true}).click()
  await expect(page.locator('.lingsi-preview-document')).toContainText('2025-11-20')
  await expect(page.getByRole('button',{name:'修改正文',exact:true})).toHaveCount(0)
  await page.getByRole('button',{name:'查看第 2 版更新'}).click()
  await expect(page.locator('.lingsi-preview-document')).toContainText('用户已核对')
  if(phone)await page.getByRole('button',{name:'关闭工作成果预览'}).click()
  await page.getByRole('button',{name:'保存业务草稿',exact:true}).click()
  await page.reload()
  if(phone)await page.getByRole('button',{name:'打开任务列表',exact:true}).click()
  await task(page,'准备培训班策划初稿').click()
  await expect(page.getByRole('combobox',{name:'成果版本'})).toHaveValue('2')
  await expect(page.locator('.lingsi-artifact-version-bar')).toContainText('已保存业务草稿')
  await expect(page.locator('.lingsi-preview-document')).toContainText('2026-11-20')
  await expect(page.getByRole('button',{name:'修改正文',exact:true})).toHaveCount(0)
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBeTruthy()
  expect(errors).toEqual([])
})


test('S4 相同补充信息合并填写，部分校验失败保留输入并独立继续',async({page})=>{
  const {errors}=await setup(page)
  const actions=[101,102].map(id=>({id,runId:90,workItemId:id,revision:1,toolName:'generateActivitySchedule',status:'WAITING_INPUT',summary:`排班任务${id}`,createdAt:'2026-10-25',confirmedAt:null,finishedAt:null,expired:false,reversible:true,conversationId:1,
    form:{taskId:id,formKey:'department',title:'补充参与部门',fields:[{name:'department',label:'参与部门',type:'text' as const,required:true}],values:{department:''}},plan:null as typeof plan | null}))
  const submissions:number[]=[];let failSecond=true
  const run=()=>({id:90,streamId:'forms',conversationId:1,status:actions.some(a=>a.status==='WAITING_INPUT')?'WAITING_INPUT':'WAITING_CONFIRM',stateVersion:10+submissions.length,
    nodes:actions.map((a,i)=>({id:i+1,workItemId:a.id,agent:'scheduling',task:a.summary,status:a.status==='PENDING_CONFIRM'?'WAITING_CONFIRM':a.status,dependsOn:[],revision:1,attempt:1})),actions})
  await page.route('**/api/agent/conversations/1/messages**',route=>route.fulfill({json:{code:200,data:{records:[{id:1,role:'USER',content:'请准备两个排班。',references:[]},{id:2,role:'ASSISTANT',content:'请补充参与部门。',streamId:'forms',run:run(),references:[],toolCalls:[],artifacts:[],plan:null,form:null}],total:2}}}))
  await page.route('**/api/agent/team/runs/90',route=>route.fulfill({json:{code:200,data:run()}}))
  await page.route('**/api/agent/tasks/*/input',async route=>{
    const id=Number(new URL(route.request().url()).pathname.split('/')[4]);submissions.push(id)
    expect(route.request().postDataJSON().values).toEqual({department:'文秘部'})
    if(id===102 && failSecond){failSecond=false;return route.fulfill({json:{code:200,data:{status:'ERROR',error:'请核对排班日期'}}})}
    const action=actions.find(a=>a.id===id)!;action.status='PENDING_CONFIRM';action.plan={...plan,planId:id}
    await route.fulfill({json:{code:200,data:{status:'PLAN',plan:action.plan}}})
  })
  await task(page,'准备培训班策划初稿').click()
  await expect(page.getByRole('textbox',{name:'参与部门'})).toHaveCount(1)
  await page.getByRole('textbox',{name:'参与部门'}).fill('文秘部')
  await page.getByRole('button',{name:'补充并继续'}).click()
  await expect(page.locator('.lingsi-plan')).toHaveCount(1)
  await expect(page.getByRole('textbox',{name:'参与部门'})).toHaveValue('文秘部')
  await expect(page.getByRole('alert').filter({hasText:'排班任务102'}).first()).toContainText('请核对排班日期')
  await page.getByRole('button',{name:'补充并继续'}).click()
  await expect(page.locator('.lingsi-plan')).toHaveCount(2)
  await expect(page.getByRole('textbox',{name:'参与部门'})).toHaveCount(0)
  expect(submissions).toEqual([101,102,102]);expect(errors).toEqual([])
})
