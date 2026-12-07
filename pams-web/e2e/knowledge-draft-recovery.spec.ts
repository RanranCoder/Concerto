import { expect, test } from '@playwright/test'

test.use({ channel: process.platform === 'win32' ? 'msedge' : undefined })

const permissions = ['kb:read', 'kb:document:manage']
const owner = {
  id: 1, orgId: 7, orgName: '草稿验收组织', username: 'author', realName: '作者',
  roleCode: 'DIRECTOR', roleLevel: 4, permissions, businessPermissions: permissions,
  managementCapabilities: [], isOwner: true,
}

for (const scenario of ['原账号', '其他账号'] as const) {
  test(`知识库文档保存遇到 401 后使用${scenario}登录`, async ({ page }) => {
    if (scenario === '其他账号') await page.setViewportSize({ width: 390, height: 844 })
    let signedIn = owner
    let saved: { title: string; body: string } | undefined
    let reauthenticated = false
    await page.addInitScript(user => localStorage.setItem('pams_token', JSON.stringify({
      state: { user, token: 'fixture-expired-on-save' }, version: 1,
    })), owner)
    await page.route('**/api/**', async route => {
      const request = route.request()
      const path = new URL(request.url()).pathname
      if (!path.startsWith('/api/')) return route.continue()
      const ok = (data: unknown) => route.fulfill({ json: { code: 200, data } })
      if (path === '/api/auth/me') return ok(signedIn)
      if (path === '/api/auth/login') {
        reauthenticated = true
        if (scenario === '其他账号') signedIn = { ...owner, id: 2, username: 'another' }
        return ok({ user: signedIn, token: 'fixture-reauthenticated' })
      }
      if (path === '/api/orgs/current') return ok({ id: owner.orgId, name: owner.orgName, enabledPacks: '[]' })
      if (path === '/api/orgs/public') return ok([{ id: owner.orgId, name: owner.orgName, themeJson: null }])
      if (path === '/api/kb/stats') return ok({ fulltextAvailable: true })
      if (path === '/api/kb/documents' && request.method() === 'POST') {
        if (!reauthenticated) return route.fulfill({ status: 401, json: { message: '会话已过期' } })
        saved = request.postDataJSON()
        return ok(17)
      }
      if (path.startsWith('/api/kb/')) return ok(path === '/api/kb/sources' ? [] : { records: [], total: 0 })
      return ok([])
    })

    await page.goto('/knowledge')
    await page.getByRole('button', { name: '录入文档', exact: true }).first().click()
    await page.getByLabel('文档标题', { exact: true }).fill('未保存的制度标题')
    await page.getByLabel('正文', { exact: true }).fill('再次登录后才能恢复的正文')
    await page.getByRole('button', { name: '保存并建立索引' }).click()
    await expect(page).toHaveURL(/\/login$/)
    await expect(page.getByText(/15 分钟内使用原账号登录/)).toBeVisible()
    await expect(page.getByText('再次登录后才能恢复的正文')).toHaveCount(0)
    expect(saved).toBeUndefined()
    await page.getByLabel('用户名', { exact: true }).fill(scenario === '原账号' ? owner.username : 'another')
    await page.getByLabel('密码', { exact: true }).fill('fixture-password')
    await page.getByRole('button', { name: '登录工作台' }).click()
    if (scenario === '原账号') {
      await expect(page).toHaveURL(/\/knowledge$/)
      await expect(page.getByText('已恢复未保存的文档草稿，请核对后保存。')).toBeVisible()
      await expect(page.getByLabel('正文', { exact: true })).toHaveValue('再次登录后才能恢复的正文')
      expect(saved).toBeUndefined()
      await page.getByRole('button', { name: '保存并建立索引' }).click()
      await expect.poll(() => saved).toMatchObject({ title: '未保存的制度标题', body: '再次登录后才能恢复的正文' })
    } else {
      await expect(page).toHaveURL(/\/$/)
      await expect(page.getByText(/已恢复未保存的文档草稿/)).toHaveCount(0)
      expect(saved).toBeUndefined()
    }
  })
}
