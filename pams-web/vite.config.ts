import { defineConfig } from 'vitest/config'
import { loadEnv } from 'vite'
import react from '@vitejs/plugin-react'
import { fileURLToPath, URL } from 'node:url'
import { isSameOriginDevRequest } from './dev/proxyOrigin'

const apiTarget = process.env.PAMS_E2E_API_TARGET ?? 'http://localhost:8080'
if (!/^http:\/\/(localhost|127\.0\.0\.1):[0-9]+$/.test(apiTarget)) throw new Error('Development API target must be local')

export default defineConfig({
  plugins: [react(), {
    name: 'local-demo-accounts',
    configureServer(server) {
      const { PAMS_DEMO_CATALOG } = loadEnv(server.config.mode, server.config.envDir, 'PAMS_DEMO_')
      if (!PAMS_DEMO_CATALOG) return
      server.middlewares.use('/demo-accounts.json', (req, res, next) => {
        if (!['127.0.0.1', '::1', '::ffff:127.0.0.1'].includes(req.socket.remoteAddress ?? '')) return next()
        res.setHeader('Cache-Control', 'no-store')
        res.setHeader('Content-Type', 'application/json')
        res.end(PAMS_DEMO_CATALOG)
      })
    },
  }],
  resolve: {
    alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) },
  },
  define: {
    global: 'globalThis',
  },
  server: {
    port: 3000,
    strictPort: true,
    proxy: {
      '/api': {
        target: apiTarget,
        changeOrigin: true,
        configure(proxy) {
          proxy.on('proxyReq', (proxyReq, request) => {
            // Host is rewritten by changeOrigin; keep same-origin browser requests
            // same-origin upstream, without normalizing requests from other sites.
            if (isSameOriginDevRequest(request.headers.origin, request.headers.host)) {
              proxyReq.setHeader('Origin', new URL(apiTarget).origin)
            }
          })
        },
      },
      '/uploads': { target: apiTarget, changeOrigin: true },
      '/ws': { target: apiTarget, ws: true },
    },
  },
  preview: {
    strictPort: false,
  },
  test: {
    environment: 'node',
    globals: true,
    // e2e 目录是 Playwright 用例（npm run test:e2e），不能被 vitest 收集：
    // 两者 test()/describe() 签名不兼容，混跑会直接报 "did not expect test.describe() to be called here"。
    exclude: ['**/node_modules/**', '**/dist/**', 'e2e/**'],
  },
})
