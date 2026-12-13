import { cache } from 'react';
import { load } from 'cheerio';
import { publicHeaders, springOrigin } from './spring';

// 본문을 React로 옮기는 동안 번역 문구와 정적 리소스 버전의 기준은 기존 Spring 뷰다.
// 익명 GET에서 표시용 필드만 꺼낸다. 원본 HTML, 회원 세션, CSRF 토큰은 직렬화하지 않는다.
export const randomTravelView = cache(async () => {
  const response = await fetch(springOrigin + '/random-travel', {
    headers: await publicHeaders('text/html'), cache: 'no-store', redirect: 'error', signal: AbortSignal.timeout(8000),
  });
  if (!response.ok) throw new Error('Spring random travel view unavailable');
  const $ = load(await response.text());
  function required(value: string | undefined, field: string) {
    if (!value) throw new Error('Missing Spring view field: ' + field);
    return value;
  }
  function label(selector: string) { return required($(selector).first().text().trim(), selector); }
  const messages = Object.fromEntries(Object.entries($('#random-travel-i18n').attr() ?? {})
    .filter(([name]) => /^data-[a-z-]+$/.test(name)));
  for (const key of ['data-preview-domestic', 'data-preview-overseas', 'data-phase-selecting', 'data-draw-button', 'data-empty-title', 'data-error-title']) {
    required(messages[key], key);
  }
  const styles = $('link[rel="stylesheet"]').toArray().map(el => $(el).attr('href') ?? '')
    .filter(href => /^\/css\/[\w-]+\.css$/.test(href));
  const script = $('script[src]').toArray().map(el => $(el).attr('src'))
    .find(src => src && /^\/js\/random-travel-[\da-f]+\.js$/.test(src));
  if (!styles.some(src => /^\/css\/random-travel-[\da-f]+\.css$/.test(src))) throw new Error('Missing Spring versioned stylesheet');
  const image = required($('.random-travel-decoration img').attr('src'), 'decoration');
  if (!/^\/images\/[\w./-]+$/.test(image)) throw new Error('Expected a local decoration');
  const social = $('meta[property^="og:"], meta[name^="twitter:"]').toArray().map(el => ({
    property: $(el).attr('property'), name: $(el).attr('name'), content: $(el).attr('content'),
  }));
  const alternateLanguages = $('link[rel="alternate"][hreflang][href]').toArray().map(el => ({
    language: $(el).attr('hreflang')!, href: $(el).attr('href')!,
  }));
  // 구조화 데이터만 다시 직렬화하며, JSON 문자열이 script 요소를 닫을 수 없도록 이스케이프한다.
  const structuredData = $('script[type="application/ld+json"]').toArray()
    .map(el => JSON.stringify(JSON.parse($(el).text())).replace(/</g, '\\u003c'));
  return {
    language: required($('html').attr('lang'), 'lang'), bodyClass: $('body').attr('class'),
    title: label('title'), description: $('meta[name="description"]').attr('content'),
    canonical: required($('link[rel="canonical"]').attr('href'), 'canonical'), social, alternateLanguages, structuredData,
    styles, script: required(script, 'script'), image, messages,
    eyebrow: label('.random-travel-eyebrow'), heading: label('#random-travel-title'), subtitle: label('.random-travel-subtitle'),
    scopeLabel: required($('#random-scope-group').attr('aria-label'), 'scope'),
    domestic: label('[data-random-scope="domestic"]'), overseas: label('[data-random-scope="overseas"]'),
  };
});
