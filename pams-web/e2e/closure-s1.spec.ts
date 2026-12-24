import { test, expect } from '@playwright/test'

test.use({ channel: process.platform === 'win32' ? 'msedge' : undefined })
for (const [role, single, batch] of [
  ['管理员', true, true], ['单条经办人', true, false], ['批量经办人', false, true], ['成员', false, false],
] as const) {
  test(role + '的加分入口', async ({ page }) => {
    if (!single) await page.setViewportSize({ width: 390, height: 844 })
    const permissions = ['quality:view', ...(single ? ['quality:add'] : []), ...(batch ? ['quality:activity_add'] : [])]
    const user = { id: 1, username: 'test', realName: role, roleCode: 'STAFF', orgId: 1, permissions }
    await page.addInitScript(user => localStorage.setItem('pams_token',
      JSON.stringify({ state: { token: 'test', user }, version: 1 })), user)
    await page.route(url => url.pathname.startsWith('/api/'), route => {
      const path = new URL(route.request().url()).pathname
      const data = path === '/api/credits/sources' ? [{ id: 8, name: '签到核对' }] :
        path === '/api/credits/activity-batch/preview' ? { allowed: true, baseline: 'snapshot', items: [
          { sourceId: 10, personName: '同名', studentNo: '001', status: 'REVIEW', reason: '需核实' },
          { sourceId: 11, personName: '同名', studentNo: '002', status: 'ELIGIBLE', reason: '已核验' },
        ].filter(i => !route.request().postDataJSON().sourceIds || i.sourceId === 11) } :
        path === '/api/credits/activity-batch' ? { added: 1, skipped: 0, reviewCount: 0, batchId: 'batch' } :
        path === '/api/auth/me' ? user : path === '/api/orgs/current' ? { id: 1, name: '测试组织' } :
        path === '/api/credits/summary' ? { entries: 0, points: 0 } :
        path === '/api/notifications/unread-count' ? 0 : ['/api/credits','/api/activities'].includes(path) ? { records: [], total: 0 } : []
      return route.fulfill({ json: { code: 200, data } })
    })
    await page.goto('/archive/credits')
    await expect(page.locator('.page-header-title')).toHaveText('素拓加分')
    await expect(page.getByRole('button', { name: '新增加分' })).toHaveCount(single ? 1 : 0)
    await expect(page.getByRole('button', { name: '活动加分' })).toHaveCount(batch ? 1 : 0)
    if (batch) {
      await page.getByRole('button', { name: '活动加分' }).click()
      const dialog = page.getByRole('dialog')
      await dialog.getByRole('combobox').click()
      await page.getByText('签到核对 #8', { exact: true }).last().click()
      await dialog.getByRole('button', { name: '核验签到' }).click()
      await expect(dialog.getByRole('checkbox', { name: /001/ })).toBeDisabled()
      await expect(dialog.getByRole('checkbox', { name: /002/ })).toBeChecked()
      await dialog.getByRole('button', { name: '复核所选人员' }).click()
      const submitted = page.waitForRequest(req => req.url().endsWith('/api/credits/activity-batch'))
      await dialog.getByRole('button', { name: '确认入账' }).click()
      expect((await submitted).postDataJSON()).toMatchObject({ sourceIds: [11], baseline: 'snapshot' })
      await expect(dialog).toBeHidden()
    }
  })
}

test('预览后新增班次，409 后重新检查并禁止再次归档', async ({ page }) => {
  const user = { id: 1, roleCode: 'STAFF', realName: '归档经办人', orgId: 1, permissions: ['activity:view', 'activity:transition'] }
  await page.addInitScript(user => localStorage.setItem('pams_token',
    JSON.stringify({ state: { token: 'test', user }, version: 1 })), user)
  let writes = 0
  await page.route(url => url.pathname.startsWith('/api/'), route => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/status')) {
      writes++
      return route.fulfill({ status: 409, json: { code: 409, message: '请重新检查' } })
    }
    const data = path === '/api/auth/me' ? user : path === '/api/orgs/current' ? { id: 1, name: '测试组织' } :
      path === '/api/notifications/unread-count' ? 0 :
      path === '/api/activities' ? { records: [{ id: 8, name: '归档测试', status: 'FINISHED', type: 'OTHER' }], total: 1 } :
      path.endsWith('/closure-check') ? { allowed: writes === 0, baseline: 1, blockers: writes ? { 班次: 1 } : {}, items: [] } : []
    return route.fulfill({ json: { code: 200, data } })
  })
  await page.goto('/activities')
  await page.getByLabel('更多操作：归档测试').click()
  await page.getByText('推进至已归档').click()
  const confirm = page.getByRole('button', { name: '确认归档' })
  await confirm.click()
  await expect(page.getByText('班次 · 1 项未结')).toBeVisible()
  await expect(confirm).toBeDisabled()
  expect(writes).toBe(1)
})
