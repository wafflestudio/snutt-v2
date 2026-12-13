// Next 서버 프로세스에 --require 로 얹는다. 랩 API 로 나가는 서버 쪽 fetch 에 클라이언트 표시 헤더를 붙인다.
const client = process.env.CUTOVER_CLIENT;
const original = globalThis.fetch;
if (client && typeof original === 'function') {
  globalThis.fetch = function taggedFetch(input, init = {}) {
    const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
    if (!/^https?:\/\/(localhost|127\.0\.0\.1)[:/]/.test(url)) return original(input, init);
    const headers = new Headers(init.headers ?? (typeof input === 'object' && 'headers' in input ? input.headers : undefined));
    headers.set('x-cutover-client', client);
    return original(input, { ...init, headers });
  };
}
