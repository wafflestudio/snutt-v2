// 아이콘만 있는 컨트롤의 선택자. 앱에 accessibilityIdentifier 가 하나도 없어서(4.3.3) 보이는 텍스트나
// 접근성 레이블로만 고를 수 있다. 텍스트가 없는 아이콘은 여기 한 곳에 모아 둔다.
//
// 가정: SwiftUI 는 에셋 이름으로 만든 Image(Image("nav.menu", bundle:))의 접근성 레이블로 에셋 이름을 쓴다.
//       Tuist 생성 접근자 `XAsset.foo.swiftUIImage` 가 이 경로다. 정규식의 '.' 은 일부러 이스케이프하지 않았다
//       ("nav.menu" 와 "nav menu" 둘 다 맞게).
//       Image(uiImage:) 로 만든 아이콘은 레이블이 없어 텍스트로 고를 수 없다(좌표로 처리, 해당 플로에 표시).
//       SF Symbol 의 시스템 레이블은 로케일마다 다르고 소스에서 확인할 수 없다. 후보를 넓게 잡았다.
// 맥에서 처음 돌릴 때 `maestro hierarchy` 로 실제 레이블을 보고 이 파일만 고치면 된다.
output.sel = {
  // iOS 26 시간표 툴바 (Modules/Feature/Timetable/Sources/UI/TimetableScene+Toolbar.swift toolbarContentForNewDesign)
  timetableMenu: 'nav.menu',        // TimetableAsset.navMenu, Resources/Assets.xcassets/nav.menu.imageset
  timetableAddMenu: 'nav.plus',     // addLectureMenu label TimetableAsset.navPlus
  timetableBookmark: 'nav.bookmark',// NavigateToBookmarkMessage 버튼

  // 시간표 메뉴 시트 (UI/TimetableMenu)
  menuCreate: 'nav.plus',           // TimetableMenuContentView.swift headerView, "나의 시간표" 오른쪽
  menuDuplicate: 'menu.duplicate',  // TimetableMenuSectionRow.swift 복사 버튼
  menuEllipsis: 'menu.ellipsis',    // TimetableMenuSectionRow.swift 더보기 버튼

  // 시트 상단 바 (Modules/Shared/SharedUIComponents/Sources/Sheet/SheetTopBar.swift)
  // Image(systemName: "checkmark") / Image(systemName: "xmark"). 시스템 레이블 추정치. 검증 필요.
  sheetConfirm: '(?i)(checkmark|체크.*|선택.*|확인|완료|done)',
  sheetCancel: '(?i)(xmark|close|닫기|취소)',

  // 검색 툴바 (UI/LectureSearchScene.swift searchSceneForNewDesign)
  searchFilter: 'search.filter',    // TimetableAsset.searchFilter
  searchBookmarkToggle: 'nav.bookmark(.on)?',

  // 친구 탭 툴바 (Modules/Feature/Friends/Sources/UI/FriendsScene.swift toolbarContent)
  friendsMenu: '(?i)(line.3.horizontal|menu|메뉴|목록)',          // Image(systemName: "line.3.horizontal")
  friendsAdd: '(?i)(person.badge.plus|add person|사람 추가|친구 추가)', // Image(systemName: "person.badge.plus")
  // 친구 목록 행의 … 는 FriendsAsset.menuEllipsis(Friends/Resources/Assets menu.ellipsis)라 menuEllipsis 와 같은 레이블

  // 안내 팝업 닫기 (Modules/Shared/SharedUIComponents/Sources/GuidePopup/ImageGuidePopup.swift closeButton)
  guidePopupClose: 'guide.popup.xmark',  // SharedUIComponentsAsset.guidePopupXmark

  // 강의 일기장 카드의 삭제 (Modules/Feature/LectureDiary/Sources/UI/Components/ExpandableDiarySummaryCell.swift:105-110)
  diaryTrash: 'trash',                   // LectureDiaryAsset.trash (Resources/Assets trash.imageset)
};
