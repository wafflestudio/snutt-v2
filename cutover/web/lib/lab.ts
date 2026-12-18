/**
 * 컷오버 랩 접근은 전부 이 파일을 거친다.
 * 랩 컨트롤 API 의 경로나 JSON 모양이 바뀌면 여기(PATHS, normalize*)만 고치면 된다.
 */
import { LAB_API_URL, LAB_CONTROL_URL, type Client } from './env';

export type Phase = 'v1' | 'down' | 'v2';
export type Platform = 'web' | 'android' | 'ios';

/**
 * 이 스위트가 쓰는 페르소나 역할. 랩의 페르소나 이름이 다르면 LAB_PERSONAS='{"web-main":"alice",...}' 로 잇는다.
 * 역할마다 필요한 속성은 README 의 "랩에 필요한 것" 참고.
 */
export type Role =
  | 'web-main' // PC 웹: 로컬 계정, 이메일 있음. pre 에서 UI 로 로그인해 데이터를 만든다
  | 'web-social' // PC 웹: 소셜 전용(로컬 아이디 없음). token 필요. post 에서 아이디/비밀번호 추가
  | 'web-password' // PC 웹: 로컬 계정 + 랩이 메일을 잡는 이메일. post 에서 아이디 찾기·비밀번호 재설정·변경
  | 'web-delete' // PC 웹: 버려도 되는 로컬 계정. post 에서 탈퇴
  | 'ev-android' // 강의평: 이메일 인증된 로컬 계정 (Android 컨테이너)
  | 'ev-ios' // 강의평: 이메일 인증된 로컬 계정 (iOS 컨테이너)
  | 'ev-unverified-android' // 강의평: 이메일 미인증 로컬 계정. post 에서 인증 흐름
  | 'ev-unverified-ios'
  | 'tm-android' // 테마 마켓: 로컬 계정, 커스텀 테마(미게시) 1개 이상
  | 'tm-ios';

export type Persona = {
  name: string;
  localId?: string;
  password?: string;
  email?: string;
  userId?: string;
  /** UI 로 로그인할 수 없는 페르소나(소셜 전용)의 v1 토큰 */
  token?: string;
  [extra: string]: unknown;
};

export type LabStatus = {
  phase: Phase;
  apiKeys: Partial<Record<Platform, string>>;
  personas: Record<string, Persona>;
  raw: unknown;
};

/** 랩이 잡은 메일. 랩은 본문을 html 로 준다. */
export type Mail = { seq: number; to: string; subject?: string; html: string; code?: string | null; at: string; server?: string };

/** 랩 /traffic/summary 의 한 줄: what = "METHOD /template -> status[ errcode=n][ (note)]" */
export type TrafficEntry = { what: string; count: number };
export type TrafficReport = {
  client: string;
  phase: Phase;
  total: number;
  serverErrors: TrafficEntry[];
  notFoundOrMethod: TrafficEntry[];
  authErrors: TrafficEntry[];
  otherClientErrors: TrafficEntry[];
  endpoints: string[];
  raw: unknown;
};

// ---- 경로 (랩이 확정되면 이 표만 맞춘다) ---------------------------------
const PATHS = {
  status: '/status',
  mail: (to: string) => `/mail?to=${encodeURIComponent(to)}`,
  // 같은 랩을 여러 단계·클라이언트가 함께 쓰므로 이 단계 시작 표시(scripts/stage.mjs) 뒤의 요청만 본다(랩 since=).
  traffic: (client: string, phase: Phase) =>
    `/traffic/summary?phase=${phase}&client=${encodeURIComponent(client)}` +
    (process.env.STAGE && process.env.STAGE_STARTED_AT
      ? `&since=${encodeURIComponent(`web-e2e ${process.env.STAGE} start ${process.env.STAGE_STARTED_AT}`)}`
      : ''),
  mark: (label: string) => `/traffic/mark?label=${encodeURIComponent(label)}`,
};

/**
 * 랩 트래픽 로그에서 이 스위트의 클라이언트 이름(라벨).
 * 랩은 x-cutover-client 헤더 → x-os-type/x-app-version → "web:<Origin>" 순으로 라벨을 붙인다.
 * 배포된 웹 앱은 헤더를 안 보내므로 브라우저 요청은 Origin 으로, Next SSR 요청은 build/ssr-tag.cjs 가 붙인 헤더로 잡힌다.
 */
export const TRAFFIC_CLIENTS: Record<Client, string[]> = {
  webclient: ['web:http://localhost:15173'],
  'ev-web': ['web:http://localhost:15174', 'ev-web-ssr'],
  'theme-market': ['web:http://localhost:15175', 'theme-market-ssr'],
};

async function control<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(LAB_CONTROL_URL + path, init);
  if (!res.ok) throw new Error(`lab control ${init?.method ?? 'GET'} ${path} -> ${res.status} ${await res.text()}`);
  return (await res.json()) as T;
}

const asArray = <T>(v: unknown): T[] => (Array.isArray(v) ? (v as T[]) : []);

// ---- 상태 / 페르소나 -------------------------------------------------------
let cachedStatus: LabStatus | undefined;

export async function labStatus({ fresh = false } = {}): Promise<LabStatus> {
  if (cachedStatus && !fresh) return cachedStatus;
  const raw = await control<Record<string, any>>(PATHS.status);
  const personasRaw = raw.personas ?? {};
  const personas: Record<string, Persona> = {};
  if (Array.isArray(personasRaw)) for (const p of personasRaw) personas[p.name] = p;
  else for (const [name, p] of Object.entries<any>(personasRaw)) personas[name] = { name, ...p };
  for (const p of Object.values(personas)) {
    // 흔한 표기 차이를 흡수한다
    p.localId ??= (p as any).local_id ?? (p as any).id;
    p.userId ??= (p as any).user_id;
  }
  cachedStatus = { phase: raw.phase, apiKeys: raw.apiKeys ?? raw.api_keys ?? {}, personas, raw };
  return cachedStatus;
}

/**
 * 역할 → 랩 페르소나 기본 연결. rich 와 같은 데이터를 가진 webrich 를 쓴다(같은 랩에서 Android·iOS 가 rich 를 바꾸므로).
 * 랩에 이메일 인증된 로컬 계정이 rich 하나뿐이라 ev-ios 는 friend 를 pre(v1)에서 UI 로 인증해 쓴다.
 * 커스텀 테마도 rich 에만 있어서(이미 게시됨) 테마 마켓 pre 는 네이티브처럼 API 로 커스텀 테마를 만든다.
 */
const DEFAULT_PERSONAS: Record<Role, string> = {
  'web-main': 'webrich',
  'web-delete': 'newbie',
  'web-social': 'kakao',
  'web-password': 'multi',
  'ev-android': 'webrich',
  'ev-ios': 'friend',
  'ev-unverified-android': 'unverified',
  'ev-unverified-ios': 'admin',
  'tm-android': 'webrich',
  'tm-ios': 'friend',
};
const personaMap: Record<Role, string> = { ...DEFAULT_PERSONAS, ...JSON.parse(process.env.LAB_PERSONAS ?? '{}') };

export async function persona(role: Role): Promise<Persona> {
  const { personas } = await labStatus();
  const name = personaMap[role] ?? role;
  const p = personas[name];
  if (!p) throw new Error(`랩 /status 에 페르소나 '${name}'(역할 ${role}) 가 없다. 있는 것: ${Object.keys(personas).join(', ')}`);
  return p;
}

export async function apiKey(platform: Platform): Promise<string> {
  const { apiKeys } = await labStatus();
  const key = apiKeys[platform];
  if (!key) throw new Error(`랩 /status 에 ${platform} api key 가 없다`);
  return key;
}

/**
 * 시간표가 쓰는 테마의 색 수. 사용자 테마면 그 테마의 색 수, 기본 테마면 9.
 * PC 웹은 테마와 상관없이 SNUTT 1~9 를 보여 주지만, 이관은 사용자 테마의 팔레트 밖 번호를 팔레트 안으로 접는다.
 * pre(v1)에서만 부른다. 화면에 테마 정보가 없어 네이티브 앱처럼 API 로 읽는다.
 */
export async function nativeTimetableThemeColorCount(platform: Exclude<Platform, 'web'>, token: string, title: string): Promise<number> {
  const headers = { 'x-access-apikey': await apiKey(platform), 'x-access-token': token, 'x-cutover-client': `native-emu-${platform}` };
  const get = async (path: string) => {
    const res = await fetch(`${LAB_API_URL}${path}`, { headers });
    const body = (await res.json().catch(() => null)) as any;
    if (!res.ok) throw new Error(`GET ${path} -> ${res.status} ${JSON.stringify(body)}`);
    return body;
  };
  const tables = (await get('/v1/tables')) as any[];
  const found = tables.filter((t) => t.title === title);
  if (found.length !== 1) throw new Error(`GET /v1/tables 에서 '${title}' 시간표가 ${found.length}개다`);
  const table = await get(`/v1/tables/${found[0]._id}`);
  if (!table.themeId) return 9;
  const theme = await get(`/v1/themes/${table.themeId}`);
  return Array.isArray(theme.colors) && theme.colors.length > 0 ? theme.colors.length : 9;
}

// ---- 캡처된 메일 -----------------------------------------------------------
export async function mails(to: string): Promise<Mail[]> {
  return asArray<Mail>(await control<unknown>(PATHS.mail(to)));
}

/** 지금까지 그 주소로 온 마지막 메일 번호. 메일을 부르는 동작 직전에 잡아 두고 waitForMail 에 넘긴다. */
export async function lastMailSeq(to: string): Promise<number> {
  return Math.max(0, ...(await mails(to)).map((m) => m.seq));
}

/** afterSeq 다음에 그 주소로 온 첫 메일(withCode 면 코드가 든 메일). 올 때까지 기다린다. */
export async function waitForMail(to: string, { afterSeq, withCode = false, timeoutMs = 20_000 }: { afterSeq: number; withCode?: boolean; timeoutMs?: number }): Promise<Mail> {
  const deadline = Date.now() + timeoutMs;
  for (;;) {
    const found = (await mails(to)).filter((m) => m.seq > afterSeq && (!withCode || m.code)).sort((a, b) => a.seq - b.seq)[0];
    if (found) return found;
    if (Date.now() > deadline) throw new Error(`${to} 로 온 메일(seq > ${afterSeq}${withCode ? ', 코드 있음' : ''})이 랩에 잡히지 않았다`);
    await new Promise((r) => setTimeout(r, 500));
  }
}

/** 메일의 인증코드. 랩이 본문에서 뽑아 준 code 를 쓴다. */
export function mailCode(mail: Mail): string {
  if (mail.code) return String(mail.code);
  throw new Error(`랩이 메일에서 코드를 찾지 못했다: ${mail.subject} ${mail.html.replace(/<[^>]+>/g, ' ').slice(0, 200)}`);
}

/** 메일 제목·본문에 글자가 있는지 (아이디 찾기 메일의 아이디 등) */
export const mailMentions = (mail: Mail, text: string) => `${mail.subject ?? ''}\n${mail.html}`.includes(text);

// ---- 트래픽 분석 -----------------------------------------------------------
export async function traffic(client: string, phase: Phase): Promise<TrafficReport> {
  const raw = await control<{ total: number; groups: any[] }>(PATHS.traffic(client, phase));
  const groups = raw.groups ?? [];
  const all = (key: string) => groups.flatMap((g) => asArray<TrafficEntry>(g[key]));
  return {
    client,
    phase,
    total: groups.reduce((n, g) => n + (g.requests ?? 0), 0),
    serverErrors: all('serverErrors'),
    notFoundOrMethod: all('notServed'),
    authErrors: all('authErrors'),
    otherClientErrors: all('otherClientErrors'),
    endpoints: groups.flatMap((g) => asArray<string>(g.endpoints)),
    raw,
  };
}

/** 트래픽 기록에 표지를 남긴다 (단계 시작·끝을 기록에서 찾기 쉽게) */
export async function trafficMark(label: string) {
  await control(PATHS.mark(label), { method: 'POST' });
}

/** "POST /v1/auth/login_local -> 404 errcode=..." 를 나눈다 */
export function parseWhat(what: string) {
  const m = what.match(/^(\S+) (\S+) -> (\d+)/);
  return m ? { method: m[1], template: m[2], status: Number(m[3]) } : undefined;
}

// ---- 네이티브 앱 흉내: 웹뷰 페르소나의 토큰 발급 ---------------------------
/**
 * 네이티브 앱이 하는 로컬 로그인. 웹뷰에는 로그인 화면이 없고 앱이 쿠키로 토큰을 넘긴다.
 * pre(v1) 에서만 부른다. post 는 pre 에서 받은 토큰을 그대로 쓴다(앱은 토큰을 다시 받지 않는다).
 */
export async function nativeLogin(platform: Exclude<Platform, 'web'>, p: Persona): Promise<{ token: string; userId?: string }> {
  if (p.token && !p.password) return { token: p.token, userId: p.userId };
  const res = await fetch(`${LAB_API_URL}/v1/auth/login_local`, {
    method: 'POST',
    headers: {
      'content-type': 'application/json',
      'x-access-apikey': await apiKey(platform),
      'x-cutover-client': `native-emu-${platform}`,
    },
    body: JSON.stringify({ id: p.localId, password: p.password }),
  });
  const body = (await res.json().catch(() => null)) as any;
  if (!res.ok || !body?.token) throw new Error(`login_local(${p.name}) -> ${res.status} ${JSON.stringify(body)}`);
  return { token: body.token, userId: body.user_id };
}

/**
 * 네이티브 앱의 "더보기 > 커스텀 테마" 만들기. 테마 마켓 웹에는 만드는 화면이 없고 앱이 만든다.
 * pre(v1)에서 게시할 커스텀 테마가 없는 페르소나에 쓴다.
 */
export async function nativeCreateCustomTheme(platform: Exclude<Platform, 'web'>, token: string, name: string) {
  const res = await fetch(`${LAB_API_URL}/v1/themes`, {
    method: 'POST',
    headers: { 'content-type': 'application/json', 'x-access-apikey': await apiKey(platform), 'x-access-token': token, 'x-cutover-client': `native-emu-${platform}` },
    body: JSON.stringify({ name, colors: [{ bg: '#1E90FF', fg: '#ffffff' }, { bg: '#FF6347', fg: '#ffffff' }, { bg: '#3CB371', fg: '#ffffff' }] }),
  });
  const body = (await res.json().catch(() => null)) as any;
  if (!res.ok || !body?.id) throw new Error(`POST /v1/themes -> ${res.status} ${JSON.stringify(body)}`);
  return body as { id: string; name: string };
}
