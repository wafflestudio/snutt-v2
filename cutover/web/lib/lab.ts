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

export type Mail = { to: string; subject?: string; body: string; code?: string; at?: string };

export type TrafficEntry = { method?: string; path?: string; status?: number; errcode?: number; count?: number; [k: string]: unknown };
export type TrafficReport = {
  client: Client;
  phase: Phase;
  total?: number;
  serverErrors: TrafficEntry[];
  notFoundOrMethod: TrafficEntry[];
  authErrors: TrafficEntry[];
  raw: unknown;
};

// ---- 경로 (랩이 확정되면 이 표만 맞춘다) ---------------------------------
const PATHS = {
  status: '/status',
  mail: (to: string) => `/mail?to=${encodeURIComponent(to)}`,
  traffic: (client: Client, phase: Phase, since?: string) =>
    `/traffic/analyze?client=${client}&phase=${phase}${since ? `&since=${encodeURIComponent(since)}` : ''}`,
};

/**
 * 랩 트래픽 로그에서 요청을 이 스위트의 클라이언트로 묶는 방법.
 * 브라우저 요청은 Origin(포트)로, Next SSR 요청은 build/ssr-tag.cjs 가 붙이는 x-cutover-client 헤더로 구분된다.
 * 랩이 client 이름을 다르게 부르면 여기서 바꾼다.
 */
export const TRAFFIC_CLIENTS: Record<Client, Client[] | string[]> = {
  webclient: ['webclient'],
  'ev-web': ['ev-web', 'ev-web-ssr'],
  'theme-market': ['theme-market', 'theme-market-ssr'],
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

const personaMap: Partial<Record<Role, string>> = JSON.parse(process.env.LAB_PERSONAS ?? '{}');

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

// ---- 캡처된 메일 -----------------------------------------------------------
export async function mails(to: string): Promise<Mail[]> {
  const raw = await control<unknown>(PATHS.mail(to));
  return asArray<Mail>((raw as any)?.mails ?? raw);
}

/** 받는 주소로 since 이후에 온 가장 최근 메일. 올 때까지 기다린다. */
export async function waitForMail(to: string, { since, timeoutMs = 20_000 }: { since: Date; timeoutMs?: number }): Promise<Mail> {
  const deadline = Date.now() + timeoutMs;
  for (;;) {
    const list = (await mails(to)).filter((m) => !m.at || new Date(m.at).getTime() >= since.getTime() - 1000);
    const last = list.at(-1);
    if (last) return last;
    if (Date.now() > deadline) throw new Error(`${to} 로 온 메일이 랩에 잡히지 않았다 (since ${since.toISOString()})`);
    await new Promise((r) => setTimeout(r, 500));
  }
}

/** 메일에서 인증코드를 꺼낸다. 랩이 code 를 주면 그대로, 아니면 본문에서 찾는다. */
export function mailCode(mail: Mail): string {
  if (mail.code) return String(mail.code);
  const text = mail.body.replace(/<[^>]+>/g, ' ');
  const m = text.match(/\b(\d{6})\b/) ?? text.match(/\b([A-Za-z0-9]{6,8})\b/);
  if (!m) throw new Error(`메일 본문에서 인증코드를 찾지 못했다: ${text.slice(0, 200)}`);
  return m[1];
}

/** 아이디 찾기 메일 본문에 아이디가 들어 있는지 */
export const mailMentions = (mail: Mail, text: string) => `${mail.subject ?? ''}\n${mail.body}`.includes(text);

// ---- 트래픽 분석 -----------------------------------------------------------
export async function traffic(client: Client, phase: Phase, since?: string): Promise<TrafficReport> {
  const raw = await control<Record<string, any>>(PATHS.traffic(client, phase, since));
  return {
    client,
    phase,
    total: raw.total ?? raw.count,
    serverErrors: asArray(raw.serverErrors ?? raw['5xx'] ?? raw.server_errors),
    notFoundOrMethod: asArray(raw.notFoundOrMethod ?? raw['404_405'] ?? raw.not_found),
    authErrors: asArray(raw.authErrors ?? raw.auth_errors ?? raw.authErrcodes),
    raw,
  };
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
