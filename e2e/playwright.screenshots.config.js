// Captures the README screenshots; not part of the browser tests (playwright.config.js) or of CI.
//   docker compose -f docker-compose.demo.yml -f e2e/docker-compose.e2e.yml -f e2e/docker-compose.screenshots.yml up --build -d
//   cd e2e && npx playwright test -c playwright.screenshots.config.js
// It needs a fresh database (down -v first): the pictures show the demo data as it is right after the first start.
import { defineConfig } from '@playwright/test';

export default defineConfig({
  testDir: './screenshots',
  fullyParallel: false,
  workers: 1,
  retries: 0,
  timeout: 300_000,
  expect: { timeout: 15_000 },
  reporter: [['list']],
  outputDir: './test-results/screenshots',
  use: {
    baseURL: process.env.E2E_BASE_URL || 'http://localhost:8080',
    headless: true,
    locale: 'en-GB',
    // The demo container runs on UTC and its times carry no zone, so the browser reads them in UTC too
    timezoneId: 'UTC',
    colorScheme: 'dark',
    actionTimeout: 15_000,
    trace: 'retain-on-failure',
  },
  projects: [{ name: 'screenshots', use: { browserName: 'chromium', headless: true } }],
});
