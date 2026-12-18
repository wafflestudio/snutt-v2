# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: tests/theme-market/tm.post-survival.spec.ts >> 기존 세션: 내 테마가 컷오버 전과 같고(내 테마로 인식되고) 게시 상태가 남아 있다
- Location: tests/theme-market/tm.post-survival.spec.ts:15:1

# Error details

```
Error: 게시한 내 테마 시트가 컷오버 전과 같아야 한다

expect(received).toBe(expected) // Object.is equality

Expected: "취소 | 내가 올린 테마 | 내리기 | 테마명 | 컷오버 테마 android mxt1h6sd | 색상1"
Received: "취소 | 내가 올린 테마 | 내리기 | 테마명 | 컷오버 android mxt1h6sd | 색상1"
```

# Page snapshot

```yaml
- generic [active] [ref=e1]:
  - generic [ref=e2]:
    - generic [ref=e3]:
      - searchbox "테마를 검색해보세요" [ref=e5]
      - generic [ref=e6]:
        - link "테마 다운로드" [ref=e8] [cursor=pointer]:
          - /url: /download
        - link "내 테마 올리기" [ref=e10] [cursor=pointer]:
          - /url: /my
    - generic [ref=e12]:
      - text: 나의 커스텀 테마
      - generic [ref=e14]:
        - article [ref=e15]:
          - generic [ref=e20]: 컷오버 테마 android mxt1h6sd
        - article [ref=e21]:
          - generic [ref=e25]: 랩 테마
      - paragraph [ref=e26]:
        - strong [ref=e27]: 더보기 > 커스텀 테마
        - text: 에서 새로운 테마를 만들고, 개별 시간표에서 적용할 수 있어요.
  - generic [ref=e29]:
    - generic [ref=e30]:
      - generic [ref=e31]: 취소
      - generic [ref=e32]: 내가 올린 테마
      - generic [ref=e33]: 내리기
    - generic [ref=e35]:
      - generic [ref=e36]:
        - generic [ref=e37]: 테마명
        - generic [ref=e38]: 컷오버 android mxt1h6sd
      - generic [ref=e39]:
        - generic [ref=e41]: 색상1
        - generic [ref=e46]: 색상2
        - generic [ref=e51]: 색상3
      - generic [ref=e55]:
        - paragraph [ref=e56]: 미리보기
        - img [ref=e58]
  - alert [ref=e99]
```

# Test source

```ts
  1  | /**
  2  |  * post-survival (랩 phase v2): pre 의 쿠키(v1 토큰)로 다시 연 테마 마켓이 같은 내 테마를 보이고 내 테마로 인식하는지.
  3  |  */
  4  | import { expect, test } from '../../lib/fixtures';
  5  | import { loadJson, requireStorage } from '../../lib/state';
  6  | import { captureMyReference, openThemeMarket, tmState, type TmCreated } from './shared';
  7  | 
  8  | // 테스트끼리 기대는 데이터가 없도록 짰다. 하나가 실패해도 나머지 기능은 계속 본다(serial 이면 뒤가 건너뛰어진다).
  9  | 
  10 | const restored = async (newContext: Parameters<typeof openThemeMarket>[0], native: 'android' | 'ios') => {
  11 |   const created = loadJson<TmCreated>(tmState(native));
  12 |   return { created, ...(await openThemeMarket(newContext, native, { token: created.token, storageState: requireStorage(`tm-${native}`) })) };
  13 | };
  14 | 
  15 | test('기존 세션: 내 테마가 컷오버 전과 같고(내 테마로 인식되고) 게시 상태가 남아 있다', async ({ newContext, native }) => {
  16 |   const { created, tm } = await restored(newContext, native);
  17 |   await captureMyReference(tm);
  18 |   await tm.openSheet(tm.myCard(created.publishedTheme), '내가 올린 테마');
  19 |   const sheetText = (await tm.sheet.innerText()).split('\n').map((l) => l.trim()).filter(Boolean).slice(0, 6).join(' | ');
> 20 |   expect(sheetText, '게시한 내 테마 시트가 컷오버 전과 같아야 한다').toBe(created.sheetText);
     |                                                   ^ Error: 게시한 내 테마 시트가 컷오버 전과 같아야 한다
  21 |   await tm.closeSheet();
  22 | 
  23 |   for (const name of created.seededPublished) {
  24 |     await tm.openSheet(tm.myCard(name), '내가 올린 테마');
  25 |     await tm.closeSheet();
  26 |   }
  27 | 
  28 |   await tm.search(created.publishName);
  29 |   await expect(tm.marketCard(created.publishName)).toHaveCount(1);
  30 |   // 마켓에서 내 테마를 열면 "담기" 가 없어야 한다 (theme.userId == user.id 가 v2 에서도 맞아야 한다)
  31 |   await tm.openSheet(tm.marketCard(created.publishName), '테마 다운로드');
  32 |   await expect(tm.sheet.getByText('담기', { exact: true })).toHaveCount(0);
  33 |   await tm.closeSheet();
  34 | });
  35 | 
```