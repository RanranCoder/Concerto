import { expect, test, type Page } from '@playwright/test'
import { createServer } from 'node:http'
import { readFile } from 'node:fs/promises'

test.use({ channel: process.platform === 'win32' ? 'msedge' : undefined })
const permissions = ['activity:view', 'material:view', 'material:upload', 'content:view', 'article:create',
  'chat:view', 'chat:manage']
const user = {
  id: 1, orgId: 1, username: 'editor', realName: '材料管理员',
  roleCode: 'DIRECTOR', roleLevel: 4, permissions,
}
const activity = { id: 7, name: '文件传输验收活动', status: 'PLANNING' }
const material = { id: 9, fileId: 9, bizType: 'OTHER', name: '慢网图片', originFilename: '慢网图片.png' }
const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aTgkAAAAASUVORK5CYII=', 'base64')

async function prepare(page: Page) {
  await page.addInitScript(account => localStorage.setItem('pams_token', JSON.stringify({
    state: { token: 'fixture-file-transfer-session', user: account }, version: 1,
  })), user)
  await page.route(url => url.pathname.startsWith('/api/'), async route => {
    const url = new URL(route.request().url())
    const reply = (data: unknown) => route.fulfill({ json: { code: 200, data } })
    if (url.pathname === '/api/auth/me') return reply(user)
    if (url.pathname === '/api/orgs/current') return reply({ id: 1, name: '测试组织', enabledPacks: '[]' })
    if (url.pathname === '/api/notifications/unread-count') return reply(0)
    if (url.pathname === '/api/materials') return reply({ records: [material], total: 1 })
    if (url.pathname === '/api/articles' || url.pathname === '/api/activities') return reply({ records: [], total: 0 })
    if (url.pathname === '/api/activities/7') return reply(activity)
    if (url.pathname === '/api/activities/7/detail') {
      return reply({ activity, plan: null, agendas: [], seatZones: {}, score: { rules: [], records: [] }, tasks: [], signinCount: 0 })
    }
    return reply([])
  })
}

function uploadKey(body: string) {
  return /name="uploadRequestId"\r\n\r\n([a-f0-9-]{36})/.exec(body)?.[1]
}

test('预览可以中止，重试后下载等待超过旧的 30 秒上限', async ({ page }) => {
  test.setTimeout(80_000)
  await prepare(page)
  let interrupted = 0
  let attempt = 0
  const server = createServer((_req, res) => {
    attempt++
    res.writeHead(200, { 'Content-Type': 'image/png', 'Content-Length': png.length })
    res.write(png.subarray(0, 16))
    const delay = attempt === 1 ? 30_000 : attempt === 2 ? 350 : 32_000
    const timer = setTimeout(() => res.end(png.subarray(16)), delay)
    res.on('close', () => {
      clearTimeout(timer)
      if (!res.writableFinished) interrupted++
    })
  })
  await new Promise<void>(resolve => server.listen(0, '127.0.0.1', resolve))
  const address = server.address()
  if (!address || typeof address === 'string') throw new Error('Expected local transfer server address')
  try {
    await page.route('**/api/files/9/download', route =>
      route.continue({ url: `http://127.0.0.1:${address.port}/file` }))
    await page.goto('/archive/materials')
    await page.getByRole('button', { name: /预览$/ }).click()
    const modal = page.getByRole('dialog', { name: /慢网图片/ })
    await expect(modal.getByRole('progressbar', { name: '正在读取文件' })).toHaveAttribute('value', String(Math.floor(16 / png.length * 100)))
    await modal.getByRole('button', { name: '取消预览' }).click()
    await expect(modal.getByText('已取消预览')).toBeVisible()
    await expect.poll(() => interrupted).toBe(1)
    await modal.getByRole('button', { name: '重试预览' }).click()
    await expect(modal.getByRole('img', { name: '慢网图片.png' })).toBeVisible()
    const downloaded = page.waitForEvent('download', { timeout: 45_000 })
    const started = Date.now()
    await modal.getByRole('button', { name: /下载$/ }).click()
    await expect(modal.getByRole('progressbar', { name: '正在下载' })).toBeVisible()
    const download = await downloaded
    expect(Date.now() - started).toBeGreaterThan(30_000)
    expect(await readFile((await download.path())!)).toEqual(png)
  } finally {
    server.closeAllConnections()
    await new Promise<void>(resolve => server.close(() => resolve()))
  }
})

test('活动材料取消上传时不执行关联，关联回执丢失后重试复用原提交', async ({ page }) => {
  await prepare(page)
  const uploads: (string | undefined)[] = []
  const links: { fileId: number; createRequestId: string }[] = []
  let release!: () => void
  const blocked = new Promise<void>(resolve => { release = resolve })
  await page.route('**/api/files/upload', async route => {
    uploads.push(uploadKey(route.request().postData() ?? ''))
    if (uploads.length === 1) await blocked
    await route.fulfill({ json: { code: 200, data: { id: 111, filename: '材料.txt' } } }).catch(() => {})
  })
  await page.route('**/api/materials', async route => {
    if (route.request().method() === 'GET') return route.fallback()
    links.push(route.request().postDataJSON())
    if (links.length === 1) return route.abort('connectionreset')
    return route.fulfill({ json: { code: 200, data: null } })
  })
  try {
    await page.goto('/activities/7?tab=materials')
    await page.getByRole('button', { name: /上传材料$/ }).click()
    const drawer = page.getByRole('dialog', { name: /上传活动材料/ })
    await drawer.locator('input[type="file"]').setInputFiles({
      name: '材料.txt', mimeType: 'text/plain', buffer: Buffer.from('Concerto slow upload fixture'),
    })
    const save = drawer.getByRole('button', { name: '上传并关联', exact: true })
    await save.click()
    await expect.poll(() => uploads.length).toBe(1)
    await drawer.getByRole('button', { name: '取消上传' }).click()
    await expect(drawer.getByRole('button', { name: '取消上传' })).toHaveCount(0)
    release()
    expect(links).toEqual([])
    await save.click()
    await expect.poll(() => links.length).toBe(1)
    await expect(drawer.getByText('未收到关联确认，请重试当前提交。')).toBeVisible()
    await expect(drawer.getByRole('button', { name: '选择文件' })).toBeDisabled()
    await drawer.getByRole('button', { name: '重试关联' }).click()
    await expect(drawer).toBeHidden()
    expect(uploads).toEqual([expect.any(String), uploads[0]])
    expect(links[0]).toMatchObject({ fileId: 111, createRequestId: expect.stringMatching(/^[a-f0-9-]{36}$/) })
    expect(links).toEqual([links[0], links[0]])
  } finally { release() }
})

test('资料归档的上传失败后可以重试原文件', async ({ page }) => {
  await prepare(page)
  const payloads: string[] = []
  await page.route('**/api/files/upload', async route => {
    payloads.push(route.request().postData() ?? '')
    if (payloads.length === 1) return route.abort('connectionreset')
    return route.fulfill({ json: { code: 200, data: { id: 111, filename: '归档.txt' } } })
  })
  await page.goto('/archive/materials')
  await page.getByRole('button', { name: /上传材料$/ }).click()
  const drawer = page.getByRole('dialog', { name: /上传材料/ })
  await drawer.locator('input[type="file"]').setInputFiles({
    name: '归档.txt', mimeType: 'text/plain', buffer: Buffer.from('original selected attachment'),
  })
  await drawer.getByRole('button', { name: '重试上传' }).click()
  await expect(page.getByText('文件 归档.txt 上传成功')).toBeVisible()
  expect(payloads).toHaveLength(2)
  expect(payloads.every(body => body.includes('original selected attachment'))).toBe(true)
  expect(payloads.map(uploadKey)).toEqual([expect.any(String), uploadKey(payloads[0])])
})

test('推文长图可以取消，重试沿用上传标识并只添加一次', async ({ page }) => {
  await prepare(page)
  const uploads: (string | undefined)[] = []
  let release!: () => void
  const blocked = new Promise<void>(resolve => { release = resolve })
  await page.route('**/api/files/upload', async route => {
    uploads.push(uploadKey(route.request().postData() ?? ''))
    if (uploads.length === 1) await blocked
    await route.fulfill({ json: { code: 200, data: { id: 101, filename: '长图.png' } } }).catch(() => {})
  })
  await page.route('**/api/files/101/download', route => route.fulfill({ contentType: 'image/png', body: png }))
  try {
    await page.goto('/content/articles')
    await page.getByRole('button', { name: /撰写推文$/ }).click()
    const workspace = page.locator('.form-workspace')
    await workspace.locator('input[type="file"]').setInputFiles({ name: '长图.png', mimeType: 'image/png', buffer: png })
    await expect(workspace.getByRole('progressbar', { name: '正在上传长图' })).toBeVisible()
    const save = workspace.getByRole('button', { name: /^保\s*存$/ })
    await expect(save).toBeDisabled()
    await expect.poll(() => uploads.length).toBe(1)
    await workspace.getByRole('button', { name: '取消上传' }).click()
    await expect(workspace.locator('img[src="/api/files/101/download"]')).toHaveCount(0)
    release()
    await workspace.getByRole('button', { name: '重试上传' }).click()
    await expect(workspace.locator('img[src="/api/files/101/download"]')).toHaveCount(1)
    await expect(save).toBeEnabled()
    expect(uploads).toEqual([expect.any(String), uploads[0]])
  } finally { release() }
})

test('群聊二维码断线后重试时复用上传标识', async ({ page }) => {
  await prepare(page)
  const uploads: (string | undefined)[] = []
  await page.route('**/api/files/upload', route => {
    uploads.push(uploadKey(route.request().postData() ?? ''))
    if (uploads.length === 1) return route.abort('connectionreset')
    return route.fulfill({ json: { code: 200, data: { id: 102, filename: '群聊.png' } } })
  })
  await page.goto('/archive/group-chats')
  await page.getByRole('button', { name: /新增群聊/ }).click()
  const drawer = page.getByRole('dialog', { name: '新增群聊' })
  await drawer.locator('input[type="file"]').setInputFiles({ name: '群聊.png', mimeType: 'image/png', buffer: png })
  await drawer.getByRole('button', { name: '重试上传' }).click()
  await expect(drawer.getByText('已上传', { exact: true })).toBeVisible()
  expect(uploads).toEqual([expect.any(String), uploads[0]])
})
