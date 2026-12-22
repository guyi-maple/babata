import { defineConfig } from '@playwright/test'
const baseURL = 'http://127.0.0.1:15173'
export default defineConfig({
  testDir: 'tests',
  testMatch: '*.spec.ts',
  timeout: 120000,
  expect: {timeout: 12000},
  use: { baseURL, actionTimeout: 25000,
    launchOptions: { executablePath: process.env.STUDIO_CHROMIUM },
    screenshot: 'only-on-failure',
  },
  webServer: [
    { command: 'node tests/model.mjs', port: 18999 },
    {
      command:
        'node_modules/.bin/vite build --outDir dist-e2e && node_modules/.bin/vite preview --outDir dist-e2e --port 15173',
      url: baseURL,
      env: {
        VITE_OIDC_ISSUER: process.env.STUDIO_ISSUER || 'http://127.0.0.1:18180/realms/babata',
        BABATA_API_URL: 'http://127.0.0.1:18089',
      },
    },
  ],
})
