import { defineConfig } from '@playwright/test'
const baseURL = 'http://127.0.0.1:15173'
export default defineConfig({
  testDir: 'tests',
  testMatch: '*.spec.ts',
  timeout: 60000,
  use: { baseURL, actionTimeout: 10000 },
  webServer: [
    { command: 'node tests/model.mjs', port: 18999 },
    {
      command:
        'pnpm exec vite build --outDir dist-e2e && pnpm exec vite preview --outDir dist-e2e --port 15173',
      url: baseURL,
      env: {
        VITE_OIDC_ISSUER: 'http://127.0.0.1:18180/realms/babata',
        BABATA_API_URL: 'http://127.0.0.1:18089',
      },
    },
  ],
})
