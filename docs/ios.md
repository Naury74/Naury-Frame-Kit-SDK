# iOS 연동 가이드

iOS 앱에서 사진·영상·움직이는 이미지·음성 편집기를 열고 결과를 받는 방법입니다. 기능과 화면, 결과 형식은 Android와 같고, iOS에서 쓸 수 없는 기능만 빠져 있습니다(맨 아래 [Android와 다른 점](#android와-다른-점)).

## 요구 사항

- iOS 15 이상, Xcode 16 이상. iPhone·iPad 모두 됩니다. 배경 제거(`cutout`)는 iOS 17 이상에서만 보이고, 그 아래에서는 도구가 숨겨집니다.
- iOS 15·16에서는 녹음 시트 등 작은 시트가 큰 시트로 열리고, 글자 입력란이 한 줄입니다(iOS 16 미만).
- Swift 6과 Swift 5 프로젝트 모두에서 쓸 수 있습니다.
- 앱 확장(공유 확장 등)에서는 쓸 수 없습니다. 앱 본체에서 여세요.
- 개인정보 매니페스트(`PrivacyInfo.xcprivacy`)가 들어 있습니다. 추적·데이터 수집은 없고, 파일 날짜(C617.1)와 남은 저장 공간(E174.1)을 읽습니다.
- SDK 안의 Kotlin 코드는 FrameKit 안에 숨겨져 있어, 앱의 다른 Kotlin Multiplatform 프레임워크와 이름이 겹치지 않습니다.

## 설치

Xcode에서 **File › Add Package Dependencies…**를 고르고 아래 주소를 넣은 뒤 `FrameKit` 라이브러리를 앱 타깃에 추가합니다.

```
https://github.com/Naury74/Naury-Frame-Kit-SDK
```

`Package.swift`로 추가한다면:

```swift
dependencies: [
    .package(url: "https://github.com/Naury74/Naury-Frame-Kit-SDK", exact: "1.0.0-alpha17"),
],
targets: [
    .target(name: "MyApp", dependencies: [.product(name: "FrameKit", package: "Naury-Frame-Kit-SDK")]),
]
```

SDK는 컴파일된 바이너리(`FrameKit.xcframework`)로만 배포합니다. 소스나 내부 모듈은 들어 있지 않고, 기기와 시뮬레이터(Apple 실리콘·Intel Mac)에서 모두 빌드됩니다.

### Info.plist

SDK에는 권한 사용 설명이 들어 있지 않습니다. 카메라나 마이크를 쓰는 기능이 있으면 앱 Info.plist에 아래 키를 추가하세요.

| 키 | 필요한 때 | 없으면 |
| --- | --- | --- |
| `NSCameraUsageDescription` | `.capture`로 사진을 찍거나 영상을 녹화할 때 | `.capture`가 `invalidConfiguration`으로 끝남 |
| `NSMicrophoneUsageDescription` | 영상 녹화(`.capture`), 음성 녹음, 영상·움직이는 이미지의 녹음 | 영상 녹화와 음성 `.capture`는 `invalidConfiguration`, 녹음 도구는 숨김 |
| `NSPhotoLibraryAddUsageDescription` | 결과를 사진 보관함에 저장할 때(`output: .photoLibrary()`) | 편집기가 열리지 않고 `invalidConfiguration`으로 끝남 |

사진·영상 고르기는 시스템 사진 선택기를 써서 사진 접근 권한(`NSPhotoLibraryUsageDescription`)이 필요 없습니다.

## 편집기 열기

| 요청 | SwiftUI | UIKit | 여는 편집기 |
| --- | --- | --- | --- |
| `FrameKitRequest` | `.frameKitEditor` | `FrameKitViewController` | 원본 종류에 맞는 편집기(사진·영상·움직이는 이미지·음성) |
| `ImageEditorRequest` | `.frameKitImageEditor` | `FrameKitImageEditorViewController` | 사진 편집기 |
| `VideoEditorRequest` | `.frameKitVideoEditor` | `FrameKitVideoEditorViewController` | 영상 편집기 |
| `MotionEditorRequest` | `.frameKitMotionEditor` | `FrameKitMotionEditorViewController` | 움직이는 이미지 편집기 |
| `AudioEditorRequest` | `.frameKitAudioEditor` | `FrameKitAudioEditorViewController` | 음성 편집기 |

모두 결과는 `FrameKitResult`이고 `success`의 `EditedMedia.mediaType`으로 종류를 구분합니다.

### SwiftUI

```swift
import FrameKit

struct ContentView: View {
    @State private var showEditor = false

    var body: some View {
        Button("편집") { showEditor = true }
            .frameKitEditor(isPresented: $showEditor, request: FrameKitRequest(input: .pickMultiple(maxItems: 10))) { result in
                switch result {
                case .success(let output, let outputs): show(outputs)   // output은 outputs의 첫 항목
                case .cancelled: break
                case .failure(let error): showError(error.code)
                }
            }
    }
}
```

- `isPresented`가 `true`가 되면 전체 화면으로 띄우고, 끝나면 `isPresented`를 `false`로 돌린 뒤 결과를 한 번 넘깁니다.
- 아래로 끌어 닫기는 막혀 있습니다. 닫기는 편집기의 닫기 단추로 합니다.
- 직접 띄우는 방식을 정하려면 `FrameKitEditor(request:onResult:)` 같은 뷰(`FrameKitImageEditor` 등)를 `fullScreenCover` 안에 넣습니다. 이때는 결과를 받은 뒤 앱이 화면을 닫습니다. 결과 전에 화면을 내리면 `cancelled`가 옵니다.

### UIKit

```swift
let editor = FrameKitViewController(request: FrameKitRequest(input: .pickMultiple(maxItems: 10))) { [weak self] result in
    // 편집기가 스스로 닫힌 뒤 한 번 불립니다.
    if case .success(_, let outputs) = result { self?.show(outputs) }
}
present(editor, animated: true)
```

- 화면에 떠 있는 뷰 컨트롤러에서 `present`합니다. 전체 화면(`fullScreen`)으로 뜨고 끌어 닫기는 막혀 있습니다.
- 편집기가 스스로 닫은 뒤 completion을 메인 스레드에서 한 번 부릅니다. 앱이 먼저 `dismiss`하면 `cancelled`가 옵니다.
- 상태 바 색은 편집기 테마를 따릅니다.

### SwiftUI와 UIKit 차이

| | SwiftUI | UIKit |
| --- | --- | --- |
| 띄우기 | `isPresented`를 `true`로 | `present(_:animated:)` |
| 닫기 | SDK가 `isPresented`를 `false`로 돌림 | SDK가 스스로 `dismiss` |
| 결과 시점 | 닫기 시작과 함께 | 닫힘이 끝난 뒤 |
| 결과 전에 앱이 닫으면 | `cancelled` | `cancelled` |

요청·설정·결과 타입은 같습니다.

### 호스트 몸짓으로 닫기

화면 가장자리를 밀어 닫기처럼 앱이 만든 몸짓을 편집기 닫기에 이으려면 `FrameKitEditorControl`을 만들어 넘깁니다. 모든 편집기와 진입점에서 쓸 수 있습니다.

| API | 내용 |
| --- | --- |
| `requestClose()` | 편집기의 닫기 단추와 같은 흐름으로 닫습니다. 닫히면 SDK가 화면을 내리고 결과를 한 번 넘깁니다. 앱은 `dismiss`하지 않습니다 |
| `canDismissInteractively` | 지금 몸짓으로 닫기를 시작해도 되면 `true`. `@Published`라 SwiftUI에서 바로 쓸 수 있습니다 |
| `canDismissInteractivelyPublisher` | 위 값의 바뀜. 구독하면 지금 값을 먼저 보냅니다 |

`requestClose()`가 하는 일:

- 바꾼 내용이 없으면 `cancelled`로 닫습니다. 있으면 버리기 확인을 띄우고, 버리면 `cancelled`입니다.
- 도구를 연 채로 적용하지 않은 내용도 바꾼 것으로 봅니다. 버리기 확인에서 버리면 적용하지 않고 닫고, 계속 편집하면 도구가 그대로 열려 있습니다.
- 녹음 중이면(녹음 화면·녹음 시트) 녹음을 멈추고 그 파일을 지운 뒤 이어서 닫습니다. 녹음한 조각은 더하지 않습니다.
- 사진 추가·음악 고르기·녹음·저장 형식 시트가 떠 있으면 시트를 닫고 이어서 닫습니다. 혼합 편집에서는 항목 편집기의 시트가 떠 있으면 아무것도 하지 않습니다.
- 원본 고르기 화면과 진입점의 고르기 시트에서는 `cancelled`로 닫습니다. 원본을 열지 못한 화면에서는 그 오류로 `failure`입니다(닫기 단추와 같음).
- 저장 중, 저장 실패 안내, 확인 대화상자가 떠 있을 때, 원본을 여는 중, 연결 전(화면이 처음 나타나기 전), 끝난 뒤에는 아무것도 하지 않습니다.

`canDismissInteractively`는 위에서 아무것도 하지 않는 경우와 SDK 시트가 떠 있을 때 `false`입니다. 녹음 중이거나 바꾼 내용이 있어도 `true`입니다. 결과는 닫기·저장이 겹쳐도 한 번만 옵니다.

UIKit:

```swift
let control = FrameKitEditorControl()
let editor = FrameKitImageEditorViewController(request: request, control: control) { result in
    // 편집기가 스스로 닫힌 뒤 한 번 불립니다.
}
// editor.control로도 읽을 수 있습니다.
let edge = UIScreenEdgePanGestureRecognizer(target: self, action: #selector(edgePan(_:)))
edge.edges = .left
editor.view.addGestureRecognizer(edge)
present(editor, animated: true)

@objc private func edgePan(_ gesture: UIScreenEdgePanGestureRecognizer) {
    guard gesture.state == .ended, gesture.translation(in: gesture.view).x > 80 else { return }
    if control.canDismissInteractively { control.requestClose() }
}
```

SwiftUI:

```swift
@StateObject private var control = FrameKitEditorControl()

Button("편집") { showEditor = true }
    .frameKitEditor(isPresented: $showEditor, request: request, control: control) { result in ... }

// fullScreenCover 안에 직접 넣을 때
FrameKitImageEditor(request: request, control: control) { result in ... }
    .overlay(alignment: .leading) {
        Color.clear.frame(width: 12).contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 20).onEnded { value in
                if value.translation.width > 80 { control.requestClose() }
            })
            .allowsHitTesting(control.canDismissInteractively)
    }
```

- 컨트롤 하나는 한 번에 편집기 하나에만 연결됩니다. 끝난 뒤 새 편집기에 다시 넘기면 그 편집기에 연결됩니다.
- 몸짓 영역이 편집기 왼쪽 위 닫기 단추를 가리지 않게 좁게 둡니다.

## 입력

| `EditorInput` | 사용 | 권한 |
| --- | --- | --- |
| `.file(URL)` | 앱이 읽을 수 있는 파일 하나. 보안 범위 URL이면 SDK가 접근을 열고 닫음 | 없음 |
| `.files([URL])` | 파일 여러 개. 순서가 편집·저장 순서 | 없음 |
| `.data(Data)` | 이미지 데이터. 사진·움직이는 이미지 편집기만 | 없음 |
| `.pick` | 시스템 사진 선택기로 하나. 음성은 파일 앱 | 없음 |
| `.pickMultiple(maxItems:)` | 여러 개(1~100). 고른 순서가 편집·저장 순서 | 없음 |
| `.capture` | 카메라로 찍거나 녹화한 뒤 편집. 음성은 SDK 녹음 화면 | [Info.plist](#infoplist) |

`FrameKitRequest`에서 `.pick`·`.pickMultiple`·`.capture`로 고를 종류는 `mediaKind`로 정합니다: `.image`, `.video`, `.any`(사진과 영상, 기본), `.audio`. `.capture`에는 `.any`를 쓸 수 없습니다.

### 진입점 조합

| 하고 싶은 일 | request |
| --- | --- |
| 사진 한 장 편집 | `FrameKitRequest(input: .file(url))` |
| 영상 한 개 편집 | `FrameKitRequest(input: .file(videoURL))` — 형식을 보고 영상 편집기가 열림 |
| 사진 여러 장을 한 번에 편집 | `FrameKitRequest(input: .files(urls))` |
| 영상 여러 개를 이어 붙여 편집 | `FrameKitRequest(input: .files(videoURLs))` |
| 사진·영상을 섞어 각각 편집 | `FrameKitRequest(input: .files(mixedURLs))` — 혼합 편집 화면 |
| 사용자가 사진이나 영상을 직접 고름 | `FrameKitRequest(input: .pickMultiple(maxItems: 10))` |
| 사진만 최대 10장 고르게 함 | `FrameKitRequest(input: .pickMultiple(maxItems: 10), mediaKind: .image)` |
| 방금 찍은 사진 편집 | `FrameKitRequest(input: .capture, mediaKind: .image)` |
| 방금 녹화한 영상 편집 | `FrameKitRequest(input: .capture, mediaKind: .video)` |
| 여러 장을 PDF 한 개로 | 위 입력 + `imageExport: ImageExportConfig(format: .pdf)` |
| 새로 녹음하고 편집 | `FrameKitRequest(input: .capture, mediaKind: .audio)` |
| 녹음만 하고 바로 받기 | 위 입력 + `audio: AudioEditorConfig(editAfterRecording: false)` |
| 소리 파일을 고르게 해서 편집 | `FrameKitRequest(input: .pickMultiple(maxItems: 5), mediaKind: .audio)` |

- 여러 개를 넘기면 사진 편집기는 아래쪽 목록에서 한 장씩 골라 편집하고, 영상 편집기는 고른 순서대로 클립을 이어 붙입니다.
- 편집기 상한은 `ImageEditorConfig.maxImageCount`(기본 20, 최대 100), `VideoEditorConfig.maxClipCount`(기본 10, 최대 20), `MotionEditorConfig.maxImageCount`(기본 20, 최대 50), `AudioEditorConfig.maxSourceCount`(기본 10, 최대 20)입니다. `.files`가 상한보다 많으면 앞에서부터 상한까지만 열고 화면에 알림을 보이며, `.pickMultiple`의 `maxItems`도 상한으로 줄어듭니다. 혼합 편집도 20개를 넘으면 같게 알립니다.
- 고른 파일 가운데 일부를 열 수 없으면 나머지만 열고 알림을 보입니다. 모두 열 수 없으면 오류 화면을 보이고, 닫으면 그 오류(`failure`)로 끝납니다.
- 혼합 편집에서 열지 못한 항목은 그 항목의 닫기로 목록에서 뺄 수 있습니다. 그대로 저장하면 그 항목을 고르고 다시 시도할 수 없는 오류(`recoverable == false`)를 보입니다.
- 사진과 영상을 섞어 넘기거나 고르면 `mixedSelection`을 따릅니다.
  - `.edit`(기본): 혼합 편집 화면을 엽니다. 아래 줄에서 항목을 누르면 그 종류의 편집 화면으로 바뀌고, 항목마다 편집 내용을 따로 기억하며, 저장은 한 번에 해서 고른 순서대로 `outputs`를 돌려줍니다. 최대 20개입니다. 영상 항목에서는 일반 영상 편집기처럼 나누고, 순서를 바꾸고, 클립을 더할 수 있으며, 항목마다 결과 하나로 저장합니다.
  - `.reject`: `chooser`가 `.auto`면 `unsupportedOperation`으로 끝나고, `.ask`면 원본 보내기만 보입니다.
  - 소리는 다른 종류와 섞을 수 없습니다(`unsupportedOperation`, 고르기 시트에서는 원본 보내기만).
- 원격 URL은 받지 않습니다. 내려받기를 마친 파일 URL을 넘기세요.

### 카메라

`.capture`는 시스템 카메라 화면을 띄웁니다. SDK가 카메라를 직접 다루지 않으므로 별도 카메라 라이브러리가 필요 없습니다.

- 찍은 파일은 SDK 임시 폴더에 두고 편집이 끝나면 지웁니다.
- 카메라 권한을 아직 묻지 않았으면 촬영 화면 전에 묻습니다.
- 카메라가 없는 기기(시뮬레이터 등)는 `cameraUnavailable`, 사용자가 카메라 권한을 거부했으면 `permissionDenied`(`suggestedAction == .openSettings`), 촬영을 취소하면 `cancelled`입니다.
- 소리 녹음(`mediaKind: .audio`)에서 마이크 권한을 거부했으면 `permissionDenied`(`.openSettings`)로 끝납니다.

## 자동으로 열기와 고르기 시트

`FrameKitRequest`는 원본을 받은 뒤 편집기를 여는 방식을 `chooser`로 고릅니다.

| 값 | 동작 |
| --- | --- |
| `.auto`(기본) | 원본 종류를 보고 바로 엽니다. 사진→사진 편집, 영상→영상 편집, 움직이는 GIF·WebP·PNG 한 장→움직이는 이미지 편집, 소리→음성 편집, 섞인 사진·영상→혼합 편집 |
| `.ask` | 원본 미리보기와 함께 "어떻게 할까요?" 시트를 띄워 사용자가 고릅니다 |

```swift
// 사진·영상을 고르게 하고, 고른 뒤 무엇을 할지 묻기
FrameKitRequest(input: .pickMultiple(maxItems: 10), chooser: .ask)

// 앱 앨범에서 이미 고른 파일을 넘기고 무엇을 할지 묻기
FrameKitRequest(input: .files(urls), chooser: .ask)

// 고를 수 있는 할 일 제한(사진 편집과 그대로 보내기만)
FrameKitRequest(input: .files(urls), chooser: .ask, chooserActions: [.editPhoto, .sendOriginal])
```

원본에 맞는 할 일만 보입니다.

| 원본 | 선택지 |
| --- | --- |
| 사진 한 장·여러 장 | 사진 편집(여러 장이면 한 장씩) · PDF로 묶기 · 움직이는 이미지 만들기 · 편집 없이 보내기 |
| 움직이는 GIF·WebP·PNG 하나 | 움직이는 이미지 편집 · 첫 장면만 사진으로 편집 · 편집 없이 보내기 |
| 영상 | 영상 편집 · 편집 없이 보내기 |
| 소리 파일 | 소리 편집 · 편집 없이 보내기 |
| 사진과 영상이 섞임 | 하나씩 편집 · 편집 없이 보내기 |
| 소리가 다른 종류와 섞임 | 편집 없이 보내기 |

- 선택지가 하나만 남으면 묻지 않고 바로 실행합니다.
- 시트를 닫으면 `cancelled`입니다. `.capture`는 시트 없이 바로 엽니다.
- **편집 없이 보내기**는 원본을 결과 폴더로 복사해 `isOriginal == true`로 돌려줍니다.
- 움직이는 GIF 한 장도 사진 편집기로 열려면 `openAnimatedInMotionEditor: false`를 씁니다.

## 설정

`FrameKitRequest`의 `image`·`imageExport`·`video`·`videoExport`·`motion`·`motionExport`·`audio`·`audioExport`·`ui`·`catalog`는 각 편집기 설정 그대로 쓰입니다.

```swift
FrameKitRequest(
    input: .pickMultiple(maxItems: 10),
    image: ImageEditorConfig(enabledTools: [.crop, .rotate, .adjust, .filter, .text], maxImageCount: 20),
    imageExport: ImageExportConfig(format: .jpeg, quality: 92, maxWidth: 2048, metadataPolicy: .safe),
    video: VideoEditorConfig(maxTimelineDuration: 60, maxClipCount: 5),
    videoExport: VideoExportConfig(maxShortSide: 720),
    ui: EditorUIConfig(themeMode: .system, primaryARGB: 0xFF1E_6BFF, cornerRadius: 22, localeIdentifier: "ko")
)
```

- `enabledTools`의 순서가 도구 줄의 순서입니다. 사진 도구: `crop`, `rotate`, `cutout`(배경 제거), `adjust`, `filter`, `canvas`(틀), `text`, `sticker`, `draw`, `privacy`(가리기), `watermark`. 기본값 `ImageTool.defaults`는 모두입니다.
- `adjust`의 '자동'은 사진 밝기 분포로 노출·대비·밝은 영역·어두운 영역·채도·색온도·색조를 정해 실행 취소 한 단계로 넣습니다. 슬라이더로 이어서 고칠 수 있고, 이미 고르게 찍힌 사진은 거의 바뀌지 않습니다. Android와 같은 계산(core)을 씁니다. 사진 편집기에만 있습니다.
- `canvas`(틀)는 사진을 자르지 않고 원본·1:1·4:5·9:16·16:9 비율의 바탕 안에 맞춰 넣고, 둘레를 색이나 흐린 사진으로 채웁니다. 여백은 바탕 짧은 변 대비 0~30%입니다. 저장 크기는 바탕 크기(사진을 줄이지 않는 크기를 `imageExport` 한도 안으로)이고, PDF 쪽도 바탕 비율입니다. 텍스트·스티커·그리기·가리기는 사진 영역 기준, 워터마크는 바탕 전체 기준입니다. 적용할 때까지가 실행 취소 한 단계입니다.
- `initialTool`: 사진을 연 뒤 바로 열 도구(예: 프로필 사진은 `.crop`). `enabledTools`에 있어야 하고 잠긴 워터마크는 안 됩니다. 이 기기에서 쓸 수 없는 `cutout`이면 열지 않습니다. 여러 장이면 첫 사진에서 한 번만 엽니다.
- `enabledTools`를 비우면 도구 없이 보고 저장만 하는 화면이 됩니다.
- `allowUndo`·`allowRedo`로 실행 취소·다시 실행 버튼을 숨길 수 있습니다(`allowRedo`만 켤 수는 없음).
- 범위를 벗어난 설정은 `request.validate()`로 미리 확인할 수 있습니다. 그대로 열면 편집기가 `invalidConfiguration`으로 끝납니다.

### 자르기 제약

`ImageEditorConfig.crop: CropConfig`. 영상 편집기는 `VideoEditorConfig.crop`으로 같은 제약을 씁니다([영상 자르기 제약](#영상-자르기-제약)).

| `CropConfig` | 기본값 | 내용 |
| --- | --- | --- |
| `aspects` | `CropAspect.presets` | 칩에 보일 비율(`.free`, `.original`, `.fixed(w, h)`), 1~16개, 중복 불가, `.fixed`는 1~9999. 하나뿐이면 칩 줄을 숨김. `.free`가 있을 때만 '직접 입력'이 보임 |
| `circleGuide` | `false` | 자르기 틀 안에 원 안내선. 결과는 사각형 그대로이고 원으로 오리는 것은 앱 몫. `true`면 `aspects`가 1:1 하나여야 함 |
| `minWidthPx`·`minHeightPx` | 0 | 자르기 영역 최소 크기(원본 px), 0~16384. 손잡이와 수평 맞추기가 이 크기에서 멈춤 |

- `aspects`에 `.free`가 없으면 결과는 늘 목록의 비율입니다. 사진을 열 때 첫 비율의 가장 큰 가운데 자르기로 시작하고(원본 비율이 목록에 있으면 그대로), 자르기 도구를 열지 않고 저장해도 같습니다. 회전 도구로 90° 돌려도 비율을 유지합니다.
- 원본(또는 첫 비율의 가장 큰 자르기)이 최소 크기를 채우지 못하면 편집기는 오류 화면을 보이고 `sourceTooSmall`(`.chooseAnotherSource`)로 끝납니다. 사진 추가로 넣은 사진이면 그 사진만 넣지 않고 알립니다.
- `imageExport`의 `maxWidth`·`maxHeight`·`maxOutputPixels`가 최소 크기보다 작으면 `invalidConfiguration`입니다.

```swift
// 1:1 프로필 사진, 자르기부터, 최소 400×400 px
ImageEditorConfig(
    enabledTools: [.crop, .rotate, .adjust, .filter],
    initialTool: .crop,
    crop: CropConfig(aspects: [.fixed(1, 1)], circleGuide: true, minWidthPx: 400, minHeightPx: 400)
)
```

### 도구 한도

`ImageEditorConfig.toolOptions: ToolOptions`. `nil`이면 SDK 기본 동작입니다.

| `ToolOptions` | 기본값 | 내용 |
| --- | --- | --- |
| `maxTextLength` | 없음 | 텍스트 하나의 최대 글자 수, 1~2000. 넘게 입력하면 잘림 |
| `maxOverlayCount` | 없음 | 사진 한 장의 텍스트·스티커·도형 수 합, 1~200. 다 차면 추가·복제하지 않고 알림. 그리기 획·가리기는 세지 않음 |
| `colorSwatches` | 없음 | 텍스트·그리기 색 견본(0xAARRGGBB, 알파 무시), 1~24개, 중복 불가. 새 텍스트와 펜은 첫 색으로 시작 |

### 사진 저장

| `ImageExportConfig` | 기본값 | 내용 |
| --- | --- | --- |
| `format` | `.jpeg` | `.jpeg`, `.png`, `.heic`, `.pdf` |
| `quality` | 92 | 0~100. PNG는 무시 |
| `maxWidth`·`maxHeight` | 없음 | 결과 크기 상한(px). 원본보다 키우지 않음. 틀이 있으면 바탕 크기에 적용 |
| `maxOutputPixels` | 16 000 000 | 결과 픽셀 수 상한 |
| `metadataPolicy` | `.safe` | `.safe`는 촬영 시각·카메라 설정만, `.none`은 아무것도, `.all`은 위치 정보까지 옮김. 방향은 항상 '정상'으로 저장 |
| `jpegBackgroundARGB` | 검정 | JPEG에서 투명 영역(배경 제거 등)을 채울 색 |
| `pdf` | `PdfOptions()` | 아래 PDF |

PDF는 `PdfOptions`로 정합니다.

| `PdfOptions` | 기본값 | 내용 |
| --- | --- | --- |
| `pageSize` | `.a4` | `.fitImage`(사진 크기), `.a4`, `.a5`, `.letter`, `.legal` |
| `orientation` | `.auto` | `.auto`는 사진이 가로로 길면 가로 쪽 |
| `marginMm` | 10 | 네 변 여백(0~50mm) |
| `dpi` | 200 | 쪽 이미지 해상도(72~600) |
| `combinePages` | `true` | `false`면 장마다 PDF 하나 |
| `recognizeText` | `true` | 기기 안 Vision으로 글자를 인식해 보이지 않는 글자 레이어를 넣음(검색·복사 가능). 한국어·영어·일본어·중국어 |

### 테마와 모양

| `EditorUIConfig` | 기본값 | 내용 |
| --- | --- | --- |
| `themeMode` | `.dark` | `.dark`, `.light`, `.system` |
| `primaryARGB` | 보라 | 강조색(버튼·선택 표시). 위에 올라가는 글자색은 명암비를 보고 자동으로 고름 |
| `cornerRadius` | 14 | 버튼·패널 모서리(0~32pt) |
| `palette` | 없음 | 배경·표면·버튼·글자·흐린 글자·캔버스·강조색 위 글자 7가지 색. 비운 항목은 테마 기본값 |
| `uiFontId` | 없음 | `catalog.fonts`의 글꼴 id. 편집기 글자에 씀 |
| `enableHaptics` | `true` | 진동 피드백 |
| `showExportProgress` | `true` | `false`면 저장 단계 이름과 진행률을 숨김 |
| `localeIdentifier` | 없음 | 아래 [언어](#언어) |

- `.dark`·`.light`는 기기 설정과 상관없이 그 테마로 엽니다.
- `.system`은 편집기를 띄운 화면의 밝기 설정을 따릅니다. 앱이 `overrideUserInterfaceStyle`로 밝기를 고정했으면 그 값을, 아니면 기기 설정을 따르고, 편집 중 설정을 바꾸면 바로 바뀝니다.
- 상태 바 글자색도 테마에 맞춥니다.
- iOS 26 이상에서는 버튼·상단 바 바탕에 시스템 Liquid Glass를 쓰고, 그 아래 버전에서는 같은 자리에 흐림 재질을 씁니다. 강조색 버튼은 `primaryARGB`를 유리 색조로 씁니다.
- `EditorPalette().contrastWarnings(themeMode:primaryARGB:)`로 명암비가 낮은 색 조합을 미리 확인할 수 있습니다.
- 글자 크기는 시스템 글자 크기 설정을 따르고, 조작부가 가려지지 않도록 접근성 1단계 크기까지만 커집니다.

## 앱 전용 필터, 스티커, 글꼴, 글자 스타일

```swift
FrameKitRequest(
    input: .pickMultiple(maxItems: 10),
    catalog: EditorCatalog(
        filters: [CustomFilter(id: "brand.warm", label: "Warm", temperature: 0.4)],
        stickers: [CustomSticker(id: "logo", label: "Logo", file: Bundle.main.url(forResource: "logo", withExtension: "png")!)],
        fonts: [CustomFont(id: "brand", label: "Brand", file: Bundle.main.url(forResource: "Brand", withExtension: "ttf")!)],
        textStyles: [CustomTextStyle(id: "brand.badge", label: "Badge", fontId: "brand", color: 0xFFFF_FFFF,
                                     background: .init(color: 0xFF63_5BFF, paddingRatio: 0.012, cornerRatio: 0.02))]
    )
)
```

- 스티커는 PNG·HEIC·JPEG(긴 변 512px로 읽음), 글꼴은 TTF·OTF입니다. 글꼴은 이 앱 안에서만 등록합니다.
- 편집 결과에는 id만 남으므로 앱 버전이 바뀌어도 id를 유지하세요.
- `showDefaultFilters`·`showDefaultStickers`·`showDefaultFonts`·`showDefaultTextStyles`를 `false`로 하면 기본 목록을 숨깁니다. 기본 글꼴만 숨기면 기본 글자 스타일의 글꼴은 '기본'으로 바뀝니다.
- 글자 스타일(`CustomTextStyle`, 최대 50개)은 텍스트 도구 위쪽 스타일 줄의 기본 프리셋 뒤에 붙습니다. 누르면 글꼴·색·정렬·자간·외곽선·그림자·배경이 한 번에 적용되고 글자 크기·줄바꿈 너비·행간은 그대로입니다. 그 뒤로 평소처럼 고칠 수 있고, 텍스트 도구를 적용할 때까지가 실행 취소 한 단계입니다. 사진·영상·움직이는 이미지 편집기에 같이 나옵니다.
- `fontId`는 기본 글꼴이나 같은 목록의 `fonts` id, 꾸밈 크기(캔버스 높이 대비)는 0~0.05, 자간은 -0.1~0.5em입니다. id는 기본 프리셋(`classic`·`outline`·`label`·`caption`·`highlight`·`neon`·`elegant`·`mono`)과 겹치면 안 됩니다. 어기면 `invalidConfiguration`입니다.

### 사진·로고 스티커

사진·영상·움직이는 이미지 편집기의 스티커 패널 맨 앞 '사진 추가'로 기기의 사진이나 로고를 스티커로 넣습니다. 시스템 사진 선택기를 쓰므로 사진 보관함 권한과 `NSPhotoLibraryUsageDescription`이 필요 없습니다.

- 고른 그림은 방향을 적용하고 긴 변 1280px 이하로 줄여, 투명한 부분이 있으면 PNG, 없으면 JPEG로 앱 임시 폴더에 둡니다. 이어 편집 세션에도 함께 남아 앱을 다시 열어도 되살아납니다.
- 다른 스티커처럼 옮기고 크기·회전을 바꾸며, 영상·움직이는 이미지에서는 다른 스티커와 같은 시간 범위를 씁니다. 넣기 한 번이 실행 취소 한 단계입니다.
- 사진 편집기에서 배경을 지운 뒤 '스티커로 쓰기'를 누르면 피사체만 잘라 스티커 목록 맨 앞에 넣고 스티커 도구를 엽니다. 여러 장 편집이면 다른 장으로 옮겨 붙일 수 있습니다(배경 제거가 되는 iOS 17 이상).
- 세션 사본은 결과를 보내거나 취소하면 지워지고, 임시 폴더의 그림은 다음 실행 때 24시간이 지난 것부터 지웁니다.

## 결과

`FrameKitResult`는 한 번의 실행에 정확히 한 번 전달됩니다.

| 결과 | 언제 |
| --- | --- |
| `.success(output:outputs:)` | 저장이 끝났을 때. `outputs`는 만들어진 모든 결과(여러 장을 사진마다 저장하면 여러 개), `output`은 첫 번째 결과 |
| `.cancelled` | 선택기를 닫았거나, 변경 없이 닫았거나, 변경을 버리고 닫았을 때 |
| `.failure(EditorError)` | 잘못된 request, 열 수 없는 원본 등 편집을 시작할 수 없을 때 |

저장 중 취소는 편집 화면으로 돌아갈 뿐 `cancelled`를 보내지 않습니다. 저장 실패도 편집 화면에서 다시 시도할 수 있으므로 바로 `failure`를 보내지 않습니다.

`EditedMedia`:

| 필드 | 설명 |
| --- | --- |
| `url` | 앱 `Application Support/FrameKit/Exports` 안 파일 URL(`output: .directory`면 그 폴더 안) |
| `mediaType` | `.image`, `.video`, `.document`(PDF), `.animatedImage`(GIF), `.audio` |
| `width`, `height` | 실제 인코딩된 픽셀 크기. 소리는 0 |
| `durationMs` | 영상·움직이는 이미지·소리 길이. 사진·PDF는 `nil` |
| `mimeType` | `image/jpeg`, `image/png`, `image/heic`, `image/gif`, `application/pdf`, `video/mp4`, `audio/mp4` |
| `pageCount` | PDF의 쪽 수. 그 밖에는 `nil` |
| `recognizedText` | PDF 글자 레이어의 글자 |
| `fileSize` | 바이트 |
| `warnings` | `colorSpaceConvertedToSRGB`, `hdrGainMapDropped`, `hdrConvertedToSDR`, `frameRateReduced`, `codecFallback`, `qualityReducedForSize`, `textRecognitionSkipped` |
| `isOriginal` | 편집 없이 보낸 원본이면 `true` |
| `photoAssetIdentifier` | 사진 보관함에 저장했으면 그 항목의 `PHAsset.localIdentifier`. 그 밖에는 `nil` |
| `project` | 다시 편집용 내용([다시 편집](#다시-편집)). 첫 결과에만 담기고 만들 수 없으면 `nil`. `result.project`로도 읽을 수 있음 |

### 오류 처리

`EditorError`는 `code`, `recoverable`, `suggestedAction`, `diagnosticId`를 가집니다. 화면 문구는 들어 있지 않으므로 앱이 코드별 문구를 정합니다. `diagnosticId`는 SDK 로그(하위 시스템 `com.naurylab.framekit`)에 같이 남고, 파일 이름이나 경로는 기록하지 않습니다.

| 코드 | 대표 원인 | 권장 행동 |
| --- | --- | --- |
| `invalidConfiguration` | request 값이 범위를 벗어남, Info.plist 설명 없음 | 개발자 수정 |
| `invalidSource` | 형식·종류가 편집기와 맞지 않음 | 다른 파일 선택 |
| `permissionDenied` | 카메라·마이크 권한 없음(`suggestedAction == .openSettings`), 파일을 읽을 권한 없음(`.chooseAnotherSource`) | 설정에서 허용 또는 다시 선택 |
| `sourceUnavailable` | 지워짐·옮겨짐 | 다시 선택 |
| `sourceTooLarge` | 2억 5천만 픽셀 초과, 100MB 넘는 움직이는 이미지 | 다른 파일 선택 |
| `unsupportedFormat` | iOS가 읽지 못하는 형식(OGG·Opus 등) | 다른 파일 선택 |
| `decodeFailed` | 손상되었거나 빈 파일. 같은 파일로 다시 해도 안 되므로 `recoverable == false` | 다른 파일 선택 |
| `unsupportedOperation` | 사진·영상을 섞고 `.reject`, 소리를 다른 종류와 섞음 | 입력 수정 |
| `cameraUnavailable` | 카메라가 없음 | 사진 선택으로 대체 |
| `sourceTooSmall` | 사진·영상이 `CropConfig`의 최소 자르기 크기(비율 제약 포함)보다 작음 | 더 큰 사진·영상 선택 |

저장 단계 오류(`insufficientMemory`, `insufficientStorage`, `encodeFailed`, `outputWriteFailed`)는 편집 화면의 다시 시도 창으로 처리됩니다. 저장 공간이 모자라면 `insufficientStorage`, 앱이 오래 뒤로 가 있거나 미디어 서비스가 끊겨 멈추면 `outputWriteFailed`(다시 시도)입니다. `resultUnavailable`은 Android와 코드를 맞추려고 둔 값이며 iOS에서는 나오지 않습니다. 여러 장을 저장하다 한 장이라도 실패하면 그 호출에서 만든 파일을 모두 지우므로 일부만 남지 않습니다.

## 결과 파일 관리

- 결과 파일은 앱 소유이며 SDK가 지우지 않습니다.
- 필요 없어진 결과는 `FrameKitOutputs.delete(url)`로 지웁니다. FrameKit이 만든 파일이 아니면 `false`를 돌려주고 아무것도 지우지 않습니다.

### 저장 위치

모든 편집기 요청(`ImageEditorRequest`·`VideoEditorRequest`·`MotionEditorRequest`·`AudioEditorRequest`·`FrameKitRequest`)의 `output`으로 정합니다.

| 값 | 결과 |
| --- | --- |
| `.appFile` (기본) | 앱 `Application Support/FrameKit/Exports` |
| `.photoLibrary(fileNamePattern:)` | 사진 보관함에 더함(추가 전용 권한). `url`은 결과 폴더의 파일 그대로이고 `photoAssetIdentifier`에 보관함 항목이 담김 |
| `.directory(URL, fileNamePattern:)` | 앱이 정한 폴더로 옮김. 폴더가 없으면 만들고, 보안 범위 URL이면 옮기는 동안 접근을 엶. `url`은 그 폴더 안 파일 |

```swift
ImageEditorRequest(input: .pick, output: .photoLibrary(fileNamePattern: "Trip_{date}_{time}"))
VideoEditorRequest(input: .pick, output: .directory(documentsURL.appendingPathComponent("Clips"), fileNamePattern: "clip"))
```

- `fileNamePattern`은 확장자를 뺀 이름입니다. `{date}`는 `yyyyMMdd`, `{time}`은 `HHmmss`로 바뀌고 확장자는 SDK가 붙입니다. 기본값은 `FrameKit_{date}_{time}`입니다. 비었거나 100자를 넘거나 `/ \ : * ? " < > |`·제어 문자가 있으면 `invalidConfiguration`입니다.
- 폴더에 같은 이름이 있거나 한 번에 여러 개를 저장하면 `_1`, `_2`를 붙입니다.
- 사진 보관함 권한은 저장할 때 처음 묻습니다. 거부되면 저장이 `permissionDenied`(`suggestedAction == .openSettings`)로 실패하고 편집 화면에 남으므로, 설정에서 허용한 뒤 다시 저장할 수 있습니다. 보관함 앨범은 고를 수 없습니다(앨범은 전체 접근 권한이 필요).
- 사진 보관함은 PDF·소리를 받지 않습니다. 사진 편집기의 PDF 저장, 음성 편집기에 `.photoLibrary`를 주면 `invalidConfiguration`입니다. `FrameKitRequest`에서는 PDF·소리 결과만 `.appFile`에 둡니다.
- `.photoLibrary`로 저장한 뒤 결과 폴더의 파일이 필요 없으면 `FrameKitOutputs.delete(url)`로 지웁니다. `.directory`로 옮긴 파일은 `FrameKitOutputs.delete`가 지우지 않습니다.
- 편집 없이 보낸 원본(`isOriginal`)은 옮기지 않습니다.

## 다시 편집

사진 편집기(한 장·여러 장)와 영상 편집기는 저장한 편집 내용(`EditedProject`)을 결과와 함께 돌려줍니다. 앱이 `project.value`(문자열)와 원본 파일을 보관했다가 넘기면 같은 편집으로 다시 엽니다.

```swift
// 저장
if let project = result.project { store.save(project.value, sources: urls) }

// 다시 열기: 처음과 같은 원본을 같은 순서로
let project = try EditedProject(value: store.value)
ImageEditorRequest(input: .files(urls), project: project)
```

- `input`은 `.file`·`.files`이고 원본 수는 `project.sourceCount`와 같아야 합니다. 다르면 `invalidConfiguration`입니다. `FrameKitRequest`에 넘기면 고르기 시트 없이 그 편집기를 엽니다(`project.mediaType`이 `.image` 또는 `.video`).
- 원본 파일이 없으면 `sourceUnavailable`, 크기(바이트·픽셀)나 영상 길이가 다른 파일이면 `invalidSource`로 편집기가 실패 화면을 보입니다. 지금 자르기 제약에 맞지 않는 편집은 `invalidProject`입니다.
- 여러 장에서 지운 사진은 다시 열지 않고, 바꾼 순서도 그대로 엽니다.
- 만들지 않는 경우: 입력이 `.pick`·`.pickMultiple`·`.capture`·`.data`일 때, 편집기 안에서 사진·영상·음악·녹음을 더했을 때. PDF로 저장해도 사진 편집 내용은 만듭니다.
- 배경 제거 결과는 담지 않습니다. 다시 열면 배경 제거 전 모습이니 다시 적용합니다.
- 값의 형식은 정하지 않았습니다(Android 값과도 다름). 판이 올라가도 이전 값을 읽고, 이 판이 모르는 항목은 무시합니다. 이 판이 읽을 수 없는 새 형식이면 `EditedProject(value:)`가 `invalidProject`를 던집니다.
- 앱이 종료돼 남은 세션이 있으면 같은 입력으로 열 때 세션을 먼저 이어 엽니다.

## 이벤트

분석 도구에 넘길 편집기 이벤트를 앱 전체에서 한 곳으로 받습니다. 앱 시작 때 한 번 정합니다.

```swift
FrameKitEvents.handler = { event in
    Analytics.log("framekit_\(event.kind.rawValue)", ["editor": event.editor.rawValue, "tool": event.toolId ?? ""])
}
```

| `kind` | 언제 | 함께 오는 값 |
| --- | --- | --- |
| `editorOpened` | 원본을 열어 편집할 수 있게 됨(편집기마다 한 번) | |
| `toolOpened`·`toolApplied` | 도구를 열었을 때, 적용해 닫았을 때 | `toolId`(도구 값의 `rawValue`, 예: `crop`) |
| `exportStarted` | 저장 시작 | |
| `exportFinished` | 저장 성공(저장 위치로 옮긴 뒤) | `durationMs`, `outputCount` |
| `exportFailed` | 저장 실패(편집 화면에 남음) | `errorCode`, `durationMs` |
| `exportCancelled` | 사용자가 저장을 취소함 | `durationMs` |
| `editorCancelled`·`editsDiscarded` | 바꾼 것 없이 닫음, 편집을 버리고 닫음 | |

- 모든 이벤트에 `editor`(`.image`·`.video`·`.motion`·`.audio`)와 `sessionId`(편집기를 열 때마다 새로 만드는 임의 값)가 있습니다. 글자·파일 이름·경로 같은 사용자 내용은 담지 않습니다.
- 주 스레드에서 순서대로 부릅니다. 오래 걸리는 일은 다른 큐로 넘기세요.
- 음성 편집기는 도구 이벤트를 보내지 않습니다(녹음·나누기 등은 패널이 아니라 바로 실행됨). 혼합 편집에서는 항목마다 그 편집기의 이벤트가 따로 옵니다.

### 다른 앱에 공유

```swift
// SwiftUI
ShareLink(item: media.url)

// UIKit
present(UIActivityViewController(activityItems: [media.url], applicationActivities: nil), animated: true)
```

## 언어

편집기 문구는 13개 언어를 제공합니다: 한국어·영어·일본어·중국어(간체·번체)·베트남어·태국어·인도네시아어·러시아어·스페인어·포르투갈어(브라질)·프랑스어·독일어. 그 밖의 언어는 영어로 보입니다.

`EditorUIConfig.localeIdentifier`가 `nil`이면 앱 언어를, 언어 코드(`"ko"`, `"en"`, `"ja"`, `"zh-Hans"`, `"zh-Hant"`, `"vi"`, `"th"`, `"id"`, `"ru"`, `"es"`, `"pt-BR"`, `"fr"`, `"de"`)면 그 언어를 씁니다. 앱의 언어 설정은 바뀌지 않습니다.

## 화면 크기와 앱 상태

- 편집기는 전체 화면으로 열리고 safe area를 따릅니다. 노치, Dynamic Island, 상태 바가 옆에 있는 기기(iPhone Duo 등), 가로 화면, iPad 분할 화면에서도 조작부가 가려지지 않고, 크기가 바뀌어도 편집 상태가 그대로 유지됩니다.
- 앱이 백그라운드에 있다 돌아와도 편집 상태와 실행 취소 기록이 그대로입니다.
- 편집 중 앱이 종료된 뒤 같은 편집기를 같은 입력으로 다시 열면 마지막으로 **적용한** 편집을 복원하고 "이전 편집을 복원했습니다" 안내를 띄웁니다.
  - 실행 취소 기록과 열려 있던 도구의 적용하지 않은 변경은 복원하지 않습니다. 원래 원본과 비교한 변경 여부는 유지되므로 닫을 때 확인을 묻습니다.
  - 입력이 같다는 것은 `.file`·`.files`는 같은 경로, `.data`는 같은 데이터, `.pick`·`.pickMultiple`·`.capture`는 같은 종류라는 뜻입니다. 고르거나 찍은 원본은 SDK가 보관하므로 선택기·카메라를 다시 열지 않습니다.
  - `.file`·`.files`는 파일 크기·수정 시각을, `.data`는 내용을 대조해 바뀌었으면 복원하지 않고 처음부터 엽니다.
  - 진입점(`FrameKitViewController`·`FrameKitEditor`)은 고른 편집기를 바로 엽니다. 사진과 영상을 함께 편집한 경우는 복원하지 않습니다.
  - 저장 중에 종료됐다면 결과 파일은 만들어지지 않으므로 다시 저장합니다.
- 편집 값과 원본 사본은 Application Support/FrameKit/Sessions에 둡니다. 편집기가 결과(성공·취소·실패)를 보내면 바로 지우고, 중단된 세션은 7일이 지나면 다음 편집기 실행 때 지웁니다.
- 저장하는 동안 화면이 꺼지지 않게 하고, 끝나면 앱이 정해 둔 값으로 돌립니다.
- 저장 중에 앱이 잠시 뒤로 가도 시스템이 허락하는 동안 저장을 이어 갑니다.
- 녹음 중 전화 등으로 끊기면 일시 정지 상태가 되고, 이어 녹음은 사용자가 고릅니다. 녹음이 끝나면 앱의 오디오 세션 카테고리·모드·옵션을 돌려 두고, 앱이 세션을 쓰고 있지 않았을 때만 세션을 끕니다.
- 편집기를 띄운 뒤 그 위에 다른 화면을 띄우거나 탭을 바꿔도 편집은 끝나지 않습니다. 앱이 편집기를 내리거나 내비게이션에서 빼면 `cancelled`로 끝나고, 그때까지 만든 임시 파일과 혼합 편집에서 저장해 둔 파일은 지웁니다.
- 앱이 저장 중에 종료되어 남은 임시 파일은 다음에 편집기를 열 때 지웁니다(24시간 지난 것).

## 움직이는 이미지

사진 여러 장으로 움직이는 이미지를 만들거나, 움직이는 GIF·WebP·PNG를 편집합니다.

```swift
// 사진을 골라 슬라이드쇼 만들기
.frameKitMotionEditor(isPresented: $showMotion, request: MotionEditorRequest(input: .pickMultiple(maxItems: 20))) { result in
    if case .success(let output, _) = result { show(output) }  // MP4면 .video, GIF면 .animatedImage
}

// 움직이는 GIF 하나 편집(처음 저장 형식은 GIF)
MotionEditorRequest(input: .file(gifURL), export: MotionExportConfig(format: .gif))
```

- 원본이 하나이고 움직이면 그 이미지를 편집하고, 아니면 사진들로 슬라이드쇼를 만듭니다. 슬라이드쇼에 넣은 움직이는 이미지는 첫 프레임만 씁니다.
- 원본: `.pick`·`.pickMultiple`, `.file`·`.files`, `.data`. `.capture`는 쓸 수 없습니다.
- 도구(`MotionTool`): 움직임(사진마다 확대·이동), 전환(페이드·밀기·줌), 길이(사진당 시간, 움직이는 원본은 구간·속도), 반복(반복·부메랑), 화면 비율(채우기·맞추기, 배경 색), 보정, 필터, 텍스트·스티커(나타나기·팝·올라오기·통통·흔들기·두근두근, 텍스트는 등장·퇴장 효과도 고름), 소리(음악·음성 파일, 녹음, 음량 맞추기, 음성 나올 때 음악 줄이기). 소리 다듬기는 [음성 편집기](#소리-다듬기)와 같습니다.
- 텍스트의 등장·퇴장 효과는 [영상과 같고](#텍스트-등장퇴장-효과) 결과 한 번 재생의 처음과 끝에 적용됩니다. 텍스트 패널의 움직임 줄은 반복 움직임(통통·흔들기·두근두근)만 고르고, 이전 판에서 텍스트에 고른 등장 움직임은 등장 효과로 보이며 고치면 등장 효과로 옮겨집니다.
- 저장할 때 사용자가 형식과 크기를 고릅니다. `MotionExportConfig.formats`로 고를 수 있는 형식을, `format`·`size`로 처음 선택값을 정합니다.

| 형식 | 크기(작게·보통·크게, 긴 변) | 특징 |
| --- | --- | --- |
| MP4 | 540·720·1080 px, 30fps | 화질이 가장 좋고 파일이 작음. 소리(AAC)를 담음 |
| GIF | 240·360·480 px, 15fps | 거의 모든 곳에서 열림. 프레임마다 256색, 소리 없음. `loopCount`(0은 무한) |

- `frameRate`(5~60)로 초당 프레임을 바꿀 수 있고, 움직이는 원본은 원본보다 촘촘하게 만들지 않습니다. 같은 그림이 이어지는 구간은 한 프레임으로 합쳐 크기를 줄입니다.
- 움직이는 원본은 `maxAnimationFrames`(기본 300, 10~1000)까지 읽고, 100MB가 넘는 파일은 `sourceTooLarge`로 열지 않습니다.
- `FrameKitRequest`로 사진 한 장을 고르거나 넘겼을 때 그 사진이 움직이면 움직이는 이미지 편집기가 열립니다.

## 워터마크

사진·영상 편집기의 **워터마크** 도구로 글자 워터마크를 넣습니다. 무늬(`WatermarkStyle`)는 `.single`(아홉 자리 중 한 곳), `.tile`(화면 전체 반복), `.diagonal`(대각선으로 크게 하나), `.band`(위나 아래 띠) 네 가지입니다.

```swift
// 문구만 주고 사용자가 고르고 꾸미게 하기
let suggested = WatermarkConfig(text: "© MyShop", suggestions: ["© MyShop", "@myshop"])

// 열자마자 얹고 사용자가 바꾸거나 지울 수 있게 하기
let applied = WatermarkConfig(text: "@myshop", style: .single, anchor: .bottomEnd, applyOnOpen: true)

// 바꿀 수 없는 반복 워터마크(도구가 숨겨지고 저장할 때 항상 들어감)
let locked = WatermarkConfig(text: "SAMPLE", style: .tile, opacity: 0.35, applyOnOpen: true, locked: true)

FrameKitRequest(input: .pickMultiple(maxItems: 10), image: ImageEditorConfig(watermark: locked), video: VideoEditorConfig(watermark: locked))
```

| `WatermarkConfig` | 기본값 | 내용 |
| --- | --- | --- |
| `text` | `""` | 문구, 한 줄 최대 60자. `applyOnOpen`·`locked`면 필수 |
| `style`·`anchor` | `.single`·`.bottomEnd` | 무늬와 자리(`topStart`~`bottomEnd` 아홉 곳) |
| `sizeRatio` | 0.04 | 글자 높이/짧은 변(0.015~0.2) |
| `opacity` | 0.7 | 0.05~1 |
| `colorARGB` | 흰색 | 글자 색. 대비되는 그림자·상자가 자동으로 붙음 |
| `rotationDegrees`·`density` | -30·1 | 반복 무늬의 기울기(-90~90)와 촘촘함(0.5~2) |
| `background` | `false` | 글자 뒤 둥근 반투명 상자 |
| `applyOnOpen` | `false` | 편집기를 열 때 바로 얹기 |
| `locked` | `false` | 바꾸거나 지울 수 없음. `applyOnOpen: true`가 필요 |
| `suggestions` | 없음 | 도구에 보여 줄 추천 문구(최대 8개) |

움직이는 이미지 편집기는 워터마크를 지원하지 않습니다.

## 영상 편집기

```swift
.frameKitVideoEditor(isPresented: $showVideo, request: VideoEditorRequest(input: .pickMultiple(maxItems: 5))) { result in
    if case .success(let output, _) = result { show(output.url, output.durationMs ?? 0) }
}
```

- 원본: `.pick`·`.pickMultiple`(영상만 보임), `.file`·`.files`, `.capture`(영상 녹화). `.data`는 쓸 수 없습니다.
- 도구(`VideoTool`): 구간, 자르기, 회전, 화면 비율(맞추기·채우기), 보정, 필터, 속도(0.25~4배, 음높이 유지), 소리, 텍스트, 스티커, 가리기(사각형·원, 최대 8개), 워터마크, 전환(`transition`), 프레임(`frame`).
- 클립은 최대 `maxClipCount`개를 이어 붙이고, 재생 위치에서 나누고, 순서를 바꾸고, 지웁니다. 결과 전체 길이는 `maxTimelineDuration`(기본 10분, 최대 1시간)을 넘지 않습니다.
- 결과: H.264(또는 HEVC) + AAC MP4(SDR). 원본보다 키우지 않고 긴 변은 4096을 넘지 않습니다.
- HDR 영상은 SDR로 바꾸고 `hdrConvertedToSDR` 경고를, 초당 프레임을 줄였으면 `frameRateReduced` 경고를 붙입니다.
- 보정 도구의 '자동'은 고른 클립의 재생 위치 프레임(재생 위치가 클립 밖이면 첫 프레임)을 자르기·회전대로 보고 노출·대비·밝은/어두운 영역·채도·색온도·색조를 정합니다. 실행 취소 한 단계이고 클립 전체에 같은 값이 들어갑니다.

### 영상 자르기 제약

`VideoEditorConfig.crop: CropConfig`. 옵션과 범위는 [사진의 자르기 제약](#자르기-제약)과 같고, 클립마다 따로 지킵니다.

- `aspects`에 `.free`가 없으면 클립을 열거나 붙일 때 첫 비율의 가장 큰 가운데 자르기로 시작합니다(원본 비율이 목록에 있으면 그대로). 회전 도구로 90° 돌려도 비율을 유지합니다.
- `minWidthPx`·`minHeightPx`는 각 클립의 자른 영역(원본 px)입니다. 손잡이와 수평 맞추기가 이 크기에서 멈춥니다.
- 처음 연 영상이 최소 크기를 채우지 못하면 오류 화면을 보이고 `sourceTooSmall`로 끝납니다. 나중에 붙이는 영상이 작으면 붙이지 않고 알립니다.
- `export.maxShortSide`가 최소 너비·높이 중 큰 값보다 작으면 `invalidConfiguration`입니다. 저장 설정 화면은 결과가 최소 크기보다 작아지는 해상도 선택지를 숨깁니다(`export.maxShortSide` 값은 남김).
- 결과 화면 크기는 첫 클립의 자른 크기를 따르므로, 화면 비율 도구로 다른 비율을 고르거나 아주 길쭉하게 잘라 긴 변이 4096을 넘으면 결과가 최소 크기보다 작아질 수 있습니다. 결과 크기를 지켜야 하면 `.canvas`를 빼세요.
- 세션을 이어 열 때 지금 제약에 맞지 않는 클립이 있으면 처음부터 엽니다.

```swift
// 1:1 프로필 영상, 최소 720×720 px
VideoEditorConfig(
    enabledTools: VideoTool.defaults.filter { $0 != .canvas },
    crop: CropConfig(aspects: [.fixed(1, 1)], circleGuide: true, minWidthPx: 720, minHeightPx: 720)
)
```

### 영상 저장 설정

```swift
VideoExportConfig(maxShortSide: 720, quality: .standard, codec: .hevc, maxFileSize: 25_000_000)
```

| `VideoExportConfig` | 기본값 | 내용 |
| --- | --- | --- |
| `maxShortSide` | 1080 | 짧은 변 상한(144~2160px) |
| `maxFrameRate` | 30 | 초당 프레임 상한(1~60) |
| `quality` | `.high` | `.low`·`.standard`·`.high`. 화소·프레임당 비트 수로 비트레이트를 정함 |
| `codec` | `.h264` | `.hevc`는 같은 화질에서 파일이 작음. HEVC 인코더가 없는 기기에서는 H.264로 저장하고 `codecFallback` 경고를 붙임 |
| `maxVideoBitrate` | 없음 | 영상 비트레이트 상한(bps, 100 000 이상) |
| `maxFileSize` | 없음 | 결과 파일 크기 상한(바이트, 100 000 이상) |

- `maxFileSize`를 넘을 것 같으면 비트레이트를 낮추고 `qualityReducedForSize` 경고를 붙입니다. 저장한 파일이 그래도 크면 한 번 더 낮춰 저장합니다.
- 낮은 화질로도 맞출 수 없으면(영상이 너무 길거나 해상도가 높음) 저장하지 않습니다. 편집기는 크기 상한 안에 맞출 수 없다는 안내를 보이고 편집을 이어 가며, 혼합 편집에서는 그 항목이 `unsupportedOperation`으로 실패합니다.
- 기본값(높은 화질·H.264·상한 없음)은 이전 판과 같은 방식으로 저장합니다.

### 저장 화면

`VideoEditorConfig(saveOptions: VideoSaveOptions())`를 주면 저장을 누를 때 해상도·화질을 고르는 화면이 뜹니다. `nil`(기본)이면 바로 저장합니다.

| `VideoSaveOptions` | 기본값 | 내용 |
| --- | --- | --- |
| `resolutions` | `[480, 720, 1080]` | 짧은 변 상한 선택지. `maxShortSide`보다 큰 값은 빠지고, 원본이 작아 같은 크기가 되는 값은 하나로 합칩니다 |
| `qualities` | 모두 | 화질 선택지 |
| `allowHEVC` | `true` | 기기에 HEVC 인코더가 있을 때만 'HEVC로 작게' 켜기가 보입니다 |

- 처음 선택은 `VideoExportConfig` 값이고, 고른 값마다 예상 크기를 보입니다. `maxFileSize`에 맞출 수 없는 선택이면 저장 단추가 꺼집니다.
- 예상 크기는 비트레이트로 계산한 값이라 실제 파일과 조금 다를 수 있습니다.

### 전환

`VideoTool.transition`을 켜 두면 타임라인의 클립 경계마다 표시가 보이고, 누르면 '검은 화면으로'·'흰 화면으로'와 길이(0.5·1·1.5·2초)를 고릅니다.

- 앞 클립 끝 절반 동안 색으로 사라지고 다음 클립 처음 절반 동안 나타납니다. 결과 길이는 바뀌지 않으며, 클립이 짧으면 그 클립 길이의 절반까지만 씁니다.
- 화면에만 적용하고 소리는 그대로 이어집니다. 텍스트·스티커·가리기·워터마크는 전환 위에 그대로 보입니다.
- 전환은 앞 클립을 따라갑니다. 클립 순서를 바꾸면 함께 옮겨지고, 마지막 자리로 가면 쓰이지 않으며, 클립을 지우면 함께 지워집니다.

### 텍스트 등장·퇴장 효과

텍스트 도구에서 나타날 때·사라질 때 효과를 고릅니다: 없음·페이드·올라오기(캔버스 높이의 12% 이동)·팝·타자기(글자를 앞에서부터 보이고 뒤에서부터 지움). 효과마다 시간은 0.1~3초(0.1초 단위, 기본 0.5초)이고, 두 시간의 합이 텍스트 구간보다 길면 같은 비율로 줄입니다.

- 미리 보기와 저장 결과가 Android와 같은 계산을 씁니다. 텍스트 도구에서는 재생하는 동안만 효과가 보이고, 멈춘 동안은 옮기기 쉽게 놓인 자리 그대로 보입니다.
- 텍스트 도구의 다른 변경과 함께 실행 취소 한 단계입니다. 이전 판 세션·`EditedProject`는 효과 없이 열립니다.

### 프레임 사진과 정지 화면

`VideoTool.frame`은 재생 위치의 프레임으로 두 가지를 합니다.

- 사진으로 저장: 결과와 같은 모양(자르기·색·화면 비율·전환·가리기·텍스트·워터마크)을 저장 크기(`maxShortSide`) JPEG로 만듭니다. 최대 `VideoEditorConfig.maxFrameGrabs`장(기본 10, 0~20, 0이면 숨김)이며 실행 취소 대상이 아닙니다.
- 사진은 영상을 저장할 때 함께 전달됩니다: `outputs`는 `[영상, 사진1, 사진2, …]`(찍은 순서), `output`은 영상입니다. 저장하지 않고 닫으면 사진은 지워집니다.
- 정지 화면 넣기: 그 프레임을 1·2·3·5초 동안 멈춰 보여 주는 클립을 넣습니다. 클립 가운데면 그 자리에서 나눠 사이에 넣고, 경계에 가까우면 경계에 넣습니다. 소리는 없고 클립의 자르기·색은 그대로이며, `maxClipCount`·`maxTimelineDuration`을 넘으면 넣지 않습니다.
- 정지 화면 클립은 나누기·옮기기·지우기·자르기·색 도구를 쓸 수 있고, 구간·속도·원본 소리 조절은 숨겨집니다.

### 타임라인

타임라인은 영상·원본 소리·배경 음악·음성·텍스트·가리기를 줄로 나눠 보여 줍니다.

- 영상 클립을 고르면 양 끝을 끌어 그 자리에서 자릅니다.
- 원본 소리 줄을 누르면 구간 음소거·되살리기·전체 음소거·볼륨이 나옵니다. 끈 구간은 원본 시간으로 저장되어 클립을 옮기거나 잘라도 같은 장면의 소리가 꺼져 있습니다.
- 배경 음악·음성은 한 줄에 여러 조각을 둡니다. 조각을 끌어서 옮기거나 양 끝을 끌어 자르고, 나누기·음량 맞추기·반복·삭제·볼륨·페이드인/아웃을 합니다. 소리가 있는 줄에는 파형이 그려집니다.
- 소리 도구의 '음성 나올 때 음악 줄이기'를 켜면 음성이 들리는 동안 배경 음악을 줄입니다(기본 꺼짐, [소리 다듬기](#소리-다듬기)).
- 텍스트·스티커·가리기는 재생 위치부터 3초 동안 보이고 '여기서 시작·끝'으로 바꿉니다. 고른 가리기는 끌어서 옮기고 모서리로 크기를 바꿉니다.

## 음성 편집기

소리 파일을 편집하거나 새로 녹음합니다. `FrameKitRequest`에 `mediaKind: .audio`를 쓰거나 `AudioEditorRequest`로 엽니다.

```swift
// 녹음하고 편집
FrameKitRequest(input: .capture, mediaKind: .audio)

// 누르고 말하기 녹음기로만 쓰기(편집 없이 바로 결과)
FrameKitRequest(input: .capture, mediaKind: .audio, audio: AudioEditorConfig(recordMode: .hold, editAfterRecording: false))

// 소리 파일 최대 5개를 골라 이어 붙여 편집
FrameKitRequest(input: .pickMultiple(maxItems: 5), mediaKind: .audio)

// 음성 편집기만 쓰기
AudioEditorRequest(input: .file(audioURL), export: AudioExportConfig(bitrate: 96_000))
```

| 설정 | 기본값 | 내용 |
| --- | --- | --- |
| `recordMode` | `.both` | `.tap`(눌러 시작·다시 눌러 끝, 잠시 멈춤), `.hold`(누르는 동안 녹음, 위로 밀면 고정·왼쪽으로 밀면 취소), `.both`(사용자가 고름) |
| `maxRecordingDuration` | 600초 | 한 번 녹음 최대 길이(1~3600초). 닿으면 저절로 멈춤 |
| `editAfterRecording` | `true` | `.capture`로 시작했을 때 녹음 후 편집 화면으로 갈지 |
| `recorderPresentation` | `.fullScreen` | 녹음만 하는 화면(`.capture`, `editAfterRecording: false`)을 띄우는 방식. `.sheet`는 녹음 조작부 높이의 아래 시트. 다른 경우에는 무시하고 전체 화면 |
| `enabledTools` | 전부 | `record`, `importFile`, `split`, `range`, `volume`(볼륨·페이드·음량 맞추기), `cleanup`(모두 음량 맞추기·무음 구간 줄이기) |
| `maxSourceCount` | 10 | 한 번에 여는 파일 수(1~20) |
| `AudioExportConfig.bitrate` | 128 000 | AAC 비트레이트(32 000~320 000). 64kbps 미만은 모노 |

- 원본 고르기는 파일 앱을 씁니다. `.data`는 쓸 수 없습니다.
- 편집 화면은 위 줄(본 줄)과 아래 줄(겹친 소리)로 나뉩니다. 본 줄은 빈틈 없이 이어지고, 녹음·파일을 끼워 넣으면 뒤가 밀리고 지우면 당겨집니다. 타임라인은 두 손가락으로 확대합니다.
- 결과는 AAC M4A(`audio/mp4`, `.audio`)이며 너비·높이는 0입니다.
- 0.5초보다 짧은 녹음은 버립니다.

### 소리 다듬기

Android와 같은 계산이고, 모두 실행 취소 한 단계이며 이어 편집에도 남습니다.

| 기능 | 동작 |
| --- | --- |
| 음량 맞추기 | 소리가 나는 부분(−45 dBFS 이상)의 20ms 봉우리 RMS를 −14 dBFS에 맞추는 볼륨(0~200%)을 넣습니다. 가장 큰 봉우리는 −1 dBFS를 넘지 않게 덜 키웁니다. 파형을 아직 읽지 못했으면 바꾸지 않고 알립니다 |
| 모두 음량 맞추기 | `cleanup` 도구. 잴 수 있는 모든 조각에 한 번에 적용합니다 |
| 무음 구간 줄이기 | `cleanup` 도구. 들리는 모든 조각이 각자 크기보다 26 dB 이상 작은(아래 한계 −60 dBFS) 구간이 0.6초 이상이면 앞뒤 0.15초를 남기고 지운 뒤 뒤를 당깁니다. 적용 전에 줄일 곳 수와 길이를 보여 줍니다 |
| 음성 나올 때 음악 줄이기 | 영상·움직이는 이미지 편집기 소리 도구의 스위치(기본 꺼짐). 음성 조각(녹음 포함)이 들리는 동안 배경 음악을 12 dB 줄이고 앞뒤 0.3초 동안 서서히 바꿉니다. 미리보기와 저장 결과가 같습니다 |

### 녹음 시트

```swift
// 편집 없이 녹음만 하고, 아래 시트로 띄우기
let config = AudioEditorConfig(editAfterRecording: false, recorderPresentation: .sheet)
present(FrameKitAudioEditorViewController(request: AudioEditorRequest(input: .capture, config: config)) { result in ... }, animated: true)

// SwiftUI
.frameKitAudioEditor(isPresented: $recording, request: AudioEditorRequest(input: .capture, config: config)) { result in ... }
// 진입점도 같음
.frameKitEditor(isPresented: $recording, request: FrameKitRequest(input: .capture, mediaKind: .audio, audio: config)) { result in ... }
```

- iOS 16 이상은 녹음 조작부에 맞춘 높이의 시트, iOS 15는 UIKit에서 중간 높이(`.medium`), SwiftUI에서 큰 시트입니다. 손잡이가 보입니다.
- 아래로 끌어 닫으면 닫기 단추와 같습니다. 결과는 `cancelled` 한 번입니다. 녹음 중이면 녹음을 멈추고 그 파일을 지운 뒤 닫습니다(UIKit은 시트를 되돌린 뒤 닫고, SwiftUI는 그대로 내려갑니다). 녹음 파일을 넘기는 중에는 끌어 닫을 수 없습니다.
- `FrameKitEditorControl`도 그대로 씁니다.
- 편집 화면 안의 녹음 시트(녹음 도구)도 조작부 높이에 맞춰 뜹니다.

### 녹음과 오디오 세션

- 녹음은 Info.plist에 `NSMicrophoneUsageDescription`이 있을 때만 보입니다. 권한은 녹음 버튼을 처음 누를 때 묻고, 거부하면 설정에서 허용하라는 안내가 나옵니다.
- 녹음하는 동안 오디오 세션을 녹음용으로 바꾸고, 끝나면 앱이 쓰던 카테고리·모드·옵션으로 돌립니다.
- 앱의 카테고리가 `.ambient`·`.soloAmbient`면 미리 듣는 동안만 `.playback`으로 바꿔 무음 모드에서도 소리가 나게 하고, 멈추거나 닫으면 앱이 쓰던 설정으로 돌립니다. `.ambient`였으면 다른 앱 소리와 섞어 냅니다. `.playback`·`.playAndRecord` 등 앱이 정한 카테고리는 바꾸지 않습니다.

## 배경 제거

사진 편집기의 배경 제거(`cutout`)는 기기 안 Vision으로 피사체를 찾습니다. 사진을 서버로 보내지 않고, 따로 넣을 모듈이나 내려받을 모델이 없습니다. 지원하지 않는 기기(iOS 17 미만, 시뮬레이터 포함)에서는 도구가 보이지 않습니다. JPEG로 저장하면 지운 배경은 `jpegBackgroundARGB` 색으로 채워지므로, 투명하게 남기려면 PNG나 HEIC를 쓰세요.

## 얼굴 자동 가리기

사진 편집기의 가리기(`privacy`)에서 '얼굴 찾기'를 누르면 기기 안 Vision으로 얼굴을 찾아 지금 고른 모자이크·블러와 강도로 덮습니다. 사진을 서버로 보내지 않고, 내려받을 모델이나 권한이 없습니다.

- 얼굴마다 머리카락까지 덮도록 조금 키운 가리기 영역이 하나씩 생기며, 모양은 '사각형'을 골랐으면 사각형, 그 밖에는 원입니다. 지금 회전·뒤집기·자르기를 따르고, 자른 영역 밖 얼굴은 넣지 않습니다.
- 찾은 얼굴 전체가 실행 취소 한 단계이고, 직접 그린 가리기와 똑같이 저장·이어 편집됩니다. 얼굴이 없으면 안내만 띄웁니다.
- 옆모습·작은 얼굴·가려진 얼굴은 못 찾을 수 있으니 저장 전에 확인하고, 빠진 곳은 직접 덮으세요. 영상의 얼굴 따라가기는 지원하지 않습니다.

## 지원 형식

| 종류 | 읽기 | 저장 |
| --- | --- | --- |
| 사진 | JPEG, PNG, HEIC/HEIF, AVIF(iOS 16+), WebP(움직이지 않는 것) | JPEG, PNG, HEIC, PDF |
| 움직이는 이미지 | GIF, 움직이는 WebP, APNG | MP4, GIF |
| 영상 | iOS가 재생하는 형식(MP4, MOV 등) | MP4(H.264 + AAC) |
| 소리 | M4A, AAC, MP3, WAV, AIFF, CAF 등 | M4A(AAC) |

- HEIC/HEIF·AVIF는 ImageIO로 읽고 방향(EXIF orientation·irot)을 적용합니다. 여러 장이 든 HEIC는 대표 이미지를 씁니다. AVIF는 iOS 15에서 `unsupportedFormat`이고, 움직이는 AVIF는 열지 않습니다(`unsupportedFormat`).
- 넓은 색 영역(Display P3) 사진은 sRGB로 저장하고 `colorSpaceConvertedToSRGB` 경고를 붙입니다. HDR 게인 맵은 저장하지 않습니다.
- 메모리가 모자라면 `insufficientMemory`, 저장 공간이 모자라면 `insufficientStorage`로 실패합니다. `maxOutputPixels`를 줄이면 피할 수 있습니다.

## Android와 다른 점

iOS에서 쓸 수 없거나 같은 결과를 낼 수 없는 기능은 iOS SDK에 넣지 않았습니다.

- 문서 감지·펴기(사진 편집기의 문서 보정 도구)와 실시간 문서 스캐너는 없습니다. PDF로 묶기는 사진을 그대로 PDF 쪽으로 만듭니다.
- 앱 안 갤러리는 없고, 권한이 필요 없는 시스템 사진 선택기와 파일 앱을 씁니다.
- WebP로 저장할 수 없습니다(사진·움직이는 이미지). 사진은 HEIC로 저장할 수 있습니다.
- 화면 없이 코드로 처리하는 API는 없습니다.
- 앱이 종료된 뒤 이어 편집하려면 앱이 같은 편집기를 같은 입력으로 다시 열어야 합니다. Android처럼 시스템이 화면을 되살려 주지 않습니다.
- 결과 위치(`OutputTarget`): 사진 보관함은 `.photoLibrary`이며 앨범을 고를 수 없고(Android `Gallery`의 폴더 이름에 해당하는 것 없음), 결과 `url`은 결과 폴더의 파일 그대로입니다(Android는 MediaStore Uri). 보관함 항목은 `photoAssetIdentifier`로 알려 줍니다. 폴더 저장은 `.directory(URL, ...)`입니다.
- 다시 편집용 값(`EditedProject.value`)은 플랫폼마다 형식이 달라 서로 바꿔 쓸 수 없습니다.
- 영상 인코더 대체(`allowFallback`)는 없습니다.
- 이름이 다른 설정: 워터마크 `style`·`anchor`(Android `pattern`·`position`), 언어 `localeIdentifier`(Android `localeTag`), 시간 값은 초 단위 `TimeInterval`(`maxTimelineDuration`, `maxRecordingDuration`).
