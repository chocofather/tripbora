import assert from 'node:assert/strict';
import { load } from 'cheerio';
import { chromium } from 'playwright-core';

const spring = 'http://127.0.0.1:8181';
const preview = 'http://127.0.0.1:8183';
const screenWidths = [360, 390, 430, 768, 1440];
const scenarios = [
  ...screenWidths.map(width => ({width, language: 'ko'})),
  ...['en', 'ja', 'zh-CN', 'zh-TW'].map(language => ({width: 390, language})),
];

// 추천이 없는 DEV에서도 성공·오류·다시 뽑기 동작을 브라우저 안에서 재현한다.
const sample = {
  scope: 'overseas', countryId: 31, countryName: 'Test country', regionId: 51, regionName: 'Test region',
  recommendedDestinations: [{destinationId: 101, destinationName: 'Test destination', detailUrl: '/destinations/101',
    regionName: 'Test region', shortDescription: 'Test description', imageUrl: null, imageNoDerivatives: true}],
};

function captureFeature() {
  const section = document.querySelector('.random-travel-page');
  const origin = section.getBoundingClientRect();
  function describe(element) {
    const box = element.getBoundingClientRect();
    const css = getComputedStyle(element);
    return {
      tag: element.tagName,
      attrs: [...element.attributes].map(a => [a.name, a.value]).sort(),
      text: [...element.childNodes].filter(n => n.nodeType === Node.TEXT_NODE).map(n => n.textContent.trim()).filter(Boolean),
      box: [box.width, box.height, box.width ? box.x - origin.x : 0, box.height ? box.y - origin.y : 0],
      style: [css.display, css.fontFamily, css.fontSize, css.lineHeight, css.color, css.backgroundColor, css.borderRadius],
      children: [...element.children].map(describe),
    };
  }
  return {
    section: describe(section),
    labels: {...document.getElementById('random-travel-i18n').dataset},
    language: document.documentElement.lang,
    title: document.title,
    description: document.querySelector('meta[name="description"]')?.content,
    canonical: document.querySelector('link[rel="canonical"]')?.href,
    social: [...document.querySelectorAll('meta[property^="og:"], meta[name^="twitter:"]')]
      .map(el => [el.getAttribute('property') ?? el.name, el.content]).sort(),
    languages: [...document.querySelectorAll('link[rel="alternate"][hreflang]')].map(el => [el.hreflang, el.href]).sort(),
    structuredData: [...document.querySelectorAll('script[type="application/ld+json"]')].map(el => JSON.parse(el.textContent)),
    overflow: document.documentElement.scrollWidth > document.documentElement.clientWidth,
  };
}

async function exercise(browser, origin, {width, language}) {
  const mobile = width < 768;
  const context = await browser.newContext({
    viewport: {width, height: width === 1440 ? 900 : width === 768 ? 1024 : 844},
    locale: language, isMobile: mobile, hasTouch: mobile, serviceWorkers: 'block', reducedMotion: 'reduce',
  });
  try {
    await context.route('**/*', route => {
      const request = route.request();
      const localRead = new URL(request.url()).origin === origin && ['GET', 'HEAD'].includes(request.method());
      return localRead ? route.continue() : route.abort();
    });
    await context.routeWebSocket('**/*', socket => socket.close());
    const page = await context.newPage();
    const errors = [];
    const assets = [];
    page.on('pageerror', error => errors.push(error.message));
    page.on('response', response => {
      const path = new URL(response.url()).pathname;
      if (/^\/(?:css|js)\/(?:style|course-themes|random-travel)-/.test(path)) {
        assets.push([path, response.status(), response.headers()['content-type']?.split(';')[0]]);
      }
    });
    const response = await page.goto(origin + '/random-travel');
    assert.equal(response.status(), 200);
    if (origin === preview) assert.match(response.headers()['x-robots-tag'], /noindex/);
    await page.waitForFunction(() => [...document.scripts].some(s => s.src.includes('/js/random-travel-')));
    await page.evaluate(() => document.fonts.ready);
    const initial = await page.evaluate(captureFeature);
    assert.equal(initial.language, language);
    assert.equal(initial.overflow, false);
    const toggle = page.locator('[data-random-scope="overseas"]');
    if (mobile) await toggle.tap();
    else await toggle.click();
    await page.waitForSelector('[data-random-scope="overseas"][aria-pressed="true"]');

    const draw = page.locator('#random-draw-button');
    const result = page.locator('#random-result');
    const isRecommendation = r => new URL(r.url()).pathname === '/api/random-recommend';
    const [live] = await Promise.all([page.waitForResponse(isRecommendation), draw.click()]);
    assert.equal(new URL(live.url()).searchParams.get('scope'), 'overseas');
    assert.ok([200, 204].includes(live.status()), 'Spring recommendation status');
    await result.waitFor();
    if (live.status() === 204) assert.ok((await result.innerText()).includes(initial.labels.emptyTitle));
    if (live.status() === 200) await result.locator('a.random-destination-card').first().waitFor();

    // 두 화면이 같은 입력을 받았을 때의 결과와 다시 뽑기의 제외 조건을 대조한다.
    let nextStatus = 200;
    await page.route('**/api/random-recommend?**', route => route.fulfill({
      status: nextStatus, contentType: 'application/json', body: nextStatus === 200 ? JSON.stringify(sample) : '{}',
    }));
    if (width === 1440) await page.emulateMedia({reducedMotion: 'no-preference'});
    await draw.focus();
    await draw.press('Enter');
    if (width === 1440) {
      await page.locator('#random-stage:not([hidden])').waitFor();
      assert.equal(await draw.getAttribute('aria-busy'), 'true');
    }
    const sampleLink = result.locator('a[href="/destinations/101"]');
    await sampleLink.waitFor();
    assert.equal(await draw.getAttribute('aria-busy'), 'false');
    const success = await result.innerText();
    assert.ok(success.includes(sample.recommendedDestinations[0].destinationName));
    nextStatus = 500;
    const [retry] = await Promise.all([
      page.waitForResponse(isRecommendation), result.locator('button.random-redraw-button').click(),
    ]);
    assert.equal(new URL(retry.url()).searchParams.get('excludeRegionId'), '51');
    await result.getByText(initial.labels.errorTitle, {exact: true}).waitFor();
    assert.equal(errors.length, 0, errors.join('\n'));
    assert.ok(assets.some(([path]) => path.startsWith('/js/random-travel-')));
    assert.ok(assets.some(([path]) => path.startsWith('/css/random-travel-')));
    assert.ok(assets.every(([, status]) => status === 200));
    return {initial, assets: assets.sort(), liveStatus: live.status(), success, error: await result.innerText()};
  } finally {
    await context.close();
  }
}

const browser = await chromium.launch({channel: 'chrome', args: ['--disable-background-networking', '--no-proxy-server']});
try {
  const serverHtml = [];
  for (const origin of [spring, preview]) {
    assert.equal((await fetch(origin + '/api/random-recommend?scope=invalid', {redirect: 'manual'})).status, 400);
    const response = await fetch(origin + '/random-travel', {
      headers: {'User-Agent': 'Twitterbot/1.0', 'Accept-Language': 'ko'}, redirect: 'manual',
    });
    assert.equal(response.status, 200);
    const $ = load(await response.text());
    const heading = $('#random-travel-title').text();
    const title = $('head title').text();
    const canonical = $('head link[rel="canonical"]').attr('href');
    assert.ok(heading && title && canonical);
    serverHtml.push({heading, title, canonical, card: $('head meta[name="twitter:card"]').attr('content')});
  }
  assert.deepEqual(serverHtml[1], serverHtml[0], 'Server-rendered HTML before JavaScript');
  for (const scenario of scenarios) {
    const original = await exercise(browser, spring, scenario);
    const next = await exercise(browser, preview, scenario);
    assert.deepEqual(next, original, `Spring / Next ${scenario.language} ${scenario.width}px`);
    console.log(`PASS ${scenario.language} ${scenario.width}px (live HTTP ${next.liveStatus})`);
  }
} finally {
  await browser.close();
}
