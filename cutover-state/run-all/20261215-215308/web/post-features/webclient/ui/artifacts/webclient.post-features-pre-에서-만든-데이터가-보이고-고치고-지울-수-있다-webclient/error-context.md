# Instructions

- Following Playwright test failed.
- Explain why, be concise, respect Playwright best practices.
- Provide a snippet of code with the fix, if possible.

# Test info

- Name: tests/webclient/webclient.post-features.spec.ts >> pre 에서 만든 데이터가 보이고, 고치고 지울 수 있다
- Location: tests/webclient/webclient.post-features.spec.ts:19:1

# Error details

```
Error: pre 에서 고른 색이 그대로여야 한다

expect(locator).toHaveAttribute(expected) failed

Locator:  getByTestId('main-lecture-edit-form-color').filter({ hasText: /^\s*SNUTT 3\s*$/ })
Expected: "true"
Received: "false"
Timeout:  10000ms

Call log:
  - pre 에서 고른 색이 그대로여야 한다 with timeout 10000ms
  - waiting for getByTestId('main-lecture-edit-form-color').filter({ hasText: /^\s*SNUTT 3\s*$/ })
    24 × locator resolved to <label aria-selected="false" class="sc-fXSgRJ bRmdUI" data-testid="main-lecture-edit-form-color">SNUTT 3</label>
       - unexpected value "false"

```

```yaml
- text: SNUTT 3
```

```
Error: 색 7 로 바꾸기 응답 400 {"errcode":40002,"title":"잘못된 요청","message":"요청 바디 값 오류","displayMessage":"요청 바디 값 오류"}

expect(received).toBe(expected) // Object.is equality

Expected: true
Received: false
```

# Test source

```ts
  1   | /**
  2   |  * post-features (랩 phase v2): pre 에서 만든 데이터를 확인·수정·삭제하고, 기능을 한 바퀴 쓴다.
  3   |  */
  4   | import { expect, test, type Diagnostics } from '../../lib/fixtures';
  5   | import { loadJson, requireStorage } from '../../lib/state';
  6   | import { WebClient } from '../../lib/webclient';
  7   | import { NEW_PASSWORD, type WebCreated } from './shared';
  8   | 
  9   | // 테스트끼리 기대는 데이터가 없도록 짰다. 하나가 실패해도 나머지 기능은 계속 본다(serial 이면 뒤가 건너뛰어진다).
  10  | 
  11  | /** 시간표를 지운 직후 클라이언트가 그 시간표를 한 번 더 부른다(404 errcode 40400). 랩 v1 도 같은 응답이다. */
  12  | const expectDeletedTableFetch = (diag: Diagnostics, deletedPath: string) => diag.declareFailure('GET', deletedPath, 404, 40400);
  13  | 
  14  | async function restoredMain(newContext: (o?: object) => Promise<import('@playwright/test').BrowserContext>) {
  15  |   const page = await (await newContext({ storageState: requireStorage('webclient-main') })).newPage();
  16  |   return new WebClient(page);
  17  | }
  18  | 
  19  | test('pre 에서 만든 데이터가 보이고, 고치고 지울 수 있다', async ({ newContext, diag }) => {
  20  |   const created = loadJson<WebCreated>('webclient/created.json');
  21  |   const wc = await restoredMain(newContext);
  22  |   const page = wc.page;
  23  |   await wc.goto('/');
  24  |   await wc.expectMainReady();
  25  | 
  26  |   await expect(wc.tab(created.spareTimetable)).toHaveCount(1);
  27  |   await wc.selectTimetable(created.timetable);
  28  |   await wc.openTab('current');
  29  |   await expect(wc.listItem(created.lecture)).toHaveCount(1);
  30  |   await expect(wc.listItem(created.custom.title)).toHaveCount(1);
  31  |   await expect(wc.timetableLecture(created.custom.title).first()).toContainText(created.custom.place);
  32  |   await wc.openTab('bookmark');
  33  |   await expect(wc.listItem(created.bookmark)).toHaveCount(1);
  34  | 
  35  |   // 직접 만든 강의: 기존 값이 그대로 열리고 고칠 수 있다
  36  |   await wc.openLecture(created.custom.title);
  37  |   await expect(page.getByTestId('main-lecture-edit-form-instructor')).toHaveValue(created.custom.instructor);
  38  |   await expect.soft(wc.color(created.custom.colorIndex), 'pre 에서 고른 색이 그대로여야 한다').toHaveAttribute('aria-selected', 'true');
  39  |   await page.getByTestId('main-lecture-edit-form-instructor').fill('컷오버 뒤 교수');
  40  |   await wc.submitLectureEdit();
  41  | 
  42  |   // 색 바꾸기는 따로 본다: PC 웹은 시간표 테마와 상관없이 SNUTT 1~9 를 보여 주고, v1 은 어느 번호든 받았다.
  43  |   await wc.openLecture(created.custom.title);
  44  |   await wc.color(7).click();
  45  |   const colorRes = page.waitForResponse((r) => r.request().method() === 'PUT' && /\/v1\/tables\/[^/]+\/lecture\/[^/]+$/.test(r.url()));
  46  |   await page.getByTestId('main-lecture-edit-dialog-submit').click();
  47  |   const colorResponse = await colorRes;
> 48  |   expect.soft(colorResponse.ok(), `색 7 로 바꾸기 응답 ${colorResponse.status()} ${await colorResponse.text().catch(() => '')}`).toBe(true);
      |                                                                                                                           ^ Error: 색 7 로 바꾸기 응답 400 {"errcode":40002,"title":"잘못된 요청","message":"요청 바디 값 오류","displayMessage":"요청 바디 값 오류"}
  49  |   if (!colorResponse.ok()) {
  50  |     await wc.id('error-dialog-confirm').getByRole('button').click().catch(() => {});
  51  |     await page.getByTestId('main-lecture-edit-dialog-cancel').click();
  52  |   }
  53  | 
  54  |   await page.reload();
  55  |   await wc.expectMainReady();
  56  |   await wc.selectTimetable(created.timetable);
  57  |   await wc.openLecture(created.custom.title);
  58  |   await expect(page.getByTestId('main-lecture-edit-form-instructor')).toHaveValue('컷오버 뒤 교수');
  59  |   if (colorResponse.ok()) await expect(wc.color(7)).toHaveAttribute('aria-selected', 'true');
  60  |   await wc.deleteOpenLecture();
  61  |   await expect(wc.listItem(created.custom.title)).toHaveCount(0);
  62  | 
  63  |   // 검색으로 넣은 강의: pre 에서 바꾼 색이 남아 있고, 뺄 수 있다
  64  |   await wc.openLecture(created.lecture);
  65  |   await expect.soft(wc.color(5), 'pre 에서 바꾼 색이 그대로여야 한다').toHaveAttribute('aria-selected', 'true');
  66  |   await page.getByTestId('main-lecture-edit-dialog-cancel').click();
  67  |   await wc.removeLectureFromCurrent(created.lecture);
  68  |   await expect(wc.listItem(created.lecture)).toHaveCount(0);
  69  | 
  70  |   // 관심강좌 제거
  71  |   await wc.openTab('bookmark');
  72  |   await wc.removeBookmark(wc.listItem(created.bookmark));
  73  |   await expect(wc.listItem(created.bookmark)).toHaveCount(0);
  74  | 
  75  |   // 시간표 이름 바꾸기, 삭제
  76  |   const renamed = `${created.timetable} 바뀜`;
  77  |   await wc.renameTimetable(created.timetable, renamed);
  78  |   await expect(wc.tab(renamed)).toHaveCount(1);
  79  |   expectDeletedTableFetch(diag, await wc.deleteTimetable(renamed));
  80  |   expectDeletedTableFetch(diag, await wc.deleteTimetable(created.spareTimetable));
  81  | 
  82  |   await page.reload();
  83  |   await wc.expectMainReady();
  84  |   await expect(wc.tab(renamed)).toHaveCount(0);
  85  |   await expect(wc.tab(created.spareTimetable)).toHaveCount(0);
  86  | });
  87  | 
  88  | test('기능 한 바퀴: 시간표·검색(필터)·강의·직접 강의·관심강좌·알림·피드백·시간표 모드·없는 주소', async ({ newContext, diag }) => {
  89  |   const created = loadJson<WebCreated>('webclient/created.json');
  90  |   const wc = await restoredMain(newContext);
  91  |   const page = wc.page;
  92  |   await wc.goto('/');
  93  |   await wc.expectMainReady();
  94  | 
  95  |   const title = `컷오버 v2 ${created.run}`;
  96  |   await wc.createTimetable(title);
  97  |   await expect(wc.tab(title)).toHaveCount(1);
  98  |   await wc.selectTimetable(title);
  99  |   await expect(page.getByTestId('main-timetable-credit')).toHaveText('0학점');
  100 | 
  101 |   const plain = await wc.search('');
  102 |   expect(plain.postDataJSON()).toMatchObject({ title: '' });
  103 |   await expect(wc.listItems.first()).toBeVisible();
  104 | 
  105 |   await wc.search('');
  106 |   const added = await wc.addFirstAddableResult();
  107 |   await wc.openTab('current');
  108 |   await expect(wc.listItem(added)).toHaveCount(1);
  109 |   await expect(wc.timetableLecture(added).first()).toBeVisible();
  110 | 
  111 |   const custom = `컷오버 v2 직접 ${created.run}`;
  112 |   await wc.createCustomLecture({ title: custom, instructor: 'v2', day: 6, place: '83-101', colorIndex: 2 });
  113 |   await expect(wc.listItem(custom)).toHaveCount(1);
  114 |   await wc.openLecture(custom);
  115 |   await page.getByTestId('main-lecture-edit-form-remark').fill('컷오버 비고');
  116 |   await wc.submitLectureEdit();
  117 |   await expect(wc.listItem(custom).getByTestId('main-lecture-listitem-remark')).toHaveText('컷오버 비고');
  118 |   await wc.openLecture(custom);
  119 |   await wc.deleteOpenLecture();
  120 | 
  121 |   const already = await wc.bookmarkedTitles();
  122 |   await wc.search('');
  123 |   const { item: target, title: bookmarked } = await wc.firstResultExcept([added, ...already]);
  124 |   await wc.addBookmark(target);
  125 |   await expect(wc.listItem(bookmarked)).toHaveCount(1);
  126 |   await wc.removeBookmark(wc.listItem(bookmarked));
  127 |   await expect(wc.listItem(bookmarked)).toHaveCount(0);
  128 | 
  129 |   // 상세조건은 검색창에 남아 이후 검색에도 걸리므로 맨 마지막에 본다
  130 |   const filtered = await wc.searchWithFirstFilter();
  131 |   expect(JSON.stringify(filtered.request.postDataJSON()), '필터 값이 검색 요청에 실려야 한다').toContain(filtered.label);
  132 |   await expect(wc.listItems.first().or(page.getByText('검색 결과가 없습니다.')).first()).toBeVisible();
  133 | 
  134 |   await wc.removeLectureFromCurrent(added);
  135 |   expectDeletedTableFetch(diag, await wc.deleteTimetable(title));
  136 |   await expect(wc.tab(title)).toHaveCount(0);
  137 | 
  138 |   const items = await wc.openNotifications();
  139 |   await test.info().attach('notifications.txt', { contentType: 'text/plain', body: (await items.allInnerTexts()).join('\n---\n') });
  140 |   await page.mouse.click(5, 5);
  141 | 
  142 |   await wc.sendFeedback('cutover@example.com', `컷오버 E2E 피드백 ${created.run}`);
  143 | 
  144 |   await wc.gotoMyPage();
  145 |   const toggle = page.getByTestId('display-mode-toggle');
  146 |   const before = await toggle.innerText();
  147 |   await toggle.click();
  148 |   await expect(toggle).not.toHaveText(before);
```