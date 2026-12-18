#!/usr/bin/env node
// 랩 컨트롤 API 에서 플랫폼별 API 키를 읽어 출력한다. build.sh 가 web 키를 빌드에 넣을 때 쓴다.
const platform = process.argv[2] ?? 'web';
const base = process.env.LAB_CONTROL_URL ?? 'http://127.0.0.1:18081';
const res = await fetch(`${base}/status`).catch((e) => {
  console.error(`랩 컨트롤 API(${base})에 닿지 않는다: ${e.message}. LAB_API_KEY 를 직접 주거나 랩을 먼저 띄운다.`);
  process.exit(1);
});
const status = await res.json();
const key = (status.apiKeys ?? status.api_keys ?? {})[platform];
if (!key) {
  console.error(`/status 에 ${platform} api key 가 없다`);
  process.exit(1);
}
process.stdout.write(key);
