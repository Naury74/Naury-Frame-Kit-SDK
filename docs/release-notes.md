# Release Notes

## 1.0.0-alpha17 (iOS)

iOS만 새로 냅니다. Android는 1.0.0-alpha16 그대로입니다.

### 고침

- iOS: 프레임워크의 표시 버전(`CFBundleShortVersionString`)이 `1.0.0-alpha16` 형식이라 FrameKit을 넣은 앱을 App Store Connect에 올릴 때 거부될 수 있던 문제. 이제 `1.0.0`처럼 숫자만 쓰고, 판 번호는 빌드 번호(`CFBundleVersion`)와 `FrameKitInfo.version`으로 구분함

## 1.0.0-alpha16

### 더함

- 사진: 호스트가 자르기 비율을 고정하거나 허용 목록으로 제한하고, 원형 안내선과 최소 출력 크기를 정할 수 있음(`CropConfig`). 원본이 최소 크기보다 작으면 `SOURCE_TOO_SMALL`로 끝남. 영상 편집기도 같은 설정을 받음
- 사진: 처음 열 도구(`initialTool`)와 글자 수·요소 수 한도, 색 견본 목록(`ToolOptions`)을 정할 수 있음
- 사진: 틀 도구를 더함. 1:1·4:5·9:16·16:9에 맞춰 색이나 흐린 사진 바탕과 여백을 둠
- 사진·영상: 보정 도구에 한 번 눌러 맞추는 자동 보정을 더함. Android와 iOS가 같은 값을 냄
- 사진·영상·움직이는 이미지: 기기의 사진이나 로고를 스티커처럼 얹을 수 있음. 배경을 지운 피사체를 스티커로 만들어 다른 사진에 붙일 수 있음
- 사진: 가리기 도구에서 얼굴을 찾아 한 번에 가림. Android는 선택 모듈 `framekit-faces`(모델 포함, 내려받기·권한 없음), iOS는 기기의 Vision을 씀
- 영상: 화질 단계, HEVC, 목표 파일 크기를 정할 수 있음(`VideoExportConfig`). HEVC 인코더가 없으면 H.264로 저장하고 경고를 남김. 원하면 저장 전에 해상도·화질과 예상 크기를 고르는 시트를 띄움(`saveOptions`)
- 영상: 클립 경계마다 검정·흰색을 거치는 페이드 전환을 넣을 수 있음
- 영상: 지금 프레임을 사진으로 담아 결과와 함께 돌려받고, 지금 프레임으로 정지 화면 클립을 넣을 수 있음
- 음성·영상·움직이는 이미지: 소리 조각 음량 맞추기를 더함. 음성 편집기에는 긴 무음 구간을 한 번에 줄이는 다듬기 도구를 더함
- 영상·움직이는 이미지: 음성이 나오는 동안 배경 음악을 줄이는 설정을 더함(기본 꺼짐)
- 글자 도구에 스타일 프리셋 줄을 더함. 앱이 브랜드 프리셋을 카탈로그(`EditorCatalog.textStyles`)로 넣을 수 있음
- 영상·움직이는 이미지: 글자에 등장·퇴장 효과(나타나기, 위로 올라오기, 튀어나오기, 타자기)를 넣을 수 있음. 미리보기와 저장 결과가 같음
- 글자·그리기·워터마크·움직이는 이미지 배경의 색 견본 줄 끝에 색 직접 고르기를 더함. Android는 색조 고리와 채도·밝기 사각형, HEX 입력이 있는 창에서 고르고, iOS는 시스템 색 선택기를 씀. 고른 색은 창을 닫을 때 한 번만 반영되고, 견본에 없는 색이면 마지막 견본에 그 색이 보임
- 결과를 기기 갤러리(Android MediaStore, iOS 사진 보관함)나 호스트가 정한 폴더에 이름 규칙으로 저장할 수 있음(`OutputTarget`)
- 사진·영상 결과와 함께 다시 편집할 수 있는 편집 내용(`EditedProject`)을 돌려줌. 요청의 `project`로 같은 편집을 다시 열 수 있음
- 편집기 열기, 도구 열기·적용, 저장 시작·완료·실패·취소를 앱에 알리는 분석 이벤트(`FrameKitEvents`)를 더함. 사용자 내용과 파일 경로는 담지 않음
- Android: HEIC·HEIF(API 28 이상)와 AVIF(API 31 이상) 사진을 열 수 있음. iOS는 16 이상에서 AVIF를 받음
- Android: 화면 없이 움직이는 이미지(`MotionProcessor`)와 소리(`AudioProcessor`)를 만들 수 있음
- Android: TalkBack으로 캔버스 위 요소를 고르고 옮기고 지우고 순서를 바꿀 수 있음. 영상 타임라인에서도 클립을 자르고 나누고 지울 수 있음

- Android: 앱 안 갤러리에서 여럿 고를 때 길게 눌러 끌면 지나간 칸을 한 번에 고름. 사진은 달별 머리말로 묶이고 머리말은 스크롤해도 위에 남음
- Android: 스티커 이모지에 검색·최근 쓴 것·피부색 고르기를 더함
### 바뀜

- 사진·영상·움직이는 이미지·음성 편집기 상단 바와 작은 버튼의 누르는 영역을 48dp로 넓히고, 글자를 키워도 잘리지 않게 함
- 영상 타임라인의 얇은 줄을 누르기 쉽게 넓히고 모든 줄에 이름을 보임. 타임라인에서 글자·스티커·가리기를 누르면 그 도구가 열림
- 움직이는 이미지의 소리 줄을 키우고 빈 곳을 눌러도 음악 선택기가 열리지 않게 함
- 문서 감지가 숲·밤 건물 같은 풍경 사진을 문서로 잘못 보던 경우를 크게 줄임
- 스캐너를 닫거나 마지막 쪽을 지울 때 확인하거나 되돌릴 수 있게 함. 가로 화면에서는 조작부가 미리보기 옆에 놓임
- 앱 안 갤러리에서 사진이 많아도 멈추지 않게 하고, 권한이 없어지면 안내 화면을 보임
- 잘못된 고르기 요청은 취소 대신 `INVALID_CONFIGURATION` 실패로 돌려줌
- Android: 배경 제거 모델을 내려받는 진행 막대가 물결치게 함
- Android: 앱 안 갤러리에서 아래쪽 내비게이션 바와 고른 항목 줄 밑으로 지나가는 칸이 흐려짐
- Android: 사진·영상·움직이는 이미지에서 고른 글자·스티커·도형의 틀에 지우기(왼쪽 위)·돌리기(오른쪽 위)·크기(오른쪽 아래)·복제(왼쪽 아래) 손잡이를 둠. 한 손가락으로 돌리면 90도마다 멈춤. 영상·움직이는 이미지는 지우기·복제 없이 돌리기·크기 손잡이만 둠. 도형의 오른쪽 아래 손잡이는 전처럼 가로·세로를 따로 바꿈
- Android: TalkBack에서 캔버스 위 요소마다 옮기기·크게·작게·15도 돌리기·복제·지우기 동작이 있고, 키보드 방향키·+·-·[·]·Delete·Ctrl+D로도 다룸. 캔버스 확대도 TalkBack 동작과 +·-·0·방향키로 함
- Android: 그리기·가리기·자르기에서 확대·이동하려면 두 손가락을 거의 함께 댐. 먼저 댄 손가락이 움직이기 시작하면 그리기·자르기로 봄. 그리는 중에 두 번째 손가락이 닿으면 그리던 획은 남기지 않음
- Android: 문서 보정 모서리를 키보드(Tab·방향키)와 TalkBack으로 옮길 수 있고, 꼬이거나 오목해지는 자리로는 옮겨지지 않음
- iOS: 무음 스위치를 켜도 편집기 미리 듣기 소리가 남. 듣는 동안만 재생 카테고리로 바꾸고 앱 설정으로 되돌림

- Android: 앱 안 갤러리의 크게 보기 단추를 칸 왼쪽 아래 단추로 옮기고, 크게 보기 아래 썸네일 줄을 넘겨 볼 수 있게 함
- Android: 여러 장 사진 편집과 슬라이드쇼의 사진 순서는 길게 눌러 끌어 바꿈. 화살표 버튼은 뺌
- Android: 사진·마이크·카메라 권한을 다시 묻지 않음으로 거부하면 안내 화면에 설정 열기를 보임
- Android: 편집기 슬라이더를 끄는 동안 트랙을 확대해 보여 줌. 안내 메시지는 편집 영역 안에 뜸
- Android: 글자 꾸밈과 워터마크 상자·그림자를 켜고 끄는 칩으로 바꿈
- Android: 확대한 사진에서 텍스트·스티커 도구를 쓰는 동안에는 한 손가락으로 화면이 움직이지 않음
- Android: 누르고 말하기 중 시스템이 손가락을 가져가면 녹음을 버리지 않고 보냄
- Kinetica UI 키트를 1.0.0-alpha08로 올림. 앱이 kinetica-ui를 직접 쓴다면 1.0.0-alpha08 이상으로 맞추면 됨
### 고침

- 녹음부터 시작해 편집 화면으로 넘어온 뒤 바로 닫으면 묻지 않고 녹음이 사라지던 문제
- 화면 회전·다크 모드 전환·폴드 펼침 때 진행 중인 녹음이 지워지던 문제. 앱이 백그라운드로 가면 녹음을 잠시 멈춤
- 홈으로 나가도 음성·움직이는 이미지 미리보기 소리가 이어지던 문제
- 영상: 소리 끌 구간을 고른 뒤 다른 클립을 고르고 손잡이를 끌면 앱이 멈추던 문제
- 영상: 저장 마무리 중 취소하면 결과 파일이 남던 문제와, 클립 끝을 끄는 동안 손잡이가 손가락에서 떨어지던 문제
- 사진: 여러 장 편집 중 앱이 종료되면 보지 않던 사진의 편집이 저장에서 빠지던 문제
- 사진: 배경을 지우는 동안 다른 사진으로 옮기면 결과가 엉뚱한 사진에 들어가던 문제, 확대하면 선택 손잡이가 지나치게 작아지던 문제
- 움직이는 이미지: 사진을 누르면 앞 사진이 보이던 문제와, 크게 저장해도 원본 GIF가 720px로 나오던 문제
- 스캐너: 카메라 권한을 거부하면 앱이 멈추던 문제와, PDF로 스캔할 때 21쪽부터 빠지던 문제
- 배경 제거·글자 인식이 처리 프로세스가 한 번 끊긴 것만으로 다시 쓸 수 없게 되던 문제
- iOS: 음성·움직이는 이미지 저장을 취소해도 저장이 끝나 결과가 넘어가던 문제
- iOS: 누르고 말하기에서 밀어 취소한 뒤 녹음이 다시 시작되던 문제
- iOS: 사진을 많이 열면 메모리가 모자라던 문제. 보는 장 근처만 크게 풂

## 1.0.0-alpha15 (iOS)

iOS도 1.0.0-alpha15로 맞춥니다. Android 1.0.0-alpha15 내용은 아래 절에 있습니다.

### 고침

- iOS: 그리기 도구 도형 줄에서 둥근 사각형 이름이 `shape_rounded_rectangle`로 보이던 문제. 화면에 보이는 이름 키가 모든 언어에 있는지 확인하는 시험을 더함
- iOS: 사진·영상·움직이는 이미지 편집기에서 되돌리기 버튼이 미리보기 윗부분을 가리던 문제

## 1.0.0-alpha15 (Android)

Android만 새로 냅니다. iOS는 1.0.0-alpha14 그대로입니다.

### 바뀜

- Kinetica UI 키트를 1.0.0-alpha06으로 올림. 앱이 kinetica-ui를 직접 쓴다면 1.0.0-alpha06 이상으로 맞추면 됨
- 저장 중 진행 원이 진행되는 동안 물결치고, 진행이 멈추면 잦아듦. '애니메이션 삭제' 설정에서는 물결 없이 그림
- 녹음 화면과 녹음 시트의 소리 막대가 끊기지 않고 흐름. 새로 녹음할 때마다 막대를 비움

### 고침

- 누르고 말하기 녹음 버튼을 TalkBack에서 쓸 수 없던 문제. 두 번 탭하면 탭 녹음을 시작함

## 1.0.0-alpha14 (iOS)

iOS만 새로 냅니다. Android는 1.0.0-alpha13 그대로입니다.

### 고침

- iOS: Xcode 27에서 만든 결과물의 모듈 인터페이스에 최신 컴파일러만 읽는 문법(`Swift::Bool` 같은 모듈 선택자)이 들어 있어, Xcode 26 이하에서 FrameKit 모듈을 만들지 못하던 문제. 이제 Xcode 16(Swift 6.0) 이상에서 빌드됨

## 1.0.0-alpha13

### 추가

- Android: `AudioEditorConfig.recorderPresentation`(`RecorderPresentation.FULL_SCREEN` 기본, `SHEET`). `SHEET`면 녹음만 하는 요청(`Capture(MediaKind.AUDIO)` + `editAfterRecording = false`)을 호스트 화면 위 아래쪽 시트로 띄움. `FrameKitContract`·`AudioEditorContract` 모두 적용되고, 그 밖의 요청에서는 무시함(검증 오류 아님). 끌어 내리기·바깥 누름·뒤로 가기로 닫을 때 녹음이 있으면 버릴지 물음
- iOS: `AudioEditorConfig.recorderPresentation`(`RecorderPresentation.fullScreen`·`.sheet`, 기본 `.fullScreen`). 녹음만 하는 요청(`.capture`, `editAfterRecording: false`)을 녹음 조작부 높이의 아래 시트로 띄움. 아래로 끌어 닫으면 닫기 단추와 같고(녹음 중이면 녹음을 버림) 결과는 `cancelled` 한 번. UIKit 화면·SwiftUI 수정자·진입점 모두 지원. 그 밖의 요청에서는 무시
- iOS: `FrameKitEditorControl`. 앱이 만든 몸짓(화면 가장자리 밀어 닫기 등)으로 편집기를 닫을 수 있음. `requestClose()`는 닫기 단추와 같은 흐름(바꾼 내용이 있으면 버리기 확인, 녹음 중이면 녹음을 버리고 닫기, 저장 중에는 무시)이고, `canDismissInteractively`로 지금 닫을 수 있는지 알 수 있음. 모든 편집기 화면(`FrameKit*ViewController`의 `control`, `init(request:control:completion:)`)과 SwiftUI 수정자·뷰의 `control:` 인자로 넘김. 결과는 한 번만 옴

### 바뀜

- Android: 음성 편집기의 녹음 도구가 화면 너비와 상관없이 낮은 아래쪽 시트로 열림(예전에는 넓은 화면에서 가운데 카드, 취소 버튼 포함). 가로 화면처럼 높이가 낮으면 시간·파형과 녹음 버튼을 나란히 두어 버튼이 가려지지 않음
- iOS: 음성 편집기 안의 녹음 시트가 큰 시트 대신 녹음 조작부 높이로 뜸(iOS 16 이상)
- iOS: alpha12의 자르기 저장 오류 수정 포함

## 1.0.0-alpha12

### 고침

- 자르기 손잡이를 사진 가장자리까지 끈 뒤 저장하면 "편집값이 올바르지 않음"(`INVALID_PROJECT`, iOS `invalidProject`)으로 저장되지 않던 문제(Android·iOS). 경계 계산 오차로 자르기 값이 0~1을 아주 조금 넘던 것을 안으로 맞추고, 검사도 1e-9까지의 오차를 허용함. 이 오차가 남은 이어 편집 세션도 그대로 열림
- 아주 가늘고 긴 사진을 크게 기울이면 가장 큰 자르기도 최소 크기(16px)보다 작아 저장되지 않던 문제. 그 기울기에서 가능한 크기까지를 최소로 봄

## 1.0.0-alpha11

### 추가

- iOS: 편집 중 앱이 종료된 뒤 같은 편집기를 같은 입력으로 다시 열면 마지막으로 적용한 편집을 복원함(사진·영상·움직이는 이미지·음성, 통합 진입점). 사진·영상 혼합 편집은 복원하지 않음. 남은 세션은 결과를 보내면 지우고 7일 지나면 정리
- iOS: `SuggestedAction.openSettings`. 카메라·마이크 권한 거부에 씀

### 바뀜

- iOS: iOS 26 이상에서는 버튼·상단 바 바탕에 시스템 Liquid Glass를 씀. 그 아래 버전은 예전 모양
- iOS: 최소 버전을 iOS 15로 낮춤(예전 17). 배경 제거는 iOS 17 이상에서만 보임. Swift Package의 `platforms`도 `.iOS(.v15)`
- 사진·영상 혼합 편집의 영상 항목에서도 클립 줄(나누기·순서 바꾸기·지우기·추가)이 보임. 항목마다 결과는 하나
- iOS: 고를 개수(`pickMultiple`)나 넘긴 파일(`files`)이 편집기 상한보다 많으면 `invalidConfiguration` 대신 Android처럼 상한까지만 엶. `maxItems`는 1~100
- Android: 통합 계약이 `EditorChooser.AUTO`로 사진(또는 사진·영상)을 고르게 하면 열 편집기가 지원하는 사진 형식(JPEG·PNG·WebP, 한 장이면 GIF도)만 고를 수 있음. 고른 것이 모두 열 수 없는 형식이면 `Cancelled` 대신 `UNSUPPORTED_FORMAT`
- Android: 혼합 편집에서 저장을 마친 항목은 더 고칠 수 없게 잠김(고쳐도 결과에 담기지 않던 문제). 원본을 열지 못한 항목은 저장할 때 빼고 저장할지 묻고, 모두 열지 못했으면 실제 이유(`PERMISSION_DENIED` 등)로 실패
- Android: 움직이는 이미지·음성 편집기도 원본을 열지 못한 화면에서 닫으면 `Cancelled` 대신 그 이유로 `Failure`를 돌려줌. 음성 편집기는 열기 실패를 모두 `UNSUPPORTED_FORMAT`으로 알리던 것을 `PERMISSION_DENIED`·`SOURCE_UNAVAILABLE`·`DECODE_FAILED` 등으로 나눔
- Android: 음성 편집기에서 호스트가 `RECORD_AUDIO`를 선언하지 않았으면 녹음 도구를 숨기고, `Capture(MediaKind.AUDIO)`는 바로 `PERMISSION_DENIED`(마이크가 없으면 `UNSUPPORTED_OPERATION`)로 실패
- Android: `MotionEditorConfig`·`AudioEditorConfig`도 `allowUndo = false`이면서 `allowRedo = true`이면 `INVALID_CONFIGURATION`
- Android: `files/framekit/recordings`의 녹음 파일 중 7일이 지났고 남은 편집 세션이 쓰지 않는 것을 편집기 실행 때 정리함
- iOS: 카메라·마이크 권한 거부는 `permissionDenied`에 `suggestedAction == .openSettings`(새 값)로 알림. 촬영 전에 카메라 권한을 먼저 물음
- iOS: 저장 중 앱이 잠시 뒤로 가도 이어서 저장함. 저장 공간 부족은 `insufficientStorage`, 중단은 다시 시도할 수 있는 `outputWriteFailed`로 알림(예전에는 해상도를 낮추라는 `encodeFailed`)
- iOS: 상한을 넘어 고르거나 넘긴 항목, 일부를 열 수 없는 항목이 있으면 화면에 알림

### 고침

- iOS: 영상 녹화(`.capture`)에서 앱 Info.plist에 `NSMicrophoneUsageDescription`이 없으면 시스템이 앱을 끝낼 수 있던 문제. 이제 미리 `invalidConfiguration`으로 끝냄
- Android: 통합 계약이 원본을 살펴보는 중(움직이는 이미지 확인·혼합 확인·원본 보내기) 회전하거나 프로세스가 다시 시작되면 투명한 화면에 멈추던 문제
- Android: 앱이 백그라운드일 때 저장이 끝나면 화면으로 돌아올 때까지 결과를 미뤄, 그사이 프로세스가 끝나면 결과 파일이 남고 편집이 사라지던 문제. 이제 바로 돌려줌
- Android: 혼합 편집에서 저장한 결과를 메모리에만 두어 프로세스가 다시 시작되면 저장한 파일이 버려지고 다시 저장하던 문제
- Android: 카메라 권한 창이 떠 있는 동안 회전하면 빈 화면에 멈추던 문제
- Android: 문서 스캐너가 기기 카메라 앱으로 찍은 사진을 펴는 중 회전하면 빈 화면에 멈추던 문제
- Android: 움직이는 이미지·음성 저장에서 저장 공간이 모자라도 `ENCODE_FAILED`로 알리던 문제. 이제 `INSUFFICIENT_STORAGE`
- Android: 녹음기로만 쓰는 음성 편집기(`editAfterRecording = false`)에서 녹음 파일을 결과로 옮기지 못하면 바로 실패하고 녹음이 사라지던 문제. 이제 녹음을 남겨 두고 다시 시도를 물음
- iOS: 통합 진입점이 파일 앱 등의 보안 범위 URL을 열지 못해 `unsupportedFormat`·`outputWriteFailed`로 끝나던 문제. 없는 파일은 `sourceUnavailable`, 권한 없음은 `permissionDenied`, 빈 파일은 `decodeFailed`
- iOS: 선택기에서 고른 파일을 복사하지 못하면 취소로 끝나던 문제. 모두 실패하면 오류 화면, 일부만 실패하면 알림
- iOS: 혼합 편집에서 열지 못한 항목 때문에 닫지도 저장하지도 못하던 문제. 그 항목만 뺄 수 있고, 여는 중인 항목은 기다렸다 저장함
- iOS: UIKit 편집기 위에 다른 화면을 띄우거나 탭을 바꾸면 편집이 취소되던 문제. 내비게이션에 넣은 SwiftUI 편집기는 뒤로 가면 `cancelled`를 보냄
- iOS: 마이크 권한을 묻는 사이 편집기나 녹음 시트를 닫아도 녹음이 시작되던 문제, 전화 등으로 녹음이 끊기면 상태가 어긋나던 문제
- iOS: 녹음이 끝나면 앱이 쓰던 오디오 세션까지 꺼서 앱의 재생이 멈추던 문제
- iOS: 호스트가 닫은 혼합 편집의 저장 파일, 닫힌 뒤 끝난 원본 보내기 복사본, 열기에 실패한 원본의 임시 복사본, 종료로 남은 영상 저장 임시 파일이 남던 문제
- iOS: 영상·소리 원본 복사를 주 스레드에서 해 큰 파일에서 화면이 멈추던 문제

## 1.0.0-alpha10

Android와 iOS를 같은 번호로 배포합니다. iOS 첫 판이 1.0.0-alpha09라 Android는 alpha09를 건너뜁니다. 아래 내용은 두 플랫폼에 같이 들어갑니다(Android 전용 이름은 iOS에서 `mixedSelection: .edit`·`.reject`, `EditorAction.editEach`).

### 추가

- 사진·영상 혼합 편집: 통합 계약에서 사진과 영상을 섞어 고르면 아래 줄에서 항목을 오가며 각각 편집하고 한 번에 저장함. `FrameKitRequest.mixedSelection`(`EDIT` 기본, `REJECT`), 고르기 시트의 `EditorAction.EDIT_EACH`("하나씩 편집")

### 바뀜

- 사진과 영상을 섞어 고르면 예전에는 `UNSUPPORTED_OPERATION`으로 실패했으나 이제 혼합 편집 화면이 열림. 예전 동작이 필요하면 `mixedSelection = MixedSelection.REJECT`
- 고르기 시트의 섞인 원본 안내 문구를 바꿈
- 사진·영상·움직이는 이미지 편집기의 도구 화면에서는 저장 버튼을 숨김. 도구를 적용하거나 닫은 뒤 저장함

### 고침

- 영상 편집기에서 자르기·회전 같은 도구를 열면 미리보기 영상이 작게 한쪽으로 그려지던 문제

## 1.0.0-alpha08

### 바뀜

- 편집 화면을 Kinetica UI 키트(`com.naurylab:kinetica-ui:1.0.0-alpha05`)로 다시 그림. `EditorUiConfig`의 강조색·패널 색·모서리·글꼴·햅틱 설정은 그대로 적용됨. 앱이 kinetica-ui를 직접 쓴다면 1.0.0-alpha05 이상으로 맞추면 됨
- 버튼·스위치·진행 표시·아이콘 버튼, 보정 다이얼과 값 슬라이더, 칩 줄, 확인 창의 모양과 움직임이 바뀜. 공개 API(`FrameKitDialog`, `DialSlider`, `ValueSlider`, `ChoiceChips` 등)는 그대로
- 보정 다이얼: 눈금·큰 눈금·기준값의 진동을 나눔. 오른쪽에서 왼쪽으로 쓰는 언어, '애니메이션 삭제' 설정, 키보드 방향키 조작에 대응
- 확인 창은 폰에서 아래 시트, 넓은 화면에서 가운데 카드로 뜨고, Android 12 이상에서는 뒤 화면이 흐려짐. 비율 직접 입력처럼 입력란이 있는 창이 키보드에 가리던 문제를 고침
- 앱 안 갤러리: 상단 바를 사진이 비치는 블러 바로 바꾸고(Android 12 이상), 고른 순서 표시를 새로 그림
- 가로 스크롤 끝 흐림이 오른쪽에서 왼쪽으로 쓰는 언어에서 반대쪽에 그려지던 문제를 고침

## 1.0.0-alpha07

### 추가

- 그리기 도구의 "도형": 사각형·둥근 사각형·원·삼각형·별·선·화살표·양쪽 화살표를 끌어서 그림. 테두리·점선·채우기, 색·굵기·불투명도 선택
- 도형은 처음에 가로세로 1:1(정사각형·정원)로 그리고, 고른 뒤 크기 손잡이로 가로·세로를 따로 조정(거의 정사각형이면 맞춤). 선·화살표는 끝점을 옮기며 45도 단위로 맞춤. 눌러서 옮기기·두 손가락 회전·복제·삭제, 고른 채 색·굵기·모양을 바꾸면 바로 적용
- `ImageOverlay.Shape`, `ShapeKind`, `ShapeStyle`: 화면 없이 처리(headless)에서도 도형을 넣을 수 있음

### 바뀜

- 선택한 텍스트·스티커의 삭제·크기 손잡이 아이콘에 가운데 선이 하나 더 그려지던 문제를 고침

## 1.0.0-alpha06

### 바뀜

- 영상 편집기에서 끝까지 재생하면 현재 시간이 전체 길이보다 크게(예: 0:08.3 / 0:08.0) 보이던 문제를 고침

## 1.0.0-alpha05

### 추가

- `framekit-scanner`: 카메라 문서 스캐너. 미리보기에서 문서 테두리를 실시간으로 찾아 표시하고 자동 촬영, 여러 쪽 연속 촬영, 찍은 쪽을 펴서 스캔 보정. `DocumentScanContract`로 단독 사용
- `EditorInput.Capture(MediaKind.IMAGE)`로 PDF를 만들면 스캐너로 찍은 뒤 PDF 편집기로 넘어감
- 휘거나 접힌 종이: 실제 테두리 곡선을 찾아(`DocumentOutline`, `DocumentDetector.Analysis.outline`) 곡선을 따라 반듯하게 폄. 모서리도 휜 변에 끌려가지 않고 실제 모서리에 맞춤
- 문서 감지: 글자가 빽빽한 영수증, 흰 종이를 밝은 바탕에 둔 경우에 더 잘 찾고, 카메라용 `insideOnly`(모서리가 화면 끝에 닿는 결과 제외) 옵션 추가

## 1.0.0-alpha04

### 바뀜

- 녹음 화면의 상단 바를 다른 편집 화면과 같은 모양으로 맞춤
- 밝은 테마에서 영상·음성 타임라인의 처음 앞·끝 뒤 영역이 회색 덩어리로 보이던 문제와 음성 조각 선택 표시가 잘 보이지 않던 문제를 고침

## 1.0.0-alpha03

### 바뀜

- 문서 감지가 더 잘 됨: 바탕과 밝기가 비슷한 종이, 그림자가 진 종이, 나무 책상·색 있는 천 위의 종이도 찾음. 둥글거나 손가락에 가린 모서리도 실제 종이 모서리에 맞춤
- PDF로 저장할 때는 문서 보정 도구가 감지 여부와 상관없이 맨 앞에 나와, 찾지 못한 문서도 모서리를 직접 맞춰 펼 수 있음
- 여러 쪽을 PDF로 묶을 때 "모든 쪽 스캔"으로 남은 쪽을 한 번에 펴고 같은 스캔 방식을 적용. 문서를 찾지 못한 쪽은 그대로 두고 알려 줌
- `DocumentDetector.detect`/`analyze`에 채도(`chroma`)를 넘길 수 있음(선택)
- 편집 화면 상단 바를 새로 디자인: 제목은 가운데, 닫기·뒤로는 원형 버튼, 저장은 강조색 캡슐 버튼. 상단 바 아래는 화면과 자연스럽게 이어짐. 공통 컴포넌트 `FrameKitNavigationBar`로 제공
- 사진 편집 화면에서 사진의 빈 곳을 한 번 누르면 상단 바·도구 등 조작부를 숨기고, 다시 누르면 보임
- 편집기가 원본을 고를 때 `framekit-picker`가 있으면 앱 안 갤러리를 씀(시스템 선택기를 계속 쓰려면 `EditorUiConfig(picker = PickerStyle.SYSTEM)`)

### 추가

- `framekit-picker`: 앱 안 사진·영상 갤러리. 앨범별·날짜별 보기, 고른 순서 번호, 크게 보기(확대·축소, 썸네일 줄), 개수·크기·영상 길이·형식 제한, 폴드·태블릿 화면 대응. `MediaPickerContract`로 단독 사용하거나 편집기에서 자동으로 사용. 호스트가 사진 읽기 권한을 선언하지 않았거나 거부하면 시스템 사진 선택기로 대신함
- `EditorUiConfig.picker`(`PickerStyle.AUTO`/`SYSTEM`)
- `FrameKitNavigationBar`, `Modifier.frameKitGlass`: 호스트 화면에서도 같은 상단 바·버튼 모양을 쓸 수 있음

## 1.0.0-alpha02

### 바뀜

- 영상 편집기 타임라인을 줄(영상·원본 소리·배경 음악·음성·텍스트·가리기)로 나눈 트랙 타임라인으로 바꿈. 고른 클립의 양 끝을 끌어 바로 자르고(구간 도구 대신), 무엇을 고르냐에 따라 아래 동작이 바뀜
- 배경 음악·음성을 한 줄에 여러 조각으로 넣고 나누기·옮기기·양 끝 자르기·삭제·반복·볼륨·페이드인/아웃(`AudioClip.timelineEndUs`, `startOffsetUs`, `fadeInUs`, `fadeOutUs`, `AudioEditing`). 움직이는 이미지 편집기도 같은 방식의 소리 줄
- 원본 소리 구간 음소거와 되살리기(`VideoClip.mutedRanges`, `TimeRanges`)
- 소리 줄에 파형 표시(`WaveformExtractor`)
- 도구 화면의 상단 바: 닫기(X) 대신 뒤로 가기 화살표와 도구 이름(`EditorTopBar(toolTitle = …)`). 뒤로 가기는 시스템 뒤로 가기와 같아 바뀐 내용이 있으면 적용할지 묻는다.
- 도구 하단 바를 `ToolActionBar`로 교체: 왼쪽 초기화, 오른쪽 적용(아이콘과 글자). 넓은 화면에서는 패널 맨 아래에 고정. `ApplyCancelBar`는 deprecated.
- 도구 줄(`ToolRail`)이 가로로 넘칠 때 가려진 도구가 있는 쪽에 둥근 화살표(누르면 넘김)와 넓은 흐림을 보이고, 처음 한 번 살짝 밀었다 되돌려 옆으로 넘길 수 있음을 알림(`HorizontalScrollHints`)
- 텍스트 글꼴 이름 "손글씨" → "필기체"(13개 언어). 저장되는 글꼴 id `handwriting`은 그대로.
- 배경 제거 모델을 분리 프로세스(`:framekit_segmentation`)에서 실행. 모델이 기기에서 동작하지 못하면(SIGILL 등) 앱은 살아 있고 도구를 숨긴다(`BackgroundRemover.isAvailable`).
- 글자 인식도 분리 프로세스(`:framekit_ocr`)에서 실행(`TextRecognizer.isAvailable`). 사진을 열 때 도는 문서 판별·PDF 저장이 앱을 종료시키지 않는다.

### 추가

- 워터마크: 사진·영상 편집기 `WATERMARK` 도구(한 곳·반복·대각선·띠, 자리·크기·불투명도·색·기울기·촘촘함·상자·그림자, 무늬 그림 카드와 자리 고르기), 여러 장이면 모든 사진에 적용. 호스트 설정 `WatermarkConfig`(미리 채울 문구·추천 문구·열 때 바로 얹기·잠금), 모델 `Watermark`(`ImageProject.watermark`, `Timeline.watermark`), `WatermarkRenderer`, 세션 저장
- 음성 편집기 `AudioEditorContract`(`framekit-ui-audio`): 새로 녹음(탭·누르고 말하기, 잠시 멈춤·이어 녹음, 위로 밀어 고정·왼쪽으로 밀어 취소), 소리 파일 불러와 이어 붙이기, 재생 위치에 녹음 끼워 넣기·겹쳐 넣기, 나누기·구간 잘라 내기·구간만 남기기·양 끝 자르기·볼륨·페이드, 파형 타임라인, AAC(M4A) 저장, 프로세스 종료 후 이어 편집. 설정 `AudioEditorConfig`(녹음 방식·최대 길이·녹음 후 편집 여부·도구), `AudioExportConfig`
- `MediaKind.AUDIO`: `FrameKitContract`에서 `Capture(AUDIO)`(녹음)·`Pick(AUDIO)`(소리 파일 고르기), `audio/` MIME 원본은 음성 편집기로. 고르기 시트에 소리 편집(`EditorAction.EDIT_AUDIO`)
- `AudioTrackMixer.mixAudioOnly`(소리만 섞어 M4A로), `VoiceRecorder` 잠시 멈춤·이어 녹음
- 고르기 시트(`FrameKitRequest.chooser = EditorChooser.ASK`, `chooserActions`): 원본 미리보기와 함께 사진 편집·PDF·움직이는 이미지·영상 편집·편집 없이 보내기 중에서 선택. 기본은 이전처럼 자동(`AUTO`)
- 편집 없이 보내기 결과 `EditedMedia.isOriginal`
- 배경 음악과 음성 트랙(`AudioRole.MUSIC`/`VOICE`): 영상 편집기와 움직이는 이미지 편집기에서 음성 파일 불러오기·마이크 녹음(`VoiceRecorder`, `VoiceRecordDialog`, 호스트가 `RECORD_AUDIO`를 선언했을 때만), 트랙마다 볼륨·시작 위치·반복
- 움직이는 이미지 편집기에서 프로세스가 끝나도 편집 이어 가기, MP4 저장 시 소리 섞기(`AudioTrackMixer`)
- 움직이는 이미지 편집기 `MotionEditorContract`(`framekit-motion`, `framekit-ui-motion`): 사진으로 슬라이드쇼 만들기(카메라 움직임·전환·사진당 시간·부메랑·화면 비율), GIF·움직이는 WebP 편집(구간·속도·부메랑), 보정·필터, 움직이는 텍스트·스티커, MP4·GIF·움직이는 WebP 저장
- GIF·움직이는 WebP 인코더/디코더(네이티브 라이브러리 없음), 프레임 MP4 인코더, `MediaType.ANIMATED_IMAGE`
- `FrameKitContract`가 움직이는 GIF·WebP를 움직이는 이미지 편집기로 연다(`openAnimatedInMotionEditor`)
- 텍스트 꾸밈 세부 설정: 외곽선 색·두께, 배경 색·불투명도·모서리 둥글기·여백, 그림자 색·흐림·거리·불투명도
- 배경 제거 모델 내려받기 흐름: 이유·데이터 사용 안내(모바일 데이터면 강조), 진행률, 앱이 끝나도 이어받기, 다 받으면 바로 배경 제거(`BackgroundRemover.modelState`/`downloadModel`, `OnDeviceModelState`)
- 분리 프로세스 도구(`IsolatedWorkerService`, `IsolatedServiceClient`, `ProcessCrashGuard`, `PixelFiles`)

### 고침

- 여러 장 편집의 쪽 목록 미리보기가 편집 내용을 반영하지 않던 문제

## 1.0.0-alpha01

### 추가

- 호스트 카탈로그 `EditorCatalog`: 필터 값·스티커 이미지·폰트 파일을 편집기·저장·headless에 추가, 내장 항목 숨기기
- `EditorUiConfig.palette`(`EditorPalette`, 명암비 경고)와 `uiFontId`, 프라이머리 색 `primaryArgb`
- 영상 headless `VideoProcessor`
- Showcase Playground, 호스트 카탈로그 예제
- Maven Central 배포(`com.naurylab`, sources jar)
- 진입점: `EditorInput.Multiple`(사진 여러 장·영상 여러 개), `Pick(kind, maxItems)`(여러 개 고르기), `Capture(kind)`(카메라 앱으로 찍거나 녹화한 뒤 편집)
- 여러 장 사진 편집: 쪽 목록에서 고르기·추가·순서 변경·삭제, 사진마다 저장 또는 PDF 한 개로 저장(`ImageEditorConfig.maxImageCount`)
- PDF 저장: `ImageFormat.PDF`와 `PdfOptions`(A4·A5·Letter·Legal·사진 크기, 방향, 여백, dpi, 한 문서/사진마다), headless `ImageProcessor.startPdfExport`
- 문서용 필터 `문서`·`문서 흑백`
- 문서 보정(스캔) 도구(`ImageTool.DOCUMENT`): 문서로 판별된 사진에서만 노출·감지 제안, 네 모서리 자동 감지, 모서리 끌기와 돋보기, 원근 보정, 스캔 보정(`ScanMode`: 컬러·흑백·선명한 흑백·원래 색, 그림자·조명 얼룩 제거), 인식한 글자 보기·복사, 원본으로 되돌리기(`DocumentDetector`, `DocumentQuad`, `DocumentRectifier`, `ScanEnhancer`)
- PDF 결과의 `EditedMedia.recognizedText`로 인식한 글자를 호스트에 전달
- PDF 글자 레이어(OCR): 선택 모듈 `framekit-ocr`(ML Kit 한국어·영어, 기기 안에서 처리), `TextRecognizer`, `PdfOptions.recognizeText`, 경고 `TEXT_RECOGNITION_SKIPPED`
- 보정·필터·수평 맞추기 조절을 눈금 다이얼(`DialSlider`)로, 보정 항목은 값 호가 있는 원형 버튼으로
- 결과 `FrameKitResult.Success.outputs`(여러 결과), `EditedMedia.pageCount`, `MediaType.DOCUMENT`, 오류 코드 `CAMERA_UNAVAILABLE`
- 편집 화면 사용성: 원본 비교 버튼, 그리기·가리기 중 두 손가락 확대·이동, 자르기 비율 직접 입력과 자르기 중 회전, 텍스트 불투명도·자간·행간, 속도 패널의 결과 길이, 영상 가리기 마스크 이동·크기 조절
- 뒤로 가기로 열린 도구의 변경을 잃지 않도록 적용·버리기를 물음. 저장을 누르면 열린 도구의 변경을 먼저 적용
- 가로 스크롤 줄(툴바·칩·색상·필터·보정·쪽 목록) 끝 흐림으로 화면 밖 항목 표시
- 사진·영상 캔버스 확대: 두 손가락(손가락 중심 기준), 확대 중 한 손가락 이동, 사진은 빈 곳 두 번 탭으로 확대·복귀
- 자르기·회전에서 손을 떼면 남은 영역이 화면을 채우도록 자동으로 확대해 맞춤(사진·영상)
- 대화상자·저장 진행·안내 메시지를 테마 색·모서리를 따르는 FrameKit 디자인으로 변경(`FrameKitDialog`, `FrameKitSnackbarHost`)
- 접근성: 슬라이더 이름 읽기, 선택 표시(체크)를 색 외에도 표시, 색 이름, 48dp 누름 영역, 스위치 줄 전체 토글
- Apache License 2.0 (`LICENSE`, `NOTICE`)
- 다국어: 한국어·영어·일본어·중국어(간체·번체)·베트남어·태국어·인도네시아어·러시아어·스페인어·포르투갈어(브라질)·프랑스어·독일어(13개 언어), Showcase Playground 언어 선택

### 변경

- 배포 모듈은 Kotlin 언어·API 2.2, `kotlin-stdlib` 2.2.0 의존으로 빌드(호스트 Kotlin 2.2 이상 지원)
- `StickerToolPanel`의 `onAdd`는 이모지 대신 에셋 id를 넘김. 편집기의 `addSticker`도 에셋 id를 받음
- 스티커 검증은 이모지와 등록한 이미지 스티커를 모두 허용(`StickerCatalog`)
- **이름 변경**: `EditorUiConfig.accentArgb` → `primaryArgb`, `EditorPalette.onAccentArgb` → `onPrimaryArgb`. 프라이머리 색 위 글자색은 지정하지 않으면 자동으로 흰색·검정 중 잘 보이는 쪽을 씀(`EditorPalette.readableOn`). `contrastWarnings`에 프라이머리 색·패널 색 비교 추가
- 기본값: `VideoEditorConfig.maxClipCount` 10, `maxTimelineDurationUs` 10분
- **API 변경**: `VideoPreviewEngine.attachSurface/detachSurface`가 `SurfaceHolder` 대신 `Surface`(와 크기)를 받음. 미리보기는 TextureView로 그림
- headless 처리기의 `catalog` 기본값이 `null`(등록된 카탈로그 유지)로 바뀜
- 좁은 화면에서 도구 패널 높이를 제한하고 패널만 스크롤, 텍스트 입력 중에는 영상 타임라인을 숨김
- 초기화 버튼은 되돌릴 기준이 있는 도구에만 표시, 영상의 일괄 삭제는 실행 취소 안내

### 수정·안정성

- 사각형·원 가리기를 그리기 시작할 때 앱이 종료되던 문제(크기 0인 사각형) 수정
- 배경 제거 모듈의 ML Kit 모델 미리 받기 meta-data를 SDK에서 빼고 호스트가 넣도록 변경(글자 인식 모듈과 merge 충돌 방지)

- 실행 중 GL 오류가 나면 CPU 색 보정으로 대체
- 원본이 편집 중 삭제되거나 권한이 끊기면 `SOURCE_UNAVAILABLE`, 저장 공간 부족으로 쓰기 실패하면 `INSUFFICIENT_STORAGE`
- 내보내기 중 메모리 부족을 `INSUFFICIENT_MEMORY` 실패로 반환
- 영상 출력 긴 변을 4096px 이하로 제한(길쭉한 자르기에서 인코더 실패 방지)
- 영상 메타데이터를 읽지 못하는 파일, 미리보기 구성 실패, 필터 썸네일 실패가 화면을 멈추지 않음
- 이어 붙인 영상·배경 음악도 persistable 권한을 얻어 프로세스 종료 후 복원
- 썸네일 추출기 자원 누수와 닫힌 뒤 사용 문제 수정
- 남은 촬영 파일·임시 내보내기 파일 정리

### Known Issues

- Maven Central 공개 배포는 아직 하지 않음(로컬 배포만 확인)
- Apple 실리콘 Mac의 arm64 에뮬레이터에서 ML Kit(배경 제거·글자 인식)이 SIGILL로 앱을 종료시킴. 실기기는 정상
- 카탈로그는 프로세스 전체에 하나만 등록됨

## 0.4.0

### 추가

- 여러 클립: 클립 추가(`VideoEditorConfig.maxClipCount`), 재생 위치에서 나누기, 순서 변경, 삭제
- 가운데 재생 헤드 타임라인: 끌어 탐색, 두 손가락 확대, 텍스트·스티커·마스크·음악 구간 표시
- 화면 비율(`VideoTool.CANVAS`)과 맞추기·채우기
- 배경 음악: 추가·볼륨·반복·시작 위치·곡 시작 위치, 영상보다 길어지지 않음
- 구간 텍스트·스티커(`VideoTool.TEXT`, `VideoTool.STICKER`)
- 여러 원본·음악·텍스트를 포함한 세션 복원

### 변경

- `MediaType.AUDIO` 추가(새 enum 값)
- `VideoTool`에 `CANVAS`, `TEXT`, `STICKER` 추가, 속도 도구는 적용·취소 방식
- `VideoExportCoordinator.export`에 `audioSources` 인자 추가(기본값 있음)
- 텍스트·스티커 제스처 계산을 `framekit-ui`의 `OverlayGestures`로 이동

## 0.3.0

### 추가

- 영상 편집 화면 `framekit-ui-video`(`VideoEditorContract`): 미리보기·재생·썸네일 타임라인, 구간 자르기, 자르기·회전, 보정·필터(사진과 같은 색), 속도 0.25~4배, 음소거·볼륨, 구간 모자이크·블러
- 영상 엔진 `framekit-video`(Media3 1.11.1): MP4(H.264/AAC) 저장, 진행률·취소, HDR→SDR, 프레임 상한, 인코더 대체 경고
- 통합 모듈 `framekit`(`FrameKitContract`): 원본 종류에 맞는 편집기 자동 선택, 사진 또는 영상 고르기(`MediaKind.ANY`)
- 영상 편집 세션 복원
- 넓은 화면에서 도구를 격자로 보여 주고 패널 위쪽부터 채우는 배치

### 변경

- 자르기·회전·보정·필터·텍스트·스티커·가리기 패널과 문자열을 `framekit-ui`로 이동(동작 변화 없음)
- `ExportWarning`에 `ENCODER_FALLBACK_APPLIED`, `FRAME_RATE_REDUCED`, `HDR_CONVERTED_TO_SDR` 추가(새 enum 값)
- `SourceFingerprint`에 `durationUs`, `SessionRecord`에 `videoSnapshot` 추가(기본값 있음)

### Known Issues

- 영상 편집 화면은 폴더블 에뮬레이터에서만 수동 확인했고 실기기 확인 전
- 영상 선명도 미적용, 영상 마스크는 사각형·원만 지원
- 다중 클립·배경 음악·영상 텍스트/스티커는 v0.4

## 0.2.0

### 추가

- 보정 12종과 필터·템플릿(화사하게 등) 15종, 강도 조절. OpenGL ES 3.0 렌더러와 같은 수식의 CPU 대체 경로
- 텍스트(폰트·색·정렬·외곽선·배경·그림자), 표준 이모지 스티커, 그리기(펜·마커·형광펜·지우개)
- 모자이크·블러 가리기(브러시·사각형·원)
- 배경 제거(누끼): 선택 모듈 `framekit-segmentation`(ML Kit, 기기 안 처리), 편집기·headless 모두 지원
- WEBP 손실/무손실 저장, 메타데이터 ALL 정책
- `ImageProcessor`·`ExportHandle`로 UI 없는 편집·저장
- 큰 사진 방어: 250MP 상한, 자른 영역·띠 단위 디코딩
- 폴드·태블릿 레이아웃(화면 크기·폴드 자세)

### 변경

- `EditorErrorCode.SOURCE_TOO_LARGE` 추가(새 enum 값: `when` 분기 확인 필요)
- `ImageTool`에 `ADJUST`, `FILTER`, `TEXT`, `STICKER`, `DRAW`, `PRIVACY`, `CUTOUT` 추가

### Known Issues

- 캔버스 확대·이동 제스처 없음(1.0.0-alpha01에서 추가)
- 그리기 필압은 굵기에 반영하지 않음

## 0.1.0

첫 버전: Photo Picker → 이미지 표시 → 자르기·회전 → undo → JPEG/PNG 저장 → 호스트 결과 수신.

### 추가

- core: 이미지 프로젝트 모델, 검증, snapshot undo/redo와 gesture transaction, crop 행렬·유효 영역 계산
- android: Uri/파일 source 등록과 권한 오류 구분, 결과·오류 DTO, AppFile 출력과 전용 FileProvider
- image: EXIF 1..8 디코딩, 공통 RenderPlan과 Canvas renderer, JPEG/PNG export, SAFE EXIF
- ui: 다크/라이트 테마, 공통 컴포넌트, ko/en 문구
- ui-image: `ImageEditorContract`, 자르기·회전 도구, 저장 진행·취소·재시도
- 세션 복원: 프로세스 종료 후 마지막으로 적용한 편집 복원, 원본 지문 확인, 중단된 저장 안내, 7일 지난 세션 정리

### Known Issues

- 프로세스 종료 후 undo 기록과 미적용 도구 변경은 복원하지 않음(설계상 동작)
- pan/zoom 제스처 없음
- 출력 대상은 AppFile만 지원
