#!/usr/bin/env node
// 테마 마켓에는 mock 모드가 없다. 셀렉터·흐름을 확인하려고 쓰는 엔드포인트만 흉내 내는 최소 스텁 (포트 18090).
// 게시/내리기/다운로드는 메모리 상태를 바꾼다. 랩 단계에서는 쓰지 않는다.
import http from 'node:http';

const PORT = Number(process.env.STUB_PORT ?? 18090);
const ME = { id: 'u-me', email: 'me@snu.ac.kr', localId: 'tmme', nickname: { nickname: '컷오버', tag: '0001' } };
const colors = (seed) => Array.from({ length: 4 }, (_, i) => ({ bg: `#${((seed * 40 + i * 50) % 255).toString(16).padStart(2, '0')}8899`, fg: '#ffffff' }));
const theme = (id, userId, name, status, publishName) => ({
  id,
  userId,
  name,
  colors: colors(id.length + name.length),
  isCustom: true,
  status,
  ...(publishName ? { publishInfo: { publishName, authorName: userId === ME.id ? '컷오버' : '다른사람', downloads: 3 } } : {}),
});

const themes = [
  theme('t-mine-1', ME.id, '내 첫 테마', 'BASIC'),
  theme('t-mine-2', ME.id, '내 둘째 테마', 'PUBLISHED', '내가 올린 둘째'),
  theme('t-mine-dl', ME.id, '받은 테마', 'DOWNLOADED'),
  theme('t-best-1', 'u-other', '인기 테마', 'PUBLISHED', '인기 테마 하나'),
  theme('t-best-2', 'u-other', '인기 테마2', 'PUBLISHED', '인기 테마 둘'),
  theme('t-friend-1', 'u-friend', '친구 테마', 'PUBLISHED', '친구가 올린 테마'),
];
const page = (list) => ({ content: list, totalCount: list.length });

const cors = {
  'access-control-allow-origin': '*',
  'access-control-allow-headers': 'content-type, x-access-token, x-access-apikey',
  'access-control-allow-methods': 'GET, POST, DELETE, OPTIONS',
};

http
  .createServer((req, res) => {
    const url = new URL(req.url, 'http://x');
    const send = (status, body) => {
      res.writeHead(status, { 'content-type': 'application/json', ...cors });
      res.end(JSON.stringify(body));
    };
    if (req.method === 'OPTIONS') return send(204, {});
    if (url.pathname === '/health') return send(200, { ok: true });
    if (req.headers['x-access-token'] !== 'stub-token' && url.pathname !== '/health')
      return send(403, { errcode: 8194, message: 'wrong token', displayMessage: '잘못된 토큰' });

    let body = '';
    req.on('data', (c) => (body += c));
    req.on('end', () => {
      const json = body ? JSON.parse(body) : {};
      const m = url.pathname.match(/^\/v1\/themes\/([^/]+)\/(publish|download)$/);
      if (req.method === 'GET' && url.pathname === '/v1/users/me') return send(200, ME);
      if (req.method === 'GET' && url.pathname === '/v1/themes') return send(200, themes.filter((t) => t.userId === ME.id));
      if (req.method === 'GET' && url.pathname === '/v1/themes/best')
        return send(200, page(Number(url.searchParams.get('page')) > 1 ? [] : themes.filter((t) => t.status === 'PUBLISHED')));
      if (req.method === 'GET' && url.pathname === '/v1/themes/friends')
        return send(200, page(Number(url.searchParams.get('page')) > 1 ? [] : themes.filter((t) => t.userId === 'u-friend')));
      if (req.method === 'POST' && url.pathname === '/v1/themes/search') {
        const q = url.searchParams.get('query') ?? '';
        return send(200, page(themes.filter((t) => t.status === 'PUBLISHED' && (t.publishInfo.publishName.includes(q) || t.publishInfo.authorName.includes(q)))));
      }
      if (m) {
        const t = themes.find((x) => x.id === m[1]);
        if (!t) return send(404, { errcode: 0, displayMessage: '없는 테마' });
        if (m[2] === 'download' && req.method === 'POST') {
          themes.push({ ...theme(`dl-${Date.now()}`, ME.id, json.name, 'DOWNLOADED') });
          t.publishInfo.downloads += 1;
          return send(200, {});
        }
        if (m[2] === 'publish' && req.method === 'POST') {
          t.status = 'PUBLISHED';
          t.publishInfo = { publishName: json.publishName, authorName: json.isAnonymous ? '익명' : '컷오버', downloads: 0 };
          return send(200, {});
        }
        if (m[2] === 'publish' && req.method === 'DELETE') {
          t.status = 'BASIC';
          delete t.publishInfo;
          return send(200, {});
        }
      }
      send(404, { errcode: 0, message: `stub: ${req.method} ${url.pathname}` });
    });
  })
  .listen(PORT, () => console.log(`theme-market stub http://localhost:${PORT}`));
