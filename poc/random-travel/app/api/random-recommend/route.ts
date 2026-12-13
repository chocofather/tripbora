import { publicHeaders, springOrigin } from '../../../lib/spring';

// 공개 추천 GET의 검증·지역 선택·번역·HTTP 상태 처리는 기존 Spring 서비스가 담당한다.
export async function GET(request: Request) {
  const target = new URL('/api/random-recommend', springOrigin);
  const incoming = new URL(request.url).searchParams;
  for (const name of ['scope', 'excludeRegionId']) {
    for (const value of incoming.getAll(name)) target.searchParams.append(name, value);
  }
  try {
    const upstream = await fetch(target, { headers: await publicHeaders('application/json'),
      cache: 'no-store', redirect: 'error', signal: AbortSignal.timeout(8000) });
    const headers = new Headers({ 'Cache-Control': 'no-store' });
    const mime = upstream.headers.get('content-type');
    if (mime) headers.set('Content-Type', mime);
    return new Response(upstream.status === 204 ? null : upstream.body, { status: upstream.status, headers });
  } catch {
    return new Response(null, { status: 502, headers: { 'Cache-Control': 'no-store' } });
  }
}
