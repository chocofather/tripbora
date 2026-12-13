import { cookies, headers } from 'next/headers';

// POC는 사용자가 기동한 독립 DEV의 익명 읽기 경로만 사용한다.
export const springOrigin = 'http://127.0.0.1:8181';

export async function publicHeaders(accept: string) {
  const incoming = await headers();
  const result = new Headers({ Accept: accept });
  const language = incoming.get('accept-language');
  if (language) result.set('Accept-Language', language);

  const jar = await cookies();
  const localeCookies: string[] = [];
  for (const name of ['TRIPBORA_LOCALE', 'TRAVEL_DIARY_LOCALE']) {
    const value = jar.get(name)?.value;
    if (value && /^[A-Za-z0-9_-]{1,32}$/.test(value)) localeCookies.push(`${name}=${value}`);
  }
  if (localeCookies.length) result.set('Cookie', localeCookies.join('; '));
  return result;
}
