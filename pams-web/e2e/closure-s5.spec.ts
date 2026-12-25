import { test, expect } from '@playwright/test'

test.use({ channel: process.platform === 'win32' ? 'msedge' : undefined })

test('S5 手机批次预览、登记与失败行重试', async ({ page }) => {
  await page.setViewportSize({ width:390,height:844 })
  const user = { id:1, roleCode:'STAFF', realName:'核对人', orgId:1, permissions:['quality:view','quality:activity_add'] }
  await page.addInitScript(user => localStorage.setItem('pams_token',
    JSON.stringify({ state:{ token:'test',user },version:1 })), user)
  let writes = 0
  await page.route(url => url.pathname.startsWith('/api/'), route => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/confirm')) writes++
    const data = path === '/api/auth/me' ? user : path === '/api/orgs/current' ? { id:1,name:'试点' } :
      path === '/api/credits/summary' ? { entries:0,points:0 } :
      path === '/api/credits' ? { records:[],total:0 } :
      path.startsWith('/api/external-receipts/') ? {
        id: writes ? 'result' : null, succeeded:1,failed:1,lines:[
          {line:1,id:1,result:'SUCCESS'},{line:2,id:2,result:'FAILED',reason:'原行已失效'},
        ],
      } : path === '/api/notifications/unread-count' ? 0 : []
    return route.fulfill({ json:{code:200,data} })
  })
  await page.goto('/archive/credits')
  await page.getByPlaceholder(/按批次号/).fill('batch')
  await page.getByRole('button',{name:'查回执'}).click()
  await page.getByText('外部结果回填').click()
  await page.getByPlaceholder('来源系统').fill('示例')
  const input = page.getByPlaceholder(/修正 JSON/)
  await input.fill(JSON.stringify({batch:'batch',rows:[1,2].map(id=>({ id,userId:id,externalRef:'ref'+id,result:'SUCCESS' }))}))
  await page.getByText('预览差异').click()
  await expect(page.getByText(/原行已失效/)).toBeVisible()
  expect(writes).toBe(0)
  await page.getByText('确认回填').click()
  await expect(page.getByText(/已登记 result/)).toBeVisible()
  await page.screenshot({ path: test.info().outputPath('external-receipt.png'), animations: 'disabled' })
  await page.getByText(/只保留失败行/).click()
  expect(JSON.parse(await input.inputValue()).rows.map((r:{id:number})=>r.id)).toEqual([2])
  expect(writes).toBe(1)
})

test('S5 贡献、跨学期排班与台账待办深链接', async ({page}) => {
  const user = { id:1,roleCode:'DIRECTOR',realName:'核对人',orgId:1,
    permissions:['activity:view','quality:view','checkin:view','schedule:view','party:view','party:letter','party:manage'] }
  await page.addInitScript(user => localStorage.setItem('pams_token',
    JSON.stringify({state:{token:'test',user},version:1})),user)
  const schedules = ['2025','2026'].map((semester,i) => ({
    id:i+1,semester,status:'ENDED',scheduleType:'DUTY',startTime:'08:00',endTime:'09:30',
    persons:[{userId:9,personName:'值班员'}],scheduleDate:semester+'-09-10',
  }))
  const mock: Record<string,unknown> = {
    '/api/auth/me':user, '/api/orgs/current':{ id:1,name:'测试组织',enabledPacks:'["party"]' },
    '/api/notifications/unread-count':0,
    '/api/materials':{records:[],total:0},
    '/api/activities':{records:[],total:0},
    '/api/activities/7/detail':{ activity:{id:7,name:'讲座',status:'EXECUTING'},tasks:[],agendas:[],seatZones:{},score:{rules:[],records:[]} },
    '/api/activities/7/contribution-summary':{people:[{id:9,name:'值班员',signins:2,credits:6}]},
    '/api/schedules':schedules,
    '/api/party/members/8':{id:8,name:'示例成员'},
    '/api/party/investigations':[{id:3,memberId:8}],
    '/api/party/followups/investigation/3':[{owner_id:1,due_at:'2020-01-01T00:00:00',status:'OPEN'}],
  }
  await page.route(url => url.pathname.startsWith('/api/'),route =>
    route.fulfill({json:{code:200,data:mock[new URL(route.request().url()).pathname] ?? []}}))
  await page.goto('/activities/7?tab=contributions')
  await expect(page.getByText(/有效签到 2/)).toBeVisible()
  await expect(page.getByText(/有效加分 6/)).toBeVisible()
  await page.goto('/routine/schedules')
  await page.getByText(/排班负担/).click()
  await expect(page.getByText(/180 分钟/)).toBeVisible()
  await page.getByLabel('长期统计范围').selectOption('2025')
  await expect(page.getByText(/90 分钟/)).toBeVisible()
  await page.goto('/party/members/8?tab=investigation')
  await page.getByText('办理进度').click()
  await expect(page.getByText(/承办人 #1.*逾期/)).toBeVisible()
  await expect(page.getByText('终止办理')).toBeDisabled()
  await page.getByPlaceholder('终止原因').fill('已撤销')
  await expect(page.getByText('终止办理')).toBeEnabled()
})
