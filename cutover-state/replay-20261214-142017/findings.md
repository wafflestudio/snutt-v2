# cutover replay 리포트

- v1과 다른 곳: 118건

## android-3.13.2 (35건)
- [id] android-3.13.2/seed-alice GET /v1/tables: $[0]._id: 값이 다르다: v1="6a866dd00000000000000020" v2="6a866dd90000000000000029"
- [id] android-3.13.2/seed-alice GET /v1/tables: $[1]._id: 값이 다르다: v1="6a866dd50000000000000025" v2="6a866dd00000000000000020"
- [id] android-3.13.2/seed-alice GET /v1/tables: $[2]._id: 값이 다르다: v1="6a866dd90000000000000029" v2="6a866dd50000000000000025"
- [id] android-3.13.2/rich GET /v1/tables: $[0]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2cd" v2="6b1ffb38bf9bb319b863d2d2"
- [id] android-3.13.2/rich GET /v1/tables: $[1]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2cf" v2="6b1ffb38bf9bb319b863d2d1"
- [id] android-3.13.2/rich GET /v1/tables: $[2]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d0" v2="6b1ffb38bf9bb319b863d2cf"
- [id] android-3.13.2/rich GET /v1/tables: $[3]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d1" v2="6b1ffb38bf9bb319b863d2d0"
- [id] android-3.13.2/rich GET /v1/tables: $[4]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d2" v2="6b1ffb38bf9bb319b863d2cd"
- [id] android-3.13.2/webrich GET /v1/tables: $[0]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e1" v2="6b1ffb39bf9bb319b863d2e6"
- [id] android-3.13.2/webrich GET /v1/tables: $[1]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e3" v2="6b1ffb39bf9bb319b863d2e5"
- [id] android-3.13.2/webrich GET /v1/tables: $[2]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e4" v2="6b1ffb39bf9bb319b863d2e3"
- [id] android-3.13.2/webrich GET /v1/tables: $[3]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e5" v2="6b1ffb39bf9bb319b863d2e4"
- [id] android-3.13.2/webrich GET /v1/tables: $[4]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e6" v2="6b1ffb39bf9bb319b863d2e1"
- [deeplink] android-3.13.2/rich GET /v1/notification: deeplink가 바뀌었다: v1=[snutt://bookmarks?year=2026&semester=AUTUMN&lectureId=6a866dbe000000000000000e, snutt://diary?lectureId=6a866dba000000000000000a&courseTitle=운영체제, snutt://friends?openDrawer=true, snutt://friends?openDrawer=true, snutt://friends?openDrawer=true, snutt://timetable-lecture?timetableId=6b1ffb38bf9bb319b863d2cf&lectureId=6a866dba000000000000000a, snutt://vacancy] v2=[snutt://bookmarks?year=2026&semester=AUTUMN&lectureId=5, snutt://diary?lectureId=1&courseTitle=운영체제, snutt://friends?openDrawer=true, snutt://friends?openDrawer=true, snutt://friends?openDrawer=true, snutt://friends?openDrawer=true, snutt://timetable-lecture?timetableId=12&lectureId=1, snutt://vacancy, snutt://vacancy]
- [deeplink] android-3.13.2/rich GET /v1/notification: snutt://diary?lectureId=1&courseTitle=운영체제: lectureId=1 가 v1 ObjectId가 아니다(구 앱은 이 값을 v1 경로에 그대로 넣는다)
- [deeplink] android-3.13.2/rich GET /v1/notification: snutt://diary?lectureId=1&courseTitle=운영체제: POST /v1/diary/questionnaire → 404 {"errcode":16387,"title":"강좌 없음","message":"수강편람에서 찾을 수 없는 강좌입니다","displayMessage":"수강편람에서 찾을 수 없는 강좌입니다"}
- [deeplink] android-3.13.2/rich GET /v1/notification: snutt://bookmarks?year=2026&semester=AUTUMN&lectureId=5: lectureId=5 가 v1 ObjectId가 아니다(구 앱은 이 값을 v1 경로에 그대로 넣는다)
- [deeplink] android-3.13.2/rich GET /v1/notification: snutt://bookmarks?year=2026&semester=AUTUMN&lectureId=5: 북마크 목록에 5 가 없다(200)
- [deeplink] android-3.13.2/rich GET /v1/notification: snutt://timetable-lecture?timetableId=12&lectureId=1: timetableId=12 가 v1 ObjectId가 아니다(구 앱은 이 값을 v1 경로에 그대로 넣는다)
- [deeplink] android-3.13.2/rich GET /v1/notification: snutt://timetable-lecture?timetableId=12&lectureId=1: lectureId=1 가 v1 ObjectId가 아니다(구 앱은 이 값을 v1 경로에 그대로 넣는다)
- [deeplink] android-3.13.2/rich GET /v1/notification: snutt://timetable-lecture?timetableId=12&lectureId=1: GET /v1/tables/12 → 404
- [v2-deeplink] android-3.13.2/rich push: snutt://timetable-lecture?timetableId=12&lectureId=1: timetableId=12 가 v1 ObjectId가 아니다(구 앱은 이 값을 v1 경로에 그대로 넣는다)
- [v2-deeplink] android-3.13.2/rich push: snutt://timetable-lecture?timetableId=12&lectureId=1: lectureId=1 가 v1 ObjectId가 아니다(구 앱은 이 값을 v1 경로에 그대로 넣는다)
- [v2-deeplink] android-3.13.2/rich push: snutt://timetable-lecture?timetableId=12&lectureId=1: GET /v1/tables/12 → 404
- [v2-deeplink] android-3.13.2/rich push: snutt://bookmarks?year=2026&semester=AUTUMN&lectureId=5: lectureId=5 가 v1 ObjectId가 아니다(구 앱은 이 값을 v1 경로에 그대로 넣는다)
- [v2-deeplink] android-3.13.2/rich push: snutt://bookmarks?year=2026&semester=AUTUMN&lectureId=5: 북마크 목록에 5 가 없다(200)
- [v2-deeplink] android-3.13.2/rich push: snutt://diary?lectureId=1&courseTitle=%EC%9A%B4%EC%98%81%EC%B2%B4%EC%A0%9C: lectureId=1 가 v1 ObjectId가 아니다(구 앱은 이 값을 v1 경로에 그대로 넣는다)
- [v2-deeplink] android-3.13.2/rich push: snutt://diary?lectureId=1&courseTitle=%EC%9A%B4%EC%98%81%EC%B2%B4%EC%A0%9C: POST /v1/diary/questionnaire → 404 {"errcode":16387,"title":"강좌 없음","message":"수강편람에서 찾을 수 없는 강좌입니다","displayMessage":"수강편람에서 찾을 수 없는 강좌입니다"}
- [v2-deeplink] android-3.13.2/rich notification: snutt://diary?lectureId=1&courseTitle=%EC%9A%B4%EC%98%81%EC%B2%B4%EC%A0%9C: lectureId=1 가 v1 ObjectId가 아니다(구 앱은 이 값을 v1 경로에 그대로 넣는다)
- [v2-deeplink] android-3.13.2/rich notification: snutt://diary?lectureId=1&courseTitle=%EC%9A%B4%EC%98%81%EC%B2%B4%EC%A0%9C: POST /v1/diary/questionnaire → 404 {"errcode":16387,"title":"강좌 없음","message":"수강편람에서 찾을 수 없는 강좌입니다","displayMessage":"수강편람에서 찾을 수 없는 강좌입니다"}
- [v2-deeplink] android-3.13.2/rich notification: snutt://bookmarks?year=2026&semester=AUTUMN&lectureId=5: lectureId=5 가 v1 ObjectId가 아니다(구 앱은 이 값을 v1 경로에 그대로 넣는다)
- [v2-deeplink] android-3.13.2/rich notification: snutt://bookmarks?year=2026&semester=AUTUMN&lectureId=5: 북마크 목록에 5 가 없다(200)
- [v2-deeplink] android-3.13.2/rich notification: snutt://timetable-lecture?timetableId=12&lectureId=1: timetableId=12 가 v1 ObjectId가 아니다(구 앱은 이 값을 v1 경로에 그대로 넣는다)
- [v2-deeplink] android-3.13.2/rich notification: snutt://timetable-lecture?timetableId=12&lectureId=1: lectureId=1 가 v1 ObjectId가 아니다(구 앱은 이 값을 v1 경로에 그대로 넣는다)
- [v2-deeplink] android-3.13.2/rich notification: snutt://timetable-lecture?timetableId=12&lectureId=1: GET /v1/tables/12 → 404

## android-3.13.3-rc (13건)
- [id] android-3.13.3-rc/seed-alice GET /v1/tables: $[0]._id: 값이 다르다: v1="6a866dd00000000000000020" v2="6a866dd90000000000000029"
- [id] android-3.13.3-rc/seed-alice GET /v1/tables: $[1]._id: 값이 다르다: v1="6a866dd50000000000000025" v2="6a866dd00000000000000020"
- [id] android-3.13.3-rc/seed-alice GET /v1/tables: $[2]._id: 값이 다르다: v1="6a866dd90000000000000029" v2="6a866dd50000000000000025"
- [id] android-3.13.3-rc/rich GET /v1/tables: $[0]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2cd" v2="6b1ffb38bf9bb319b863d2d2"
- [id] android-3.13.3-rc/rich GET /v1/tables: $[1]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2cf" v2="6b1ffb38bf9bb319b863d2d1"
- [id] android-3.13.3-rc/rich GET /v1/tables: $[2]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d0" v2="6b1ffb38bf9bb319b863d2cf"
- [id] android-3.13.3-rc/rich GET /v1/tables: $[3]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d1" v2="6b1ffb38bf9bb319b863d2d0"
- [id] android-3.13.3-rc/rich GET /v1/tables: $[4]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d2" v2="6b1ffb38bf9bb319b863d2cd"
- [id] android-3.13.3-rc/webrich GET /v1/tables: $[0]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e1" v2="6b1ffb39bf9bb319b863d2e6"
- [id] android-3.13.3-rc/webrich GET /v1/tables: $[1]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e3" v2="6b1ffb39bf9bb319b863d2e5"
- [id] android-3.13.3-rc/webrich GET /v1/tables: $[2]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e4" v2="6b1ffb39bf9bb319b863d2e3"
- [id] android-3.13.3-rc/webrich GET /v1/tables: $[3]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e5" v2="6b1ffb39bf9bb319b863d2e4"
- [id] android-3.13.3-rc/webrich GET /v1/tables: $[4]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e6" v2="6b1ffb39bf9bb319b863d2e1"

## ios-4.3.3 (13건)
- [id] ios-4.3.3/seed-alice GET /v1/tables: $[0]._id: 값이 다르다: v1="6a866dd00000000000000020" v2="6a866dd90000000000000029"
- [id] ios-4.3.3/seed-alice GET /v1/tables: $[1]._id: 값이 다르다: v1="6a866dd50000000000000025" v2="6a866dd00000000000000020"
- [id] ios-4.3.3/seed-alice GET /v1/tables: $[2]._id: 값이 다르다: v1="6a866dd90000000000000029" v2="6a866dd50000000000000025"
- [id] ios-4.3.3/rich GET /v1/tables: $[0]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2cd" v2="6b1ffb38bf9bb319b863d2d2"
- [id] ios-4.3.3/rich GET /v1/tables: $[1]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2cf" v2="6b1ffb38bf9bb319b863d2d1"
- [id] ios-4.3.3/rich GET /v1/tables: $[2]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d0" v2="6b1ffb38bf9bb319b863d2cf"
- [id] ios-4.3.3/rich GET /v1/tables: $[3]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d1" v2="6b1ffb38bf9bb319b863d2d0"
- [id] ios-4.3.3/rich GET /v1/tables: $[4]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d2" v2="6b1ffb38bf9bb319b863d2cd"
- [id] ios-4.3.3/webrich GET /v1/tables: $[0]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e1" v2="6b1ffb39bf9bb319b863d2e6"
- [id] ios-4.3.3/webrich GET /v1/tables: $[1]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e3" v2="6b1ffb39bf9bb319b863d2e5"
- [id] ios-4.3.3/webrich GET /v1/tables: $[2]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e4" v2="6b1ffb39bf9bb319b863d2e3"
- [id] ios-4.3.3/webrich GET /v1/tables: $[3]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e5" v2="6b1ffb39bf9bb319b863d2e4"
- [id] ios-4.3.3/webrich GET /v1/tables: $[4]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e6" v2="6b1ffb39bf9bb319b863d2e1"

## ios-4.4.0-beta (21건)
- [id] ios-4.4.0-beta/seed-alice GET /v1/tables: $[0]._id: 값이 다르다: v1="6a866dd00000000000000020" v2="6a866dd90000000000000029"
- [id] ios-4.4.0-beta/seed-alice GET /v1/tables: $[1]._id: 값이 다르다: v1="6a866dd50000000000000025" v2="6a866dd00000000000000020"
- [id] ios-4.4.0-beta/seed-alice GET /v1/tables: $[2]._id: 값이 다르다: v1="6a866dd90000000000000029" v2="6a866dd50000000000000025"
- [status] ios-4.4.0-beta/seed-carol GET /v1/ev-service/v1/tags/main: v1 200 → v2 403 errcode=12305
- [status] ios-4.4.0-beta/seed-carol GET /v1/ev-service/v1/tags/main/1/evaluations: v1 200 → v2 403 errcode=12305
- [status] ios-4.4.0-beta/seed-carol GET /v1/ev-service/v1/lectures/65000/evaluation-summary: v1 200 → v2 403 errcode=12305
- [status] ios-4.4.0-beta/seed-carol GET /v1/ev-service/v1/lectures/65000/evaluations?sort=recommended&include_mine=true: v1 200 → v2 403 errcode=12305
- [status] ios-4.4.0-beta/seed-carol GET /v1/ev-service/v1/evaluations/users/me: v1 200 → v2 403 errcode=12305
- [status] ios-4.4.0-beta/seed-carol GET /v1/ev-service/v1/tags/search: v1 200 → v2 403 errcode=12305
- [status] ios-4.4.0-beta/seed-carol GET /v1/ev-service/v1/lectures?query=%EC%88%98%ED%95%99&page=0&tags=1&tags=2: v1 200 → v2 403 errcode=12305
- [status] ios-4.4.0-beta/seed-carol GET /v1/ev-service/v1/lectures/65000/semester-lectures: v1 200 → v2 403 errcode=12305
- [id] ios-4.4.0-beta/rich GET /v1/tables: $[0]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2cd" v2="6b1ffb38bf9bb319b863d2d2"
- [id] ios-4.4.0-beta/rich GET /v1/tables: $[1]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2cf" v2="6b1ffb38bf9bb319b863d2d1"
- [id] ios-4.4.0-beta/rich GET /v1/tables: $[2]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d0" v2="6b1ffb38bf9bb319b863d2cf"
- [id] ios-4.4.0-beta/rich GET /v1/tables: $[3]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d1" v2="6b1ffb38bf9bb319b863d2d0"
- [id] ios-4.4.0-beta/rich GET /v1/tables: $[4]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d2" v2="6b1ffb38bf9bb319b863d2cd"
- [id] ios-4.4.0-beta/webrich GET /v1/tables: $[0]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e1" v2="6b1ffb39bf9bb319b863d2e6"
- [id] ios-4.4.0-beta/webrich GET /v1/tables: $[1]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e3" v2="6b1ffb39bf9bb319b863d2e5"
- [id] ios-4.4.0-beta/webrich GET /v1/tables: $[2]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e4" v2="6b1ffb39bf9bb319b863d2e3"
- [id] ios-4.4.0-beta/webrich GET /v1/tables: $[3]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e5" v2="6b1ffb39bf9bb319b863d2e4"
- [id] ios-4.4.0-beta/webrich GET /v1/tables: $[4]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e6" v2="6b1ffb39bf9bb319b863d2e1"

## ios-3.11.0 (13건)
- [id] ios-3.11.0/seed-alice GET /v1/tables: $[0]._id: 값이 다르다: v1="6a866dd00000000000000020" v2="6a866dd90000000000000029"
- [id] ios-3.11.0/seed-alice GET /v1/tables: $[1]._id: 값이 다르다: v1="6a866dd50000000000000025" v2="6a866dd00000000000000020"
- [id] ios-3.11.0/seed-alice GET /v1/tables: $[2]._id: 값이 다르다: v1="6a866dd90000000000000029" v2="6a866dd50000000000000025"
- [id] ios-3.11.0/rich GET /v1/tables: $[0]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2cd" v2="6b1ffb38bf9bb319b863d2d2"
- [id] ios-3.11.0/rich GET /v1/tables: $[1]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2cf" v2="6b1ffb38bf9bb319b863d2d1"
- [id] ios-3.11.0/rich GET /v1/tables: $[2]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d0" v2="6b1ffb38bf9bb319b863d2cf"
- [id] ios-3.11.0/rich GET /v1/tables: $[3]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d1" v2="6b1ffb38bf9bb319b863d2d0"
- [id] ios-3.11.0/rich GET /v1/tables: $[4]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d2" v2="6b1ffb38bf9bb319b863d2cd"
- [id] ios-3.11.0/webrich GET /v1/tables: $[0]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e1" v2="6b1ffb39bf9bb319b863d2e6"
- [id] ios-3.11.0/webrich GET /v1/tables: $[1]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e3" v2="6b1ffb39bf9bb319b863d2e5"
- [id] ios-3.11.0/webrich GET /v1/tables: $[2]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e4" v2="6b1ffb39bf9bb319b863d2e3"
- [id] ios-3.11.0/webrich GET /v1/tables: $[3]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e5" v2="6b1ffb39bf9bb319b863d2e4"
- [id] ios-3.11.0/webrich GET /v1/tables: $[4]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e6" v2="6b1ffb39bf9bb319b863d2e1"

## web-pc (13건)
- [id] web-pc/seed-alice GET /v1/tables: $[0]._id: 값이 다르다: v1="6a866dd00000000000000020" v2="6a866dd90000000000000029"
- [id] web-pc/seed-alice GET /v1/tables: $[1]._id: 값이 다르다: v1="6a866dd50000000000000025" v2="6a866dd00000000000000020"
- [id] web-pc/seed-alice GET /v1/tables: $[2]._id: 값이 다르다: v1="6a866dd90000000000000029" v2="6a866dd50000000000000025"
- [id] web-pc/rich GET /v1/tables: $[0]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2cd" v2="6b1ffb38bf9bb319b863d2d2"
- [id] web-pc/rich GET /v1/tables: $[1]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2cf" v2="6b1ffb38bf9bb319b863d2d1"
- [id] web-pc/rich GET /v1/tables: $[2]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d0" v2="6b1ffb38bf9bb319b863d2cf"
- [id] web-pc/rich GET /v1/tables: $[3]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d1" v2="6b1ffb38bf9bb319b863d2d0"
- [id] web-pc/rich GET /v1/tables: $[4]._id: 값이 다르다: v1="6b1ffb38bf9bb319b863d2d2" v2="6b1ffb38bf9bb319b863d2cd"
- [id] web-pc/webrich GET /v1/tables: $[0]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e1" v2="6b1ffb39bf9bb319b863d2e6"
- [id] web-pc/webrich GET /v1/tables: $[1]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e3" v2="6b1ffb39bf9bb319b863d2e5"
- [id] web-pc/webrich GET /v1/tables: $[2]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e4" v2="6b1ffb39bf9bb319b863d2e3"
- [id] web-pc/webrich GET /v1/tables: $[3]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e5" v2="6b1ffb39bf9bb319b863d2e4"
- [id] web-pc/webrich GET /v1/tables: $[4]._id: 값이 다르다: v1="6b1ffb39bf9bb319b863d2e6" v2="6b1ffb39bf9bb319b863d2e1"

## web-ev (10건)
- [status] web-ev/seed-carol GET /ev-service/v1/tags/main: v1 200 → v2 403 errcode=12305
- [status] web-ev/seed-carol GET /ev-service/v1/tags/main/1/evaluations: v1 200 → v2 403 errcode=12305
- [status] web-ev/seed-carol GET /ev-service/v1/tags/search: v1 200 → v2 403 errcode=12305
- [status] web-ev/seed-carol GET /ev-service/v1/lectures?tags=1%2C5&query=%EC%BB%B4%ED%93%A8%ED%84%B0&page=1: v1 200 → v2 403 errcode=12305
- [status] web-ev/seed-carol GET /ev-service/v1/lectures/65000/evaluation-summary: v1 200 → v2 403 errcode=12305
- [status] web-ev/seed-carol GET /ev-service/v1/lectures/65000/evaluations/users/me: v1 200 → v2 403 errcode=12305
- [status] web-ev/seed-carol GET /ev-service/v1/lectures/65000/evaluations: v1 200 → v2 403 errcode=12305
- [status] web-ev/seed-carol GET /ev-service/v1/evaluations/users/me: v1 200 → v2 403 errcode=12305
- [status] web-ev/seed-carol GET /ev-service/v1/lectures/65000/semester-lectures: v1 200 → v2 403 errcode=12305
- [status] web-ev/seed-carol GET /ev-service/v1/evaluations/33006: v1 200 → v2 403 errcode=12305

## lab
- 시드 경고: [없음]

## v1 기준
- 요청 2759개, v1 5xx 2개
  - v1 5xx: android-3.13.2|seed-dave|_getDiaryTargetLecture|GET /v1/diary/target {"errcode":0,"title":"요청 실패","message":"API 호출에 실패하였습니다","displayMessage":"서버에 문제가 있으니, 잠시 후 다시 시도해주세요"}
  - v1 5xx: android-3.13.3-rc|seed-dave|_getDiaryTargetLecture|GET /v1/diary/target {"errcode":0,"title":"요청 실패","message":"API 호출에 실패하였습니다","displayMessage":"서버에 문제가 있으니, 잠시 후 다시 시도해주세요"}
- 비밀번호 변경 뒤 v1: 이전 토큰 HTTP 403 {"errcode":8194,"title":"로그인 실패","message":"유저 토큰이 유효하지 않습니다","displayMessage":", 새 토큰 HTTP 200

## down 단계
- 219개 요청, 표는 down-phase.md

## 컷오버
- {"startedAt":"2026-12-14T14:21:05.192759540Z","stopV1Ms":522,"migrationMs":1244,"v2StartMs":5093,"totalMs":6894,"failure":null,"resolutions":{"같은 아이디를 쓰는 활성 계정이 여럿이라 로컬 로그인 수단을 제거":1,"범위 밖의 구 팔레트 번호를 정규화":1,"올바르지 않은 사용자 지정 색상 대신 팔레트 색상을 사용":1,"같은 학기의 대표 시간표가 여럿이라 가장 최근에 수정한 시간표만 대표로 남김":1,"같은 학기에 제목이 중복되어 번호를 붙임":1,"사용자가 없는 시간표를 제외":1,"사용자가 없는 시간표의 강의를 제외":0,"강의를 찾을 수 없는 북마크 항목을 제외":1,"하나로 합쳐진 강의를 가리키는 북마크 항목을 제외":0,"같은 FCM 등록 토큰의 활성 기기가 중복되어 이전 항목을 비활성화":2,"탈퇴한 사용자의 친구 관계를 제외":1,"사용자가 없는 강의평 공감을 제외":1,"강의와 강의평이 모두 없는 course를 제외":0,"같은 구 토큰을 가진 활성 계정이 여럿이라 토큰을 이관하지 않음":2,"users":21,"timetables":33}}

## v1도 같은 디코더 위반(v2 문제 아님)
- ios-4.3.3 GET /v1/notification $[*].type: enum 밖의 값 7 (허용 [0, 1, 2, 3, 4, 5, 6])
- ios-4.4.0-beta GET /v1/notification $[*].type: enum 밖의 값 7 (허용 [0, 1, 2, 3, 4, 5, 6])
- ios-3.11.0 GET /v1/tables/{id} $.lecture_list[*].instructor: 없음
- ios-3.11.0 GET /v1/tables/recent $.lecture_list[*].instructor: 없음
- ios-3.11.0 GET /v1/tables/{id} $.lecture_list[*].credit: 없음
- ios-3.11.0 GET /v1/tables/recent $.lecture_list[*].credit: 없음
- web-theme-market GET /v1/themes $[*].id: 없음
- web-theme-market GET /v1/themes $[*].colors: 없음

## 브라우저가 찾은 차이


## 내 테마 게시 정보(의도한 차이)
- 랩 테마: v2에만 publishInfo {"publishName":"랩 공개 테마","authorName":"정확한 밀크티","downloads":0}

## v2 푸시
- fcm-lab-rich 빈자리 알림 url_scheme=snutt://vacancy data={}

## v2 딥링크
- push:snutt://timetable-lecture?timetableId=12&lectureId=1
- push:snutt://bookmarks?year=2026&semester=AUTUMN&lectureId=5
- push:snutt://diary?lectureId=1&courseTitle=%EC%9A%B4%EC%98%81%EC%B2%B4%EC%A0%9C
- notification:snutt://diary?lectureId=1&courseTitle=%EC%9A%B4%EC%98%81%EC%B2%B4%EC%A0%9C
- notification:snutt://bookmarks?year=2026&semester=AUTUMN&lectureId=5
- notification:snutt://timetable-lecture?timetableId=12&lectureId=1

## 서버가 주는 URL
- /terms_of_service → HTTP 301 Location: /v2/static/terms-of-service (웹뷰가 따라간다)
- /privacy_policy → HTTP 301 Location: /v2/static/privacy-policy (웹뷰가 따라간다)
- /member → HTTP 301 Location: /v2/static/member (웹뷰가 따라간다)

## 새 세션
- 비밀번호 변경 뒤 이전 토큰: v1 8194, v2 8194

## 트래픽 요약(v2)
```
{
  "total" : 3137,
  "firstSeq" : 3002,
  "lastSeq" : 6138,
  "groups" : [ {
    "phase" : "v2",
    "client" : "android/3.13.2",
    "requests" : 599,
    "serverErrors" : [ ],
    "notServed" : [ {
      "what" : "GET /v1/diary/target -> 404 errcode=40413",
      "count" : 5
    }, {
      "what" : "POST /v1/diary/questionnaire -> 404 errcode=16387",
      "count" : 3
    }, {
      "what" : "GET /v1/tables/{n} -> 404 errcode=40400",
      "count" : 3
    } ],
    "authErrors" : [ {
      "what" : "GET /v1/users/me -> 403 errcode=8194",
      "count" : 2
    } ],
    "otherClientErrors" : [ ],
    "endpoints" : [ "DELETE /v1/bookmarks/lecture", "DELETE /v1/ev-service/v1/evaluations/{n}", "DELETE /v1/tables/{oid}", "DELETE /v1/tables/{oid}/lecture/{oid}", "DELETE /v1/themes/{oid}", "DELETE /v1/user/account", "DELETE /v1/vacancy-notifications/lectures/{oid}", "GET /member", "GET /privacy_policy", "GET /terms_of_service", "GET /v1/bookmarks", "GET /v1/buildings", "GET /v1/configs", "GET /v1/course_books", "GET /v1/course_books/official", "GET /v1/diary/dailyClassTypes", "GET /v1/diary/my", "GET /v1/diary/target", "GET /v1/ev/lectures/{oid}/summary", "GET /v1/friends", "GET /v1/friends/generate-link", "GET /v1/friends/{oid}/coursebooks", "GET /v1/friends/{oid}/primary-table", "GET /v1/notification", "GET /v1/notification/count", "GET /v1/popups", "GET /v1/push/preferences", "GET /v1/semesters/status", "GET /v1/tables", "GET /v1/tables/recent", "GET /v1/tables/{n}", "GET /v1/tables/{oid}", "GET /v1/tables/{oid}/lecture/reminders", "GET /v1/tables/{oid}/lecture/{oid}/reminder", "GET /v1/tags/{n}/{n}", "GET /v1/themes", "GET /v1/user/email/verification", "GET /v1/users/me", "GET /v1/users/me/social_providers", "GET /v1/vacancy-notifications/lectures", "GET /v2/static/member", "GET /v2/static/privacy-policy", "GET /v2/static/terms-of-service", "PATCH /v1/ev-service/v1/evaluations/{n}", "PATCH /v1/friends/{oid}/display-name", "PATCH /v1/themes/{oid}", "POST /v1/auth/id/find", "POST /v1/auth/login/apple", "POST /v1/auth/login/facebook", "POST /v1/auth/login/google", "POST /v1/auth/login/kakao", "POST /v1/auth/login_local", "POST /v1/auth/logout", "POST /v1/auth/password/reset", "POST /v1/auth/password/reset/email/check", "POST /v1/auth/password/reset/email/send", "POST /v1/auth/password/reset/verification/code", "POST /v1/auth/register_local", "POST /v1/diary/questionnaire", "POST /v1/friends/accept-link/{token}", "POST /v1/friends/{oid}/accept", "POST /v1/tables/{oid}/lecture/{oid}", "POST /v1/user/device/{token}", "POST /v1/user/email/verification", "POST /v1/user/email/verification/code", "PUT /v1/tables/{oid}", "PUT /v1/tables/{oid}/lecture/{oid}", "PUT /v1/user/password" ]
  }, {
    "phase" : "v2",
    "client" : "android/3.13.3-rc.2",
    "requests" : 500,
    "serverErrors" : [ ],
    "notServed" : [ {
      "what" : "GET /v1/diary/target -> 404 errcode=40413",
      "count" : 5
    } ],
    "authErrors" : [ ],
    "otherClientErrors" : [ ],
    "endpoints" : [ "GET /member", "GET /privacy_policy", "GET /terms_of_service", "GET /v1/bookmarks", "GET /v1/buildings", "GET /v1/configs", "GET /v1/course_books", "GET /v1/course_books/official", "GET /v1/diary/dailyClassTypes", "GET /v1/diary/my", "GET /v1/diary/target", "GET /v1/ev/lectures/{oid}/summary", "GET /v1/friends", "GET /v1/friends/generate-link", "GET /v1/friends/{oid}/coursebooks", "GET /v1/friends/{oid}/primary-table", "GET /v1/notification", "GET /v1/notification/count", "GET /v1/popups", "GET /v1/push/preferences", "GET /v1/semesters/status", "GET /v1/tables", "GET /v1/tables/recent", "GET /v1/tables/{oid}", "GET /v1/tables/{oid}/lecture/reminders", "GET /v1/tables/{oid}/lecture/{oid}/reminder", "GET /v1/tags/{n}/{n}", "GET /v1/themes", "GET /v1/users/me", "GET /v1/users/me/social_providers", "GET /v1/vacancy-notifications/lectures", "GET /v2/static/member", "GET /v2/static/privacy-policy", "GET /v2/static/terms-of-service", "POST /v1/user/device/{token}" ]
  }, {
    "phase" : "v2",
    "client" : "ios/4.3.3",
    "requests" : 515,
    "serverErrors" : [ ],
    "notServed" : [ {
      "what" : "GET /v1/diary/target -> 404 errcode=40401",
      "count" : 15
    }, {
      "what" : "GET /v1/friends/{oid}/primary-table -> 404 errcode=40401",
      "count" : 3
    } ],
    "authErrors" : [ ],
    "otherClientErrors" : [ ],
    "endpoints" : [ "GET /member", "GET /privacy_policy", "GET /terms_of_service", "GET /v1/bookmarks", "GET /v1/bookmarks/lectures/{oid}/state", "GET /v1/buildings", "GET /v1/configs", "GET /v1/course_books", "GET /v1/course_books/official", "GET /v1/course_books/recent", "GET /v1/diary/dailyClassTypes", "GET /v1/diary/my", "GET /v1/diary/target", "GET /v1/friends", "GET /v1/friends/generate-link", "GET /v1/friends/{oid}/coursebooks", "GET /v1/friends/{oid}/primary-table", "GET /v1/notification", "GET /v1/notification/count", "GET /v1/popups", "GET /v1/push/preferences", "GET /v1/semesters/status", "GET /v1/tables", "GET /v1/tables/recent", "GET /v1/tables/{oid}", "GET /v1/tables/{oid}/lecture/reminders", "GET /v1/tables/{oid}/lecture/{oid}/reminder", "GET /v1/tags/{n}/{n}", "GET /v1/themes", "GET /v1/users/me", "GET /v1/users/me/social_providers", "GET /v1/vacancy-notifications/lectures", "GET /v2/static/member", "GET /v2/static/privacy-policy", "GET /v2/static/terms-of-service", "POST /v1/user/device/{token}" ]
  }, {
    "phase" : "v2",
    "client" : "ios/4.4.0",
    "requests" : 665,
    "serverErrors" : [ ],
    "notServed" : [ {
      "what" : "GET /v1/diary/target -> 404 errcode=40401",
      "count" : 15
    }, {
      "what" : "GET /v1/friends/{oid}/primary-table -> 404 errcode=40401",
      "count" : 3
    } ],
    "authErrors" : [ ],
    "otherClientErrors" : [ {
      "what" : "GET /v1/ev-service/v1/tags/main -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "GET /v1/ev-service/v1/tags/main/{n}/evaluations -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "GET /v1/ev-service/v1/lectures/{n}/evaluation-summary -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "GET /v1/ev-service/v1/lectures/{n}/evaluations -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "GET /v1/ev-service/v1/evaluations/users/me -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "GET /v1/ev-service/v1/tags/search -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "GET /v1/ev-service/v1/lectures -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "GET /v1/ev-service/v1/lectures/{n}/semester-lectures -> 403 errcode=12305",
      "count" : 10
    } ],
    "endpoints" : [ "GET /member", "GET /privacy_policy", "GET /terms_of_service", "GET /v1/bookmarks", "GET /v1/bookmarks/lectures/{oid}/state", "GET /v1/buildings", "GET /v1/configs", "GET /v1/course_books", "GET /v1/course_books/official", "GET /v1/course_books/recent", "GET /v1/diary/dailyClassTypes", "GET /v1/diary/my", "GET /v1/diary/target", "GET /v1/ev-service/v1/evaluations/users/me", "GET /v1/ev-service/v1/lectures", "GET /v1/ev-service/v1/lectures/{n}/evaluation-summary", "GET /v1/ev-service/v1/lectures/{n}/evaluations", "GET /v1/ev-service/v1/lectures/{n}/semester-lectures", "GET /v1/ev-service/v1/tags/main", "GET /v1/ev-service/v1/tags/main/{n}/evaluations", "GET /v1/ev-service/v1/tags/search", "GET /v1/ev-service/v1/users/me/lectures/latest", "GET /v1/friends", "GET /v1/friends/generate-link", "GET /v1/friends/{oid}/coursebooks", "GET /v1/friends/{oid}/primary-table", "GET /v1/notification", "GET /v1/notification/count", "GET /v1/popups", "GET /v1/push/preferences", "GET /v1/semesters/status", "GET /v1/tables", "GET /v1/tables/recent", "GET /v1/tables/{oid}", "GET /v1/tables/{oid}/lecture/reminders", "GET /v1/tables/{oid}/lecture/{oid}/reminder", "GET /v1/tags/{n}/{n}", "GET /v1/themes", "GET /v1/user/email/verification", "GET /v1/users/me", "GET /v1/users/me/social_providers", "GET /v1/vacancy-notifications/lectures", "GET /v2/static/member", "GET /v2/static/privacy-policy", "GET /v2/static/terms-of-service", "POST /v1/user/device/{token}" ]
  }, {
    "phase" : "v2",
    "client" : "ios/3.11.0",
    "requests" : 424,
    "serverErrors" : [ ],
    "notServed" : [ ],
    "authErrors" : [ ],
    "otherClientErrors" : [ ],
    "endpoints" : [ "GET /course_books", "GET /course_books/official", "GET /member", "GET /notification", "GET /notification/count", "GET /privacy_policy", "GET /tags/{n}/{n}", "GET /terms_of_service", "GET /v1/bookmarks", "GET /v1/buildings", "GET /v1/configs", "GET /v1/ev/lectures/{oid}/summary", "GET /v1/popups", "GET /v1/push/preferences", "GET /v1/semesters/status", "GET /v1/tables", "GET /v1/tables/recent", "GET /v1/tables/{oid}", "GET /v1/tables/{oid}/lecture/reminders", "GET /v1/themes", "GET /v1/users/me", "GET /v1/users/me/social_providers", "GET /v1/vacancy-notifications/lectures", "GET /v2/static/member", "GET /v2/static/privacy-policy", "GET /v2/static/terms-of-service", "POST /v1/user/device/{token}" ]
  }, {
    "phase" : "v2",
    "client" : "ua:Java-http-client/25",
    "requests" : 434,
    "serverErrors" : [ ],
    "notServed" : [ {
      "what" : "POST /v1/auth/password/reset/email/send -> 404 errcode=16388",
      "count" : 1
    } ],
    "authErrors" : [ ],
    "otherClientErrors" : [ {
      "what" : "GET /ev-service/v1/tags/main -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "GET /ev-service/v1/tags/main/{n}/evaluations -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "GET /ev-service/v1/tags/search -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "GET /ev-service/v1/lectures -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "GET /ev-service/v1/lectures/{n}/evaluation-summary -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "GET /ev-service/v1/lectures/{n}/evaluations/users/me -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "GET /ev-service/v1/lectures/{n}/evaluations -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "GET /ev-service/v1/evaluations/users/me -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "GET /ev-service/v1/lectures/{n}/semester-lectures -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "GET /ev-service/v1/evaluations/{n} -> 403 errcode=12305",
      "count" : 10
    }, {
      "what" : "PUT /v1/tables/{oid}/lecture/{oid} -> 400 errcode=40002",
      "count" : 1
    }, {
      "what" : "POST /v1/auth/password/reset/email/send -> 400 errcode=40021",
      "count" : 1
    } ],
    "endpoints" : [ "GET /ev-service/v1/evaluations/users/me", "GET /ev-service/v1/evaluations/{n}", "GET /ev-service/v1/lectures", "GET /ev-service/v1/lectures/{n}/evaluation-summary", "GET /ev-service/v1/lectures/{n}/evaluations", "GET /ev-service/v1/lectures/{n}/evaluations/users/me", "GET /ev-service/v1/lectures/{n}/semester-lectures", "GET /ev-service/v1/tags/main", "GET /ev-service/v1/tags/main/{n}/evaluations", "GET /ev-service/v1/tags/search", "GET /ev-service/v1/users/me/lectures/latest", "GET /v1/bookmarks", "GET /v1/course_books", "GET /v1/friends", "GET /v1/friends/generate-link", "GET /v1/friends/{oid}/coursebooks", "GET /v1/friends/{oid}/primary-table", "GET /v1/notification", "GET /v1/tables", "GET /v1/tables/{oid}", "GET /v1/tags/{n}/{n}", "GET /v1/themes", "GET /v1/themes/best", "GET /v1/themes/friends", "GET /v1/user/email/verification", "GET /v1/user/info", "GET /v1/users/me", "GET /v1/users/me/auth-providers", "POST /v1/auth/password/reset/email/send", "POST /v1/search_query", "PUT /v1/tables/{oid}/lecture/{oid}" ]
  } ]
}
```
