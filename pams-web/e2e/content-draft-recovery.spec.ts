import { expect, test } from '@playwright/test'

test.use({ channel: process.platform === 'win32' ? 'msedge' : undefined })

const permissions = ['content:view', 'activity:view', 'article:edit', 'news:manage', 'notice:view', 'notice:publish']
const user = {
  id: 3, orgId: 7, orgName: '稿件验收组织', username: 'editor', realName: '编辑者',
  roleCode: 'DIRECTOR', roleLevel: 4, permissions, businessPermissions: permissions,
  managementCapabilities: [], isOwner: true,
}
const activity = { id: 7, name: '恢复稿件活动', status: 'PLANNING', startDate: '2026-12-08' }
const record = {
  id: 11, revision: 1, title: '已保存稿件', content: '原正文', status: 'DRAFT', authorId: user.id,
  activityId: activity.id, activityName: activity.name, articleType: 'REPORT',
  deadline: '2026-12-14T12:00:00', updatedAt: '2026-12-08T10:00:00', imageUrls: [],
}
const cases = [
  { path: '/content/news', resource: 'news', field: '正文', changed: false },
  { path: '/content/articles', resource: 'articles', field: '正文（可选底稿）', changed: true },
  { path: '/activities/7?tab=articles', resource: 'articles', field: '底稿（可选）', changed: false },
  { path: '/archive/announcements', resource: 'announcements', field: '内容', changed: false },
] as const

for (const scenario of cases) {
  test(`稿件编辑遇到 401 后返回 ${scenario.path}`, async ({ page }) => {
    if (scenario.resource === 'news') await page.setViewportSize({ width: 390, height: 844 })
    const announcement = scenario.resource === 'announcements'
    const submit = page.getByRole('button').filter({ hasText: announcement ? /^发\s*布$/ : /^保\s*存$/ })
    let loggedInAgain = false
    const writes: { content: string; deadline?: string }[] = []
    await page.addInitScript(account => localStorage.setItem('pams_token', JSON.stringify({
      state: { user: account, token: 'fixture-editor-first-session' }, version: 1,
    })), user)
    await page.route('**/api/**', async route => {
      const request = route.request()
      const url = new URL(request.url())
      const path = url.pathname
      if (!path.startsWith('/api/')) return route.continue()
      const ok = (data: unknown) => route.fulfill({ json: { code: 200, data } })
      if (path === '/api/auth/me') return ok(user)
      if (path === '/api/auth/login') {
        loggedInAgain = true
        return ok({ user, token: 'fixture-editor-reauthenticated' })
      }
      if (path === '/api/orgs/current') return ok({ id: user.orgId, name: user.orgName, enabledPacks: '[]' })
      if (path === '/api/orgs/public') return ok([{ id: user.orgId, name: user.orgName, themeJson: null }])
      if (path === '/api/activities/7/detail') {
        return ok({ activity, plan: null, agendas: [], seatZones: {}, score: { rules: [], records: [] }, tasks: [], signinCount: 0 })
      }
      if (path === '/api/activities/7') return ok(activity)
      if (path === '/api/activities') return ok({ records: [activity], total: 1 })
      if (path === '/api/users') return ok({ records: [user], total: 1 })
      if (path === `/api/${scenario.resource}` && request.method() === 'GET') {
        return ok(announcement ? [] : { records: [record], total: 1 })
      }
      if (announcement && path === '/api/announcements' && request.method() === 'POST') {
        writes.push(request.postDataJSON())
        if (!loggedInAgain) return route.fulfill({ status: 401, json: { message: '会话已过期' } })
        return ok(null)
      }
      if (path === `/api/${scenario.resource}/11`) {
        if (request.method() === 'GET') return ok(scenario.changed ? { ...record, revision: 2 } : record)
        writes.push(request.postDataJSON())
        if (!loggedInAgain) return route.fulfill({ status: 401, json: { message: '会话已过期' } })
        return ok(null)
      }
      return ok([])
    })

    await page.goto(scenario.path)
    if (announcement) {
      await page.getByRole('button').filter({ hasText: /^发布公告$/ }).click()
      await page.getByLabel('标题', { exact: true }).fill('待发布公告')
      await page.getByRole('checkbox', { name: '重要公告，启用即时提醒' }).check()
    } else {
      await page.getByRole('button').filter({ hasText: /^编\s*辑$/ }).first().click({ timeout: 15_000 })
    }
    const body = page.getByLabel(scenario.field, { exact: true })
    await body.fill('重新认证后才允许保存的正文')
    await submit.click()
    await expect(page).toHaveURL(/\/login$/)
    await expect(page.getByText(/15 分钟内使用原账号登录/)).toBeVisible()
    await expect(body).toHaveCount(0)
    await page.getByLabel('用户名', { exact: true }).fill(user.username)
    await page.getByLabel('密码', { exact: true }).fill('fixture-password')
    await page.getByRole('button', { name: '登录工作台' }).click()
    await expect.poll(() => new URL(page.url()).pathname + new URL(page.url()).search).toBe(scenario.path)
    if (scenario.changed) {
      await expect(page.getByRole('status').filter({ hasText: '稿件版本已变更' })).toBeVisible()
      await expect(body).toHaveCount(0)
      expect(writes).toHaveLength(1)
    } else {
      await expect(page.getByRole('status').filter({ hasText: '已恢复未保存的稿件草稿' })).toBeVisible()
      await expect(body).toHaveValue('重新认证后才允许保存的正文')
      expect(writes).toHaveLength(1)
      if (announcement) await expect(page.getByRole('checkbox', { name: '重要公告，启用即时提醒' })).toBeChecked()
      await submit.click()
      await expect.poll(() => writes.length).toBe(2)
      expect(writes[1]).toEqual(writes[0])
    }
  })
}
