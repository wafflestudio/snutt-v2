# down 단계에서 앱 기동 요청이 받는 것

| 방식 | 클라이언트 | 요청 | 받은 것 | ms |
|---|---|---|---|---|
| UNAVAILABLE_503 | android-3.13.2 | GET /v1/notification/count | HTTP 503 text/plain `no healthy upstream` | 1 |
| UNAVAILABLE_503 | android-3.13.2 | GET /v1/course_books | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.2 | GET /v1/tables/{id} | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.2 | GET /v1/tables/recent | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.2 | GET /v1/users/me | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.2 | POST /v1/user/device/{registration_id} | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.2 | GET /v1/popups | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.2 | GET /v1/configs | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.2 | GET /v1/themes | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.2 | GET /v1/semesters/status | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.3-rc | GET /v1/notification/count | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.3-rc | GET /v1/course_books | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.3-rc | GET /v1/tables/{id} | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.3-rc | GET /v1/tables/recent | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.3-rc | GET /v1/users/me | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.3-rc | POST /v1/user/device/{registration_id} | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.3-rc | GET /v1/popups | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.3-rc | GET /v1/configs | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.3-rc | GET /v1/themes | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | android-3.13.3-rc | GET /v1/semesters/status | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-4.3.3 | POST /v1/user/device/{id} | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-4.3.3 | GET /v1/configs | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-4.3.3 | GET /v1/popups | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-4.3.3 | GET /v1/themes | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-4.3.3 | GET /v1/course_books | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-4.3.3 | GET /v1/tables/{timetableId} | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-4.3.3 | GET /v1/tables/recent | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-4.3.3 | GET /v1/tables | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-4.4.0-beta | POST /v1/user/device/{id} | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-4.4.0-beta | GET /v1/configs | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-4.4.0-beta | GET /v1/popups | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-4.4.0-beta | GET /v1/themes | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-4.4.0-beta | GET /v1/course_books | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-4.4.0-beta | GET /v1/tables/{timetableId} | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-4.4.0-beta | GET /v1/tables/recent | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-4.4.0-beta | GET /v1/tables | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-3.11.0 | GET /v1/bookmarks | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-3.11.0 | GET /v1/configs | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-3.11.0 | GET /v1/configs | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-3.11.0 | GET /course_books | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-3.11.0 | GET /v1/semesters/status | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-3.11.0 | GET /v1/tables/{timetableId}/lecture/reminders | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-3.11.0 | GET /notification/count | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-3.11.0 | GET /v1/popups | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-3.11.0 | GET /v1/themes | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-3.11.0 | GET /v1/tables | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-3.11.0 | GET /v1/tables/{id} | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-3.11.0 | GET /v1/tables/recent | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-3.11.0 | POST /v1/user/device/{fcmToken} | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | ios-3.11.0 | GET /v1/vacancy-notifications/lectures | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-pc | GET /v1/course_books | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-pc | GET /v1/user/info | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-pc | GET /v1/tables | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-pc | GET /v1/tables/{timetableId} | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-pc | GET /v1/bookmarks | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-pc | GET /v1/tags/{year}/{semester} | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-theme-market | GET /v1/users/me | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-theme-market | GET /v1/themes/best | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-theme-market | GET /v1/themes/friends | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | rn-friends | GET /v1/friends | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | rn-friends | GET /v1/friends/{friendId}/coursebooks | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | rn-friends | GET /v1/friends/{friendId}/primary-table | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-ev | GET /v1/user/email/verification | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-ev | GET /ev-service/v1/tags/main | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-ev | GET /ev-service/v1/users/me/lectures/latest | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-ev | GET /ev-service/v1/tags/main/{tagId}/evaluations | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-ev | GET /ev-service/v1/tags/search | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-ev | GET /ev-service/v1/lectures | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-ev | GET /ev-service/v1/lectures/{lectureId}/evaluation-summary | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-ev | GET /ev-service/v1/lectures/{lectureId}/evaluations/users/me | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-ev | GET /ev-service/v1/lectures/{lectureId}/evaluations | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-ev | GET /ev-service/v1/evaluations/users/me | HTTP 503 text/plain `no healthy upstream` | 0 |
| UNAVAILABLE_503 | web-ev | GET /ev-service/v1/lectures/{lectureId}/semester-lectures | HTTP 503 text/plain `no healthy upstream` | 0 |
| REFUSED | android-3.13.2 | GET /v1/notification/count | ConnectException | 2 |
| REFUSED | android-3.13.2 | GET /v1/course_books | ConnectException | 0 |
| REFUSED | android-3.13.2 | GET /v1/tables/{id} | ConnectException | 0 |
| REFUSED | android-3.13.2 | GET /v1/tables/recent | ConnectException | 0 |
| REFUSED | android-3.13.2 | GET /v1/users/me | ConnectException | 0 |
| REFUSED | android-3.13.2 | POST /v1/user/device/{registration_id} | ConnectException | 0 |
| REFUSED | android-3.13.2 | GET /v1/popups | ConnectException | 0 |
| REFUSED | android-3.13.2 | GET /v1/configs | ConnectException | 0 |
| REFUSED | android-3.13.2 | GET /v1/themes | ConnectException | 0 |
| REFUSED | android-3.13.2 | GET /v1/semesters/status | ConnectException | 0 |
| REFUSED | android-3.13.3-rc | GET /v1/notification/count | ConnectException | 0 |
| REFUSED | android-3.13.3-rc | GET /v1/course_books | ConnectException | 0 |
| REFUSED | android-3.13.3-rc | GET /v1/tables/{id} | ConnectException | 0 |
| REFUSED | android-3.13.3-rc | GET /v1/tables/recent | ConnectException | 0 |
| REFUSED | android-3.13.3-rc | GET /v1/users/me | ConnectException | 0 |
| REFUSED | android-3.13.3-rc | POST /v1/user/device/{registration_id} | ConnectException | 0 |
| REFUSED | android-3.13.3-rc | GET /v1/popups | ConnectException | 0 |
| REFUSED | android-3.13.3-rc | GET /v1/configs | ConnectException | 0 |
| REFUSED | android-3.13.3-rc | GET /v1/themes | ConnectException | 0 |
| REFUSED | android-3.13.3-rc | GET /v1/semesters/status | ConnectException | 0 |
| REFUSED | ios-4.3.3 | POST /v1/user/device/{id} | ConnectException | 0 |
| REFUSED | ios-4.3.3 | GET /v1/configs | ConnectException | 0 |
| REFUSED | ios-4.3.3 | GET /v1/popups | ConnectException | 0 |
| REFUSED | ios-4.3.3 | GET /v1/themes | ConnectException | 0 |
| REFUSED | ios-4.3.3 | GET /v1/course_books | ConnectException | 0 |
| REFUSED | ios-4.3.3 | GET /v1/tables/{timetableId} | ConnectException | 0 |
| REFUSED | ios-4.3.3 | GET /v1/tables/recent | ConnectException | 0 |
| REFUSED | ios-4.3.3 | GET /v1/tables | ConnectException | 0 |
| REFUSED | ios-4.4.0-beta | POST /v1/user/device/{id} | ConnectException | 0 |
| REFUSED | ios-4.4.0-beta | GET /v1/configs | ConnectException | 0 |
| REFUSED | ios-4.4.0-beta | GET /v1/popups | ConnectException | 0 |
| REFUSED | ios-4.4.0-beta | GET /v1/themes | ConnectException | 0 |
| REFUSED | ios-4.4.0-beta | GET /v1/course_books | ConnectException | 0 |
| REFUSED | ios-4.4.0-beta | GET /v1/tables/{timetableId} | ConnectException | 0 |
| REFUSED | ios-4.4.0-beta | GET /v1/tables/recent | ConnectException | 0 |
| REFUSED | ios-4.4.0-beta | GET /v1/tables | ConnectException | 0 |
| REFUSED | ios-3.11.0 | GET /v1/bookmarks | ConnectException | 0 |
| REFUSED | ios-3.11.0 | GET /v1/configs | ConnectException | 0 |
| REFUSED | ios-3.11.0 | GET /v1/configs | ConnectException | 0 |
| REFUSED | ios-3.11.0 | GET /course_books | ConnectException | 0 |
| REFUSED | ios-3.11.0 | GET /v1/semesters/status | ConnectException | 0 |
| REFUSED | ios-3.11.0 | GET /v1/tables/{timetableId}/lecture/reminders | ConnectException | 0 |
| REFUSED | ios-3.11.0 | GET /notification/count | ConnectException | 0 |
| REFUSED | ios-3.11.0 | GET /v1/popups | ConnectException | 0 |
| REFUSED | ios-3.11.0 | GET /v1/themes | ConnectException | 0 |
| REFUSED | ios-3.11.0 | GET /v1/tables | ConnectException | 0 |
| REFUSED | ios-3.11.0 | GET /v1/tables/{id} | ConnectException | 0 |
| REFUSED | ios-3.11.0 | GET /v1/tables/recent | ConnectException | 0 |
| REFUSED | ios-3.11.0 | POST /v1/user/device/{fcmToken} | ConnectException | 0 |
| REFUSED | ios-3.11.0 | GET /v1/vacancy-notifications/lectures | ConnectException | 0 |
| REFUSED | web-pc | GET /v1/course_books | ConnectException | 0 |
| REFUSED | web-pc | GET /v1/user/info | ConnectException | 0 |
| REFUSED | web-pc | GET /v1/tables | ConnectException | 0 |
| REFUSED | web-pc | GET /v1/tables/{timetableId} | ConnectException | 0 |
| REFUSED | web-pc | GET /v1/bookmarks | ConnectException | 0 |
| REFUSED | web-pc | GET /v1/tags/{year}/{semester} | ConnectException | 0 |
| REFUSED | web-theme-market | GET /v1/users/me | ConnectException | 0 |
| REFUSED | web-theme-market | GET /v1/themes/best | ConnectException | 0 |
| REFUSED | web-theme-market | GET /v1/themes/friends | ConnectException | 0 |
| REFUSED | rn-friends | GET /v1/friends | ConnectException | 0 |
| REFUSED | rn-friends | GET /v1/friends/{friendId}/coursebooks | ConnectException | 0 |
| REFUSED | rn-friends | GET /v1/friends/{friendId}/primary-table | ConnectException | 0 |
| REFUSED | web-ev | GET /v1/user/email/verification | ConnectException | 0 |
| REFUSED | web-ev | GET /ev-service/v1/tags/main | ConnectException | 1 |
| REFUSED | web-ev | GET /ev-service/v1/users/me/lectures/latest | ConnectException | 0 |
| REFUSED | web-ev | GET /ev-service/v1/tags/main/{tagId}/evaluations | ConnectException | 0 |
| REFUSED | web-ev | GET /ev-service/v1/tags/search | ConnectException | 0 |
| REFUSED | web-ev | GET /ev-service/v1/lectures | ConnectException | 0 |
| REFUSED | web-ev | GET /ev-service/v1/lectures/{lectureId}/evaluation-summary | ConnectException | 0 |
| REFUSED | web-ev | GET /ev-service/v1/lectures/{lectureId}/evaluations/users/me | ConnectException | 0 |
| REFUSED | web-ev | GET /ev-service/v1/lectures/{lectureId}/evaluations | ConnectException | 0 |
| REFUSED | web-ev | GET /ev-service/v1/evaluations/users/me | ConnectException | 0 |
| REFUSED | web-ev | GET /ev-service/v1/lectures/{lectureId}/semester-lectures | ConnectException | 0 |
| RESET | android-3.13.2 | GET /v1/notification/count | IOException: HTTP/1.1 header parser received no bytes | 2 |
| RESET | android-3.13.2 | GET /v1/course_books | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.2 | GET /v1/tables/{id} | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.2 | GET /v1/tables/recent | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.2 | GET /v1/users/me | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.2 | POST /v1/user/device/{registration_id} | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.2 | GET /v1/popups | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.2 | GET /v1/configs | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.2 | GET /v1/themes | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.2 | GET /v1/semesters/status | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.3-rc | GET /v1/notification/count | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.3-rc | GET /v1/course_books | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.3-rc | GET /v1/tables/{id} | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.3-rc | GET /v1/tables/recent | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.3-rc | GET /v1/users/me | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.3-rc | POST /v1/user/device/{registration_id} | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.3-rc | GET /v1/popups | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.3-rc | GET /v1/configs | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.3-rc | GET /v1/themes | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | android-3.13.3-rc | GET /v1/semesters/status | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-4.3.3 | POST /v1/user/device/{id} | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-4.3.3 | GET /v1/configs | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-4.3.3 | GET /v1/popups | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-4.3.3 | GET /v1/themes | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-4.3.3 | GET /v1/course_books | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-4.3.3 | GET /v1/tables/{timetableId} | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-4.3.3 | GET /v1/tables/recent | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-4.3.3 | GET /v1/tables | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-4.4.0-beta | POST /v1/user/device/{id} | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-4.4.0-beta | GET /v1/configs | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-4.4.0-beta | GET /v1/popups | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-4.4.0-beta | GET /v1/themes | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-4.4.0-beta | GET /v1/course_books | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-4.4.0-beta | GET /v1/tables/{timetableId} | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-4.4.0-beta | GET /v1/tables/recent | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-4.4.0-beta | GET /v1/tables | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-3.11.0 | GET /v1/bookmarks | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-3.11.0 | GET /v1/configs | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-3.11.0 | GET /v1/configs | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-3.11.0 | GET /course_books | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-3.11.0 | GET /v1/semesters/status | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-3.11.0 | GET /v1/tables/{timetableId}/lecture/reminders | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-3.11.0 | GET /notification/count | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-3.11.0 | GET /v1/popups | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-3.11.0 | GET /v1/themes | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-3.11.0 | GET /v1/tables | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-3.11.0 | GET /v1/tables/{id} | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-3.11.0 | GET /v1/tables/recent | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-3.11.0 | POST /v1/user/device/{fcmToken} | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | ios-3.11.0 | GET /v1/vacancy-notifications/lectures | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-pc | GET /v1/course_books | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-pc | GET /v1/user/info | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-pc | GET /v1/tables | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-pc | GET /v1/tables/{timetableId} | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-pc | GET /v1/bookmarks | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-pc | GET /v1/tags/{year}/{semester} | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-theme-market | GET /v1/users/me | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-theme-market | GET /v1/themes/best | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-theme-market | GET /v1/themes/friends | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | rn-friends | GET /v1/friends | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | rn-friends | GET /v1/friends/{friendId}/coursebooks | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | rn-friends | GET /v1/friends/{friendId}/primary-table | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-ev | GET /v1/user/email/verification | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-ev | GET /ev-service/v1/tags/main | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-ev | GET /ev-service/v1/users/me/lectures/latest | IOException: HTTP/1.1 header parser received no bytes | 1 |
| RESET | web-ev | GET /ev-service/v1/tags/main/{tagId}/evaluations | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-ev | GET /ev-service/v1/tags/search | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-ev | GET /ev-service/v1/lectures | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-ev | GET /ev-service/v1/lectures/{lectureId}/evaluation-summary | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-ev | GET /ev-service/v1/lectures/{lectureId}/evaluations/users/me | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-ev | GET /ev-service/v1/lectures/{lectureId}/evaluations | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-ev | GET /ev-service/v1/evaluations/users/me | IOException: HTTP/1.1 header parser received no bytes | 0 |
| RESET | web-ev | GET /ev-service/v1/lectures/{lectureId}/semester-lectures | IOException: HTTP/1.1 header parser received no bytes | 0 |
