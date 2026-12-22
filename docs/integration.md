# Android 연동 가이드

Android 앱에서 사진·영상·움직이는 이미지·음성 편집기를 열고 결과를 받는 방법입니다. iOS는 [iOS 연동 가이드](ios.md)를 보세요.

## 의존성

```kotlin
dependencies {
    implementation("com.naurylab:framekit:1.0.0-alpha16")             // 사진·영상 모두
    // implementation("com.naurylab:framekit-ui-image:1.0.0-alpha16") // 사진만 (Media3 없음)
    // implementation("com.naurylab:framekit-ui-video:1.0.0-alpha16") // 영상만
}
```

- 호스트는 Kotlin 2.2 이상이면 됩니다. SDK는 Kotlin 2.4로 빌드하지만 언어·API 버전과 `kotlin-stdlib` 의존을 2.2로 맞춰 배포합니다.
- 호스트가 Compose를 쓰지 않아도 됩니다. 편집 화면의 Compose 의존은 SDK가 가져옵니다.
- 편집 화면은 Kinetica UI 키트(`com.naurylab:kinetica-ui`)로 그립니다. SDK가 함께 가져오므로 따로 넣지 않아도 됩니다. 앱이 kinetica-ui를 직접 쓴다면 1.0.0-alpha08 이상을 쓰세요. 두 버전이 다르면 Gradle이 높은 쪽을 고릅니다.
- 이미지 전용 앱은 `framekit-ui-image`만 쓰면 Media3가 들어오지 않습니다.

SDK manifest는 편집 Activity(`exported=false`), 통합 모듈의 투명 라우터 Activity, 결과 전용 FileProvider만 merge합니다. 권한은 추가하지 않습니다.

## 편집기 열기

| 계약 | request | 여는 편집기 |
| --- | --- | --- |
| `FrameKitContract` | `FrameKitRequest` | 원본의 MIME 형식(없으면 확장자)으로 사진·영상·움직이는 이미지·음성 편집기를 고르거나 고르기 시트를 보여 줌 |
| `ImageEditorContract` | `ImageEditorRequest` | 사진 편집기(PDF 포함) |
| `VideoEditorContract` | `VideoEditorRequest` | 영상 편집기 |
| `MotionEditorContract` | `MotionEditorRequest` | 움직이는 이미지 편집기(`framekit-ui-motion`) |
| `AudioEditorContract` | `AudioEditorRequest` | 음성 편집기(`framekit-ui-audio`) |

모든 계약의 결과는 `FrameKitResult`입니다. `Success`의 `EditedMedia.mediaType`은 `IMAGE`, `VIDEO`(MP4로 저장한 움직이는 이미지 포함), `ANIMATED_IMAGE`(GIF·움직이는 WebP), `AUDIO`, `DOCUMENT`(PDF) 중 하나입니다. 열 편집기가 없는 원본은 `UNSUPPORTED_FORMAT`으로 실패합니다.

### Activity / Fragment

```kotlin
private val editor = registerForActivityResult(FrameKitContract()) { result ->
    when (result) {
        is FrameKitResult.Success -> onEdited(result.output)
        FrameKitResult.Cancelled -> Unit
        is FrameKitResult.Failure -> onFailed(result.error)
    }
}
```

`registerForActivityResult`는 `onCreate` 이전(프로퍼티 초기화)에 호출해야 합니다.

### Compose

```kotlin
val editor = rememberLauncherForActivityResult(FrameKitContract()) { result -> /* ... */ }
Button(onClick = { editor.launch(FrameKitRequest(EditorInput.Pick(MediaKind.ANY))) }) { Text("Edit") }
```

## 입력

| 입력 | 사용 | 권한 |
| --- | --- | --- |
| `EditorInput.UriSource(uri)` | 호스트가 이미 가진 Uri 한 개 | 호스트가 읽기 권한을 가지고 있어야 함 |
| `EditorInput.FileSource(path)` | 호스트 앱 내부 저장소의 파일 절대 경로 | 같은 프로세스이므로 별도 권한 없음 |
| `EditorInput.Multiple(items)` | 이미 가진 사진 여러 장 또는 영상 여러 개. 각 항목은 `UriSource`/`FileSource` | 각 Uri의 읽기 권한 |
| `EditorInput.Pick(kind, maxItems = 1)` | 고르는 화면을 먼저 띄움(`framekit-picker`가 있으면 [앱 안 갤러리](#앱-안-갤러리-사진영상-고르기), 없으면 시스템 사진 선택기). `IMAGE`·`VIDEO`·`ANY`(통합 계약만). `AUDIO`는 시스템 파일 선택기로 소리 파일을 고름. `maxItems`가 2 이상이면 여러 개 선택. 닫으면 `Cancelled` | 고른 항목만 읽기 권한 부여 |
| `EditorInput.Capture(kind)` | 기기 카메라 앱으로 사진을 찍거나 영상을 녹화한 뒤 바로 편집. `IMAGE`·`VIDEO`. `AUDIO`는 SDK 녹음 화면으로 바로 녹음 | 아래 [카메라](#카메라)·[음성 편집기](#음성-편집기) 참고 |

### 진입점 조합

| 하고 싶은 일 | request |
| --- | --- |
| 사진 한 장 편집 | `FrameKitRequest(EditorInput.UriSource(uri))` |
| 영상 한 개 편집 | `FrameKitRequest(EditorInput.UriSource(videoUri))` — MIME으로 영상 편집기가 열림 |
| 사진 여러 장을 한 번에 편집 | `EditorInput.Multiple(uris.map(EditorInput::UriSource))` |
| 영상 여러 개를 이어 붙여 편집 | `EditorInput.Multiple(videoUris.map(EditorInput::UriSource))` |
| 사용자가 사진이나 영상을 직접 고름 | `EditorInput.Pick(MediaKind.ANY)` |
| 사진 최대 10장을 고르게 함 | `EditorInput.Pick(MediaKind.IMAGE, maxItems = 10)` |
| 방금 찍은 사진 편집 | `EditorInput.Capture(MediaKind.IMAGE)`, 또는 호스트가 찍은 파일을 `UriSource`/`FileSource`로 |
| 방금 녹화한 영상 편집 | `EditorInput.Capture(MediaKind.VIDEO)` |
| 여러 장을 PDF 한 개로 | 위 입력 + `imageExport = ImageExportConfig(format = ImageFormat.PDF)` |
| 새로 녹음하고 편집 | `EditorInput.Capture(MediaKind.AUDIO)` |
| 녹음만 하고 바로 받기 | `Capture(MediaKind.AUDIO)` + `audio = AudioEditorConfig(editAfterRecording = false)` |
| 지금 화면 위 시트에서 녹음만 | 위 설정 + `recorderPresentation = RecorderPresentation.SHEET` |
| 소리 파일 고르게 해서 편집 | `EditorInput.Pick(MediaKind.AUDIO, maxItems = 5)` |
| 가진 소리 파일 편집 | `FrameKitRequest(EditorInput.UriSource(audioUri))` — MIME이 `audio/`면 음성 편집기가 열림 |

- 여러 개를 넘기면 사진 편집기는 아래쪽 쪽 목록에서 한 장씩 골라 편집하고, 영상 편집기는 고른 순서대로 클립을 이어 붙입니다.
- 개수 상한은 `ImageEditorConfig.maxImageCount`(기본 20, 최대 100), `VideoEditorConfig.maxClipCount`(기본 10, 최대 20)입니다. `Multiple`이 상한보다 많으면 앞에서부터 상한까지만 엽니다. `Pick`의 `maxItems`도 편집기 상한으로 줄어듭니다.
- 통합 계약에서 사진과 영상을 섞어 넘기거나 `Pick(ANY)`로 섞어 고르면 `mixedSelection`을 따릅니다.
  - `MixedSelection.EDIT`(기본): 혼합 편집 화면을 엽니다. 아래 줄에서 항목을 누르면 그 종류의 편집 화면(사진 또는 영상)으로 바뀌고, 항목마다 편집 내용을 따로 기억하며, 저장은 한 번에 해서 고른 순서대로 `outputs`를 돌려줍니다. 최대 20개입니다. 영상 항목에서는 일반 영상 편집기처럼 나누고, 순서를 바꾸고, 클립을 더할 수 있으며, 항목마다 결과 하나로 저장합니다.
  - `MixedSelection.REJECT`: `EditorChooser.AUTO`에서는 `UNSUPPORTED_OPERATION`으로 실패하고, `ASK`에서는 원본 보내기만 합니다.
  - 소리는 다른 종류와 섞을 수 없습니다(`UNSUPPORTED_OPERATION`, 고르기 시트에서는 원본 보내기만).
- 편집기는 호스트 프로세스에서 실행되므로 호스트가 읽을 수 있는 Uri는 편집기도 읽을 수 있습니다.
- 편집기는 Uri scheme만 보고 권한을 가정하지 않습니다. 열 수 없으면 `PERMISSION_DENIED`(권한 없음), `SOURCE_UNAVAILABLE`(삭제·이동), `UNSUPPORTED_FORMAT`·`DECODE_FAILED`(형식·손상) 등 이유를 화면에 표시하고, 닫으면 그 코드로 `Failure`를 돌려줍니다. 사진·영상·움직이는 이미지·음성 편집기 모두 같습니다.
- 통합 계약이 `EditorChooser.AUTO`로 사진(또는 사진·영상)을 고르게 하면, 열 편집기가 지원하는 사진 형식(JPEG·PNG·WebP, 한 장이고 `openAnimatedInMotionEditor`면 GIF도)만 고를 수 있습니다. 시스템 선택기로 대신 고른 것이 모두 맞지 않으면 `UNSUPPORTED_FORMAT`으로 실패합니다.
- 혼합 편집에서 원본을 열지 못한 항목이 있으면 저장할 때 그 항목을 빼고 저장할지 묻습니다. 모두 열지 못했으면 첫 항목의 실패 이유로 `Failure`를 돌려줍니다. 저장을 마친 항목은 더 고칠 수 없게 잠기고(다른 항목이 실패해 다시 저장할 때 다시 만들지 않음), 프로세스가 다시 시작돼도 저장한 결과를 기억합니다.
- 원격 URL은 지원하지 않습니다. 다운로드를 마친 로컬 Uri를 넘기세요.
- Bitmap, Drawable, callback은 Intent로 넘길 수 없으므로 받지 않습니다.

### 카메라

`EditorInput.Capture`는 기기의 카메라 앱(`ACTION_IMAGE_CAPTURE`/`ACTION_VIDEO_CAPTURE`)을 띄웁니다. SDK가 카메라를 직접 다루지 않으므로 별도 카메라 라이브러리가 필요 없습니다.

- 촬영 파일은 `cache/framekit/captures/`에 만들고 SDK FileProvider로 카메라 앱에 쓰기 권한을 줍니다. 편집이 끝나면(성공·취소·실패) 지우고, 남은 파일은 다음 실행 때 정리합니다.
- **호스트 manifest에 `CAMERA` 권한이 선언되어 있으면** Android는 카메라 앱 호출에도 그 권한을 요구합니다. 이때 SDK가 실행 중에 권한을 요청하고, 거부하면 `PERMISSION_DENIED`로 실패합니다. 사진을 찍어 PDF로 저장하는 요청([카메라 문서 스캐너](#카메라-문서-스캐너))도 같습니다. 권한을 선언하지 않은 앱은 요청 없이 바로 카메라가 열립니다.
- 카메라 앱이 없는 기기(일부 태블릿·에뮬레이터)는 `CAMERA_UNAVAILABLE`로 실패합니다.
- 촬영을 취소하면 `Cancelled`입니다.
- 회전·재생성 중에도 카메라를 두 번 띄우지 않으며, 프로세스가 종료돼도 찍은 파일 경로를 기억해 이어서 엽니다.

## 자동으로 열기와 고르기 시트

`FrameKitContract`는 원본을 받은 뒤 편집기를 여는 방식을 `chooser`로 고릅니다.

| 값 | 동작 |
| --- | --- |
| `EditorChooser.AUTO`(기본) | 원본 종류를 보고 바로 엽니다. 사진→사진 편집, 영상→영상 편집, 움직이는 GIF·WebP→움직이는 이미지 편집 |
| `EditorChooser.ASK` | 원본 미리보기와 함께 "어떻게 할까요?" 시트를 띄워 사용자가 고릅니다 |

```kotlin
// 라이브러리가 사진·영상을 고르게 하고, 고른 뒤 무엇을 할지 묻기
editor.launch(FrameKitRequest(EditorInput.Pick(MediaKind.ANY, maxItems = 10), chooser = EditorChooser.ASK))

// 호스트 앱의 앨범에서 이미 고른 파일을 넘기고 무엇을 할지 묻기
editor.launch(FrameKitRequest(EditorInput.Multiple(uris.map(EditorInput::UriSource)), chooser = EditorChooser.ASK))

// 고를 수 있는 동작 제한(예: 사진 편집과 그대로 보내기만)
editor.launch(FrameKitRequest(input, chooser = EditorChooser.ASK, chooserActions = setOf(EditorAction.EDIT_PHOTO, EditorAction.SEND_ORIGINAL)))
```

원본에 맞는 동작만 보여 줍니다.

| 원본 | 선택지 |
| --- | --- |
| 사진 한 장·여러 장 | 사진 편집(여러 장이면 한 장씩) · PDF로 묶기 · 움직이는 이미지 만들기 · 편집 없이 보내기 |
| 움직이는 GIF·WebP 하나 | 움직이는 이미지 편집 · 첫 장면만 사진으로 편집 · 편집 없이 보내기 |
| 영상 | 영상 편집 · 편집 없이 보내기 |
| 소리 파일 | 소리 편집 · 편집 없이 보내기 |
| 종류가 섞임(사진·영상·소리) | 편집 없이 보내기(함께 편집할 수 없다는 안내) |

- 선택지가 하나만 남으면 묻지 않고 바로 실행합니다.
- 시트를 닫으면 `Cancelled`입니다. 카메라 촬영(`Capture`)은 시트 없이 바로 엽니다.
- **편집 없이 보내기**는 원본을 그대로 `Success`로 돌려줍니다. 각 `EditedMedia`의 `isOriginal`이 `true`이고, `uri`는 넘긴(또는 고른) 원본 그대로입니다. 사진 선택기로 고른 원본의 읽기 권한은 앱 프로세스가 끝나면 사라질 수 있으니, 오래 쓰려면 복사해 두세요.

## 앱 전용 필터, 스티커, 폰트

앱에서 만든 필터와 스티커, 폰트를 편집기 목록에 더할 수 있습니다.

```kotlin
FrameKitRequest(
    EditorInput.Pick(MediaKind.ANY),
    catalog = EditorCatalog(
        filters = listOf(CustomFilter("brand-warm", "Warm", temperature = 0.4)),
        stickers = listOf(CustomSticker("logo", "Logo", CatalogFile.Asset("stickers/logo.png"))),
        fonts = listOf(CustomFont("brand", "Brand", CatalogFile.Asset("fonts/brand.ttf"))),
    ),
)
```

## 결과

`FrameKitResult`는 한 번의 실행에 정확히 한 번 전달됩니다.

| 결과 | 언제 |
| --- | --- |
| `Success(output, outputs, project)` | 저장이 끝나고 파일 검증까지 통과했을 때. `outputs`는 만들어진 모든 결과(여러 장을 사진마다 저장하면 여러 개), `output`은 첫 번째 결과, `project`는 [다시 편집](#다시-편집)할 때 넘길 편집 내용(없으면 `null`) |
| `Cancelled` | Picker를 닫았거나, 변경 없이 닫았거나, 변경을 버리고 닫았을 때 |
| `Failure(EditorError)` | 잘못된 request, 열 수 없는 원본 등 편집을 시작할 수 없을 때 |

저장 중 취소는 편집 화면으로 돌아갈 뿐 `Cancelled`를 보내지 않습니다. 저장 실패도 편집 화면에서 다시 시도할 수 있으므로 바로 `Failure`를 보내지 않습니다.

`EditedMedia`:

| 필드 | 설명 |
| --- | --- |
| `uri` | `content://<applicationId>.framekit.files/...`. [저장 위치](#갤러리나-앱-폴더에-저장)를 바꾸면 MediaStore Uri나 `file://` |
| `mediaType` | `IMAGE`, `VIDEO`, `ANIMATED_IMAGE`(GIF·움직이는 WebP), `AUDIO`, `DOCUMENT`(PDF) |
| `width`, `height` | 실제 인코딩된 픽셀 크기. PDF는 첫 쪽 크기(pt), 소리는 0 |
| `durationMs` | 영상·움직이는 이미지·소리의 길이. 사진·PDF는 `null` |
| `mimeType` | `image/jpeg`, `image/png`, `image/webp`, `image/gif`, `application/pdf`, `video/mp4`, `audio/mp4`. 원본 보내기는 원본 형식 |
| `pageCount` | PDF의 쪽 수. 그 밖에는 `null` |
| `recognizedText` | PDF 글자 레이어의 글자(`framekit-ocr`이 있을 때). 줄은 줄바꿈, 쪽은 빈 줄로 구분하며 10만 자에서 자름 |
| `fileSize` | 바이트 |
| `warnings` | `COLOR_SPACE_CONVERTED_TO_SRGB`, `HDR_GAIN_MAP_DROPPED`, `TEXT_RECOGNITION_SKIPPED` 등 |
| `isOriginal` | 편집 없이 보낸 원본이면 `true`. 이때 `uri`는 원본 그대로이며 FrameKit 결과 파일이 아님 |

### 오류 처리

`EditorError`는 `code`, `recoverable`, `suggestedAction`, `diagnosticId`를 가집니다. 번역된 문구는 들어 있지 않으므로 호스트가 코드별 문구를 정합니다. 내부 예외는 결과에 포함하지 않고, 기기 로그(`FrameKit` 태그)에 예외 종류만 남깁니다. 파일명이나 Uri는 기록하지 않습니다.

| 코드 | 대표 원인 | 권장 행동 |
| --- | --- | --- |
| `INVALID_CONFIGURATION` | request 값이 범위를 벗어남 | 개발자 수정 |
| `INVALID_SOURCE` | 이미지가 아니거나 형식 불일치 | 다른 파일 선택 |
| `INVALID_PROJECT` | headless로 넘긴 프로젝트 값이 범위를 벗어남 | 개발자 수정 |
| `PERMISSION_DENIED` | 읽기 권한 없음, 카메라 권한 거부, `RECORD_AUDIO`를 선언하지 않고 `Capture(MediaKind.AUDIO)` | 다시 선택 또는 manifest 수정 |
| `SOURCE_UNAVAILABLE` | 삭제·이동·provider 응답 없음 | 다시 선택 |
| `SOURCE_TOO_LARGE` | 사진 화소 수가 편집기 한도를 넘음, 움직이는 이미지 파일이 100MB를 넘음 | 다른 파일 선택 |
| `UNSUPPORTED_FORMAT` | 사진 편집기에 HEIF·움직이는 WebP, 소리가 없는 파일, 통합 계약에서 고른 것이 모두 열 수 없는 형식 | 다른 파일 선택 |
| `DECODE_FAILED` | 손상된 파일, 0바이트, 기기 카메라로 찍은 문서를 펴지 못함 | 다른 파일 선택 |
| `UNSUPPORTED_OPERATION` | 사진·영상을 섞어 넘기고 `MixedSelection.REJECT`, 소리를 다른 종류와 섞음, 마이크가 없는 기기에서 녹음 등 | 입력 수정 |
| `CAMERA_UNAVAILABLE` | 카메라 앱이 없음 | 사진 선택으로 대체 |
| `SOURCE_TOO_SMALL` | 사진이 `CropConfig`의 최소 자르기 크기(비율 제약 포함)보다 작음 | 더 큰 사진 선택 |
| `RESULT_UNAVAILABLE` | `RESULT_OK`인데 결과가 없음 | 편집기 재실행 |
| `UNKNOWN` | 다른 코드에 해당하지 않는 실패 | 다시 시도 |

저장 단계 오류(`INSUFFICIENT_MEMORY`, `INSUFFICIENT_STORAGE`, `ENCODE_FAILED`, `OUTPUT_WRITE_FAILED`)는 편집 화면의 다시 시도 dialog로 처리됩니다. 녹음기로만 쓰는 음성 편집기(`editAfterRecording = false`)도 녹음 파일을 남겨 둔 채 다시 시도를 묻고, 녹음 화면을 닫을 때 지웁니다. 편집 도중 원본이 삭제되거나 권한이 끊기면 `SOURCE_UNAVAILABLE`, 저장 공간이 모자라 쓰기에 실패하면 `INSUFFICIENT_STORAGE`로 구분합니다. 여러 장을 저장하다 한 장이라도 실패하면 그 호출에서 만든 파일을 모두 지우고 실패로 돌려주므로 일부만 남지 않습니다.

### 다시 편집

사진·영상 편집기는 결과와 함께 편집 내용(`EditedProject`)을 돌려줍니다. 보관했다가 같은 원본과 함께 넘기면 같은 편집 상태로 열립니다.

```kotlin
// 저장
val result = it as FrameKitResult.Success
result.project?.let { db.save(photoId, it.value) }

// 다시 열기
val project = EditedProject.fromValue(db.load(photoId))     // 읽을 수 없으면 IllegalArgumentException
launcher.launch(ImageEditorRequest(input = project.input, project = project))
```

- 원본 픽셀은 담지 않고 원본 참조(넘긴 Uri·파일 경로)와 확인용 정보(형식·크기·방향, 영상은 길이)만 담습니다. 원본을 옮겼다면 `input`에 새 위치를 같은 순서·같은 수로 넘깁니다.
- 원본이 없으면 `SOURCE_UNAVAILABLE`, 다른 이미지·영상이면 `INVALID_SOURCE`, 편집 값이 지금 원본·설정(자르기 제약 등)에 맞지 않으면 `INVALID_PROJECT`로 편집기가 실패 화면을 보입니다. 사진 여러 장이면 열지 않은 쪽은 그 쪽을 열거나 저장할 때 확인합니다.
- 다른 편집기의 내용이거나, `input`이 `UriSource`·`FileSource`·`Multiple`이 아니거나, 원본 수가 다르면 `INVALID_CONFIGURATION`입니다.
- 다시 연 편집은 시작 상태라 그보다 앞으로 되돌릴 수 없고, 바꾸지 않고 닫으면 `Cancelled`입니다.
- `project`가 `null`인 경우: 고르기·촬영 입력, 편집기 안에서 원본을 더함(사진·클립·배경 음악·녹음), 문서 펴기, 값이 `EditedProject.MAX_VALUE_LENGTH`(20만 자)를 넘음(그리기가 아주 많을 때), 움직이는 이미지·음성 편집기. 배경 제거는 담지 않으므로 다시 열면 다시 적용합니다.
- 값에는 형식 버전이 있고 모르는 값은 무시하므로 SDK를 올려도 읽습니다. 이 판이 읽을 수 없는 더 새 형식은 `fromValue`가 거부합니다. iOS 값과는 바꿔 쓸 수 없습니다.
- 통합 계약(`FrameKitRequest(project = …)`)은 고르기 시트 없이 그 편집기로 바로 엽니다.
- 호스트가 등록한 필터·스티커·폰트를 썼다면 같은 `catalog`를 넘깁니다.

## 결과 파일 관리

- 결과 파일은 호스트 소유이며 SDK가 자동으로 지우지 않습니다.
- 필요 없어진 결과는 `FrameKitOutputs.deleteOutput(context, uri)`로 지웁니다. FrameKit이 만든 파일이 아니면 `false`를 반환하고 아무것도 지우지 않습니다.
- 저장 도중 앱이 종료되어 남은 숨김 `.partial` 파일은 24시간이 지나면 다음 편집기 실행 때 정리됩니다.

### 갤러리나 앱 폴더에 저장

요청의 `output`으로 저장 위치를 바꿉니다. 모든 편집기(사진·영상·움직이는 이미지·음성)와 통합 계약, 화면 없는 처리기에서 같습니다.

```kotlin
FrameKitRequest(input, output = OutputTarget.Gallery(albumName = "MyApp"))            // 기기 갤러리
FrameKitRequest(input, output = OutputTarget.Directory(File(filesDir, "edits").absolutePath, fileNamePattern = "edit_{date}_{time}"))
```

- 편집기는 늘 앱 내부 결과 폴더에 먼저 쓰고 확인한 뒤 옮깁니다. 실패하거나 취소하면 갤러리·폴더에 덜 쓴 파일이 남지 않습니다.
- `Gallery`: 사진·GIF는 `Pictures/`, 영상은 `Movies/`, 소리는 `Music/`, PDF는 `Download/` 아래 `albumName` 폴더에 저장하고 `EditedMedia.uri`는 MediaStore Uri입니다. API 29 이상은 권한이 필요 없고, 쓰는 동안 `IS_PENDING`으로 다른 앱에 보이지 않습니다. API 28 이하는 `WRITE_EXTERNAL_STORAGE`가 필요합니다. 선언하지 않았으면 `INVALID_CONFIGURATION`, 허용되지 않았으면 저장할 때 `PERMISSION_DENIED`이며 권한 요청은 호스트가 합니다.

  ```xml
  <uses-permission android:name="android.permission.WRITE_EXTERNAL_STORAGE" android:maxSdkVersion="28" />
  ```

- `Directory`: 앱이 쓸 수 있는 폴더(내부·외부 전용 폴더)의 절대 경로. 없으면 만들고, `EditedMedia.uri`는 `file://`입니다. 다른 앱과 공유할 때는 호스트의 FileProvider Uri로 바꿉니다. 만들거나 쓸 수 없으면 `OUTPUT_WRITE_FAILED`.
- `fileNamePattern`은 확장자를 뺀 이름이며 `{date}`(`yyyyMMdd`)·`{time}`(`HHmmss`)를 쓸 수 있습니다. 같은 이름이 있으면 `_1`, `_2`를 붙입니다(갤러리는 Android가 이름을 바꿀 수 있음).
- 갤러리·폴더에 저장한 파일은 `FrameKitOutputs.deleteOutput`이 지우지 않습니다(`false`). `ContentResolver.delete`나 `File.delete`로 지웁니다.
- 고르기 시트의 "원본 보내기"(`isOriginal`)는 옮기지 않고 넘긴 원본 그대로 돌려줍니다.

### 다른 앱에 공유

```kotlin
val send = Intent(Intent.ACTION_SEND).apply {
    type = media.mimeType
    putExtra(Intent.EXTRA_STREAM, media.uri)
    clipData = ClipData.newRawUri(null, media.uri)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}
startActivity(Intent.createChooser(send, null))
```

FileProvider는 `files/framekit/exports/`만 노출합니다. 원본이나 세션 파일은 노출되지 않습니다.

## 언어

편집기 문구는 13개 언어를 제공합니다: 한국어·영어·일본어·중국어(간체·번체)·베트남어·태국어·인도네시아어·러시아어·스페인어·포르투갈어(브라질)·프랑스어·독일어. 그 밖의 언어는 영어로 보입니다.

`EditorUiConfig.localeTag`가 `null`이면 기기 언어를, BCP 47 태그(`"ko"`, `"en"`, `"ja"`, `"zh-CN"`, `"zh-TW"`, `"vi"`, `"th"`, `"id"`, `"ru"`, `"es"`, `"pt-BR"`, `"fr"`, `"de"`)면 그 언어를 씁니다. 호스트의 언어 설정은 바뀌지 않습니다.

App Bundle로 배포하면서 `localeTag`를 쓰는 경우 언어별 split 때문에 기기 언어가 아닌 리소스가 설치되지 않을 수 있습니다. 이때는 language split을 끕니다.

```kotlin
android {
    bundle {
        language { enableSplit = false }
    }
}
```

## 분석 이벤트

편집기에서 일어난 일을 앱의 분석 도구로 보낼 수 있습니다. Intent에 콜백을 담을 수 없으므로 프로세스 하나에 받는 곳 하나를 `Application.onCreate`에서 정합니다.

```kotlin
FrameKitEvents.listener = FrameKitEventListener { event ->
    analytics.log(event.type.name.lowercase(), mapOf("editor" to event.editor.name, "tool" to event.toolId, "ms" to event.durationMs))
}
```

| `type` | 함께 오는 값 |
| --- | --- |
| `EDITOR_OPENED` | 원본을 열어 편집할 수 있게 됨. 실행마다 한 번 |
| `TOOL_OPENED`, `TOOL_APPLIED` | `toolId`(도구 이름 소문자, 예: `crop`). 적용은 도구를 닫을 때 편집이 바뀌었으면 보냄 |
| `EXPORT_STARTED` | |
| `EXPORT_FINISHED` | `durationMs`(저장 시작부터, ms), `outputCount` |
| `EXPORT_FAILED` | `errorCode`, `durationMs` |
| `EXPORT_CANCELLED` | `durationMs`. 사용자가 저장을 취소해 편집기로 돌아감 |
| `EDITOR_CANCELLED` / `EDITS_DISCARDED` | 바꾼 것 없이 닫음 / 편집을 버리고 닫음 |

- 사진·영상·움직이는 이미지·음성 편집기(`editor`)가 보냅니다. 음성 편집기는 도구 이벤트가 없습니다.
- `sessionId`는 편집기를 열 때마다 새로 만드는 임의 값이며 화면 회전 뒤에도 같습니다. 글자·파일 이름·경로·Uri 같은 사용자 내용은 담지 않습니다.
- 주 스레드에서 순서대로 부릅니다. 오래 걸리는 일은 다른 스레드로 넘기세요. 받는 쪽이 던진 예외는 편집기에 영향을 주지 않습니다.
- 새 `type`이 더해질 수 있으므로 `when`에는 `else`를 둡니다.

## 화면 회전과 프로세스 종료

- 화면 회전·폴더블 접기/펴기: 편집 상태와 undo 기록이 그대로 유지됩니다.
- Picker가 열려 있는 동안 회전해도 Picker가 두 번 열리지 않습니다.
- 편집기를 열기 전 원본을 살펴보는 중(움직이는 이미지인지, 사진·영상이 섞였는지, 원본 보내기)에 회전하거나 프로세스가 다시 시작돼도 그 단계를 다시 해 이어서 엽니다.
- 결과는 저장이 끝나는 즉시 돌려줍니다. 앱이 백그라운드에 있는 동안 저장이 끝나도 결과가 사라지지 않습니다.
- 카메라 권한을 묻는 창이 떠 있는 동안 회전해도 권한 결과를 받아 카메라를 엽니다. 기기 카메라 앱으로 찍은 문서를 펴는 중에 회전해도 결과를 돌려줍니다.
- 프로세스 종료 후 복귀: 마지막으로 **적용한** 편집을 복원하고 "이전 편집을 복원했습니다" 안내를 띄웁니다.
  - undo/redo 기록과 열려 있던 도구의 미적용 변경은 복원하지 않습니다. 원래 사진과 비교한 변경 여부는 유지되므로 닫을 때 확인을 묻습니다.
  - 원본을 다시 열어 형식·크기·EXIF 방향이 같은지 확인합니다. 다른 이미지로 바뀌었으면 복원하지 않고 처음부터 엽니다.
  - 원본에 접근할 수 없으면 오류 화면을 보여 주고, Picker로 연 경우 "다른 파일 선택"으로 다시 고를 수 있습니다. 같은 이미지를 고르면 그때 복원합니다.
  - 저장 중에 종료됐다면 파일은 만들어지지 않았으며, 다음 실행에서 다시 저장하라고 안내합니다.

### 세션 파일

| 위치 | 내용 |
| --- | --- |
| `files/framekit/sessions/<sessionId>/descriptor.json` | 원본 참조(Uri 또는 파일 경로), 원본 지문, SDK가 받은 권한 여부 |
| `files/framekit/sessions/<sessionId>/project.snapshot` | 마지막으로 적용한 편집 값(JSON) |
| `files/framekit/sessions/<sessionId>/assets/` | 배경 제거 마스크, 사진·로고·피사체 스티커 이미지(긴 변 1280px 이하) |
| `files/framekit/motion-images/<id>/` | 움직이는 이미지 편집기의 사진·로고 스티커 이미지. 편집기가 결과를 보내면 지우고, 남은 것은 7일 뒤 정리 |

- `SavedStateHandle`에는 세션 id만 저장하고 편집 데이터나 이미지는 Bundle에 넣지 않습니다.
- 파일은 임시 이름으로 쓴 뒤 rename하므로 저장 도중 종료돼도 이전 snapshot이 남습니다.
- 편집기가 결과(성공·취소·실패)를 보내면 세션을 바로 지웁니다. 중단된 세션은 7일이 지나면 다음 편집기 실행 때 정리합니다.
- Picker로 고른 `content://` Uri는 가능하면 persistable 읽기 권한을 받아 두었다가 세션이 끝날 때 해제합니다. 편집 중에 붙인 영상·배경 음악도 같습니다. 호스트가 이미 persist한 권한은 받지도, 해제하지도 않습니다.

## 움직이는 이미지

사진 여러 장으로 움직이는 이미지를 만들거나, 이미 움직이는 GIF·WebP를 편집합니다. `framekit`에 포함되어 있고, 따로 쓰려면 `framekit-ui-motion`을 추가합니다.

```kotlin
val motion = registerForActivityResult(MotionEditorContract()) { result ->
    if (result is FrameKitResult.Success) {
        val media = result.output // MP4면 MediaType.VIDEO, GIF·WebP면 MediaType.ANIMATED_IMAGE
    }
}

// 사진을 골라 슬라이드쇼 만들기
motion.launch(MotionEditorRequest(EditorInput.Pick(MediaKind.IMAGE, maxItems = 20)))

// 움직이는 GIF·WebP 하나 편집하기(처음 저장 형식은 GIF)
motion.launch(MotionEditorRequest(EditorInput.UriSource(gifUri), export = MotionExportConfig(format = MotionFormat.GIF)))
```

- 원본이 하나이고 움직이면(프레임이 둘 이상인 GIF, 움직이는 WebP) 그 이미지를 편집하고, 아니면 사진들로 슬라이드쇼를 만듭니다. 슬라이드쇼에 넣은 움직이는 이미지는 첫 프레임만 씁니다.
- 도구(`MotionTool`): 움직임(확대·이동, 사진마다 자동), 전환(페이드·밀기·줌, 시간), 길이(사진당 시간, 또는 움직이는 원본의 구간·속도), 반복(앞으로·부메랑), 화면 비율(원본·1:1·4:5·9:16·16:9, 채우기·맞추기·배경 색), 보정, 필터, 텍스트, 스티커. 텍스트·스티커에는 등장(나타나기·팝·올라오기)이나 반복(통통·흔들기·두근두근) 움직임을 줄 수 있습니다.
- 저장할 때 사용자가 형식과 크기를 고릅니다. `MotionExportConfig.formats`로 고를 수 있는 형식을 정하고 `format`·`size`로 처음 선택값을 정합니다.

| 형식 | 크기(작게·보통·크게, 긴 변) | 특징 |
| --- | --- | --- |
| MP4 | 540·720·1080 px, 30fps | 화질이 가장 좋고 파일이 작음 |
| GIF | 240·360·480 px, 15fps | 거의 모든 곳에서 열림. 프레임마다 256색(순서 디더링) |
| 움직이는 WebP | 360·540·720 px, 20fps | GIF보다 색이 풍부하고 작음 |

- 움직이는 원본은 원본 프레임 간격에 맞춰 저장하고, 원본보다 크게 늘리지 않습니다. 같은 그림이 이어지는 구간(움직임이 없는 사진 등)은 한 프레임으로 합쳐 GIF·WebP 크기를 줄입니다.
- `FrameKitContract`로 사진 한 장을 고르거나 넘겼을 때 그 사진이 움직이면 움직이는 이미지 편집기가 열립니다. 사진 편집기로 열려면 `FrameKitRequest(openAnimatedInMotionEditor = false)`를 씁니다.
- 움직이는 원본은 `MotionEditorConfig.maxAnimationFrames`(기본 300)까지만 읽고, 기기 메모리에 맞춰 프레임 크기를 줄일 수 있습니다. 파일은 100MB까지 엽니다.
- 소리 도구로 배경 음악과 음성(파일 또는 녹음)을 넣습니다. 넣은 소리는 재생 줄 아래 줄에 조각으로 나타나고, 조각을 눌러 나누기·옮기기·양 끝 자르기·반복·볼륨·페이드를 합니다. 소리는 MP4로 저장할 때만 담기며, 소리를 넣고 GIF·WebP를 고르면 저장 화면에서 알려 줍니다.
- 편집할 때마다 편집 내용을 저장해, 프로세스가 끝났다가 돌아와도 이어서 편집합니다("이전 편집을 이어서 불러왔어요").

## 워터마크

사진·영상 편집기의 **워터마크** 도구로 글자 워터마크를 넣습니다. 무늬는 네 가지입니다.

| 무늬(`WatermarkPattern`) | 모양 | 조절 |
| --- | --- | --- |
| `SINGLE` 한 곳 | 아홉 자리 중 한 곳에 하나 | 자리, 크기, 상자 |
| `TILE` 반복 | 화면 전체에 벽돌처럼 엇갈려 반복 | 기울기(−90°..90°), 촘촘함, 크기, 상자 |
| `DIAGONAL` 대각선 | 왼쪽 아래→오른쪽 위로 크게 하나(대각선 길이에 맞춤) | — |
| `BAND` 띠 | 위나 아래에 반투명 띠, 그 위에 글자 | 위·아래, 왼쪽·가운데·오른쪽, 크기 |

공통으로 불투명도, 색, 그림자를 고릅니다. 크기는 출력의 짧은 변에 대한 비율이라 어떤 해상도로 저장해도 같아 보이고, 텍스트·스티커보다 위에 놓입니다. 여러 장 사진은 한 장에서 정하면 모든 사진에 들어가고, 영상은 처음부터 끝까지 들어갑니다. 도구 세션 하나가 실행 취소 한 단계이며, 문구를 비우고 적용하거나 "없애기"를 누르면 워터마크가 빠집니다.

호스트는 `ImageEditorConfig.watermark`·`VideoEditorConfig.watermark`에 `WatermarkConfig`를 넘겨 정합니다.

```kotlin
// 문구와 추천 문구만 주고 사용자가 고르고 꾸미게 하기(도구를 열면 채워져 있음)
val suggested = WatermarkConfig(text = "© MyShop", suggestions = listOf("© MyShop", "@myshop"))

// 열자마자 얹고 사용자가 바꾸거나 지울 수 있게 하기
val applied = WatermarkConfig(text = "@myshop", pattern = WatermarkPattern.SINGLE, position = WatermarkPosition.BOTTOM_END, applyOnOpen = true)

// 바꿀 수 없는 반복 워터마크(도구가 숨겨지고 저장할 때 항상 들어감)
val locked = WatermarkConfig(text = "SAMPLE", pattern = WatermarkPattern.TILE, opacity = 0.35, applyOnOpen = true, locked = true)

editor.launch(FrameKitRequest(EditorInput.Pick(MediaKind.ANY), image = ImageEditorConfig(watermark = locked), video = VideoEditorConfig(watermark = locked)))
```

| `WatermarkConfig` | 기본값 | 내용 |
| --- | --- | --- |
| `text` | `""` | 문구, 한 줄 최대 60자. `applyOnOpen`·`locked`면 필수 |
| `pattern`·`position` | `SINGLE`·`BOTTOM_END` | 무늬와 자리 |
| `sizeRatio` | `0.04` | 글자 높이/짧은 변(0.015..0.2) |
| `opacity` | `0.7` | 0.05..1 |
| `colorArgb` | 흰색 | 글자 색. 밝은 글자는 어두운 그림자·상자, 어두운 글자는 밝은 그림자·상자가 자동으로 붙음 |
| `rotationDegrees`·`density` | `-30`·`1` | 반복 무늬의 기울기(−90..90)와 촘촘함(0.5..2) |
| `background` | `false` | 글자 뒤 둥근 반투명 상자 |
| `applyOnOpen` | `false` | 편집기를 열 때 바로 얹기 |
| `locked` | `false` | 바꾸거나 지울 수 없음. `applyOnOpen = true`가 필요 |
| `suggestions` | 없음 | 도구에 보여 줄 추천 문구(최대 8개) |

- 잠긴 워터마크는 이어 편집(세션 복원)과 상관없이 저장할 때 항상 설정값으로 들어갑니다.
- headless로 저장할 때는 `ImageProject.watermark`·`Timeline.watermark`에 `Watermark`를 넣습니다.
- 움직이는 이미지 편집기는 아직 워터마크를 지원하지 않습니다.

## 영상 타임라인

영상 편집기의 타임라인은 영상·원본 소리·배경 음악·음성·텍스트·가리기를 줄로 나눠 보여 줍니다.

- 영상 클립을 고르면 양 끝에 손잡이가 생기고, 끌면 그 자리에서 자릅니다. 한 번 끌기가 실행 취소 한 단계입니다.
- 원본 소리 줄을 누르면 구간 음소거(손잡이로 구간을 정해 소리 끄기)·되살리기·전체 음소거·볼륨이 나옵니다. 끈 구간은 원본 시간으로 저장되어, 클립을 옮기거나 잘라도 같은 장면의 소리가 꺼져 있습니다.
- 배경 음악·음성은 한 줄에 여러 조각을 둡니다. 빈 줄을 누르면 추가하고, 조각을 고르면 끌어서 옮기거나 양 끝을 끌어 자릅니다. 나누기·반복·삭제·볼륨·페이드인/아웃이 아래에 나옵니다.
- 소리가 있는 줄에는 파형이 그려집니다.

## 음성 편집기

소리 파일을 편집하거나 새로 녹음합니다. `framekit`에 포함되어 있고(`FrameKitContract`에 `MediaKind.AUDIO`), 따로 쓰려면 `framekit-ui-audio`의 `AudioEditorContract`를 씁니다. 녹음하려면 호스트 manifest에 `RECORD_AUDIO`를 선언해야 합니다(아래 [음성 녹음](#음성-녹음)).

```kotlin
// 통합 계약: 녹음하고 편집
editor.launch(FrameKitRequest(EditorInput.Capture(MediaKind.AUDIO)))

// 누르고 말하기 녹음기로만 쓰기(편집 없이 바로 결과)
editor.launch(
    FrameKitRequest(
        EditorInput.Capture(MediaKind.AUDIO),
        audio = AudioEditorConfig(recordMode = RecordMode.HOLD, editAfterRecording = false),
    ),
)

// 호스트 화면 위 아래쪽 시트에서 녹음만 하기
editor.launch(
    FrameKitRequest(
        EditorInput.Capture(MediaKind.AUDIO),
        audio = AudioEditorConfig(editAfterRecording = false, recorderPresentation = RecorderPresentation.SHEET),
    ),
)

// 소리 파일 최대 5개를 골라 이어 붙여 편집
editor.launch(FrameKitRequest(EditorInput.Pick(MediaKind.AUDIO, maxItems = 5)))

// 음성 편집기만 쓰기
val audio = registerForActivityResult(AudioEditorContract()) { result -> /* result.output.mediaType == MediaType.AUDIO */ }
audio.launch(AudioEditorRequest(EditorInput.UriSource(audioUri), export = AudioExportConfig(bitrate = 96_000)))
```

| 설정 | 기본값 | 내용 |
| --- | --- | --- |
| `recordMode` | `BOTH` | `TAP`(눌러 시작·다시 눌러 끝, 잠시 멈춤·이어 녹음), `HOLD`(누르는 동안 녹음, 위로 밀면 고정·왼쪽으로 밀면 취소), `BOTH`(사용자가 고름) |
| `maxRecordingMs` | 10분 | 한 번 녹음 최대 길이(1초..60분). 닿으면 저절로 멈춤 |
| `editAfterRecording` | `true` | `Capture`로 시작했을 때 녹음 후 편집 화면으로 갈지. `false`면 녹음 파일을 바로 돌려줌 |
| `recorderPresentation` | `FULL_SCREEN` | 녹음 화면을 띄우는 방식. `SHEET`면 호스트 화면 위에 아래쪽 시트로 띄움. `Capture(MediaKind.AUDIO)` + `editAfterRecording = false`일 때만 쓰고 그 밖에는 무시(검증 오류 아님) |
| `enabledTools` | 전부 | `RECORD`(재생 위치에 끼워 넣기·겹쳐 넣기), `IMPORT`(파일 더하기), `SPLIT`, `RANGE`(구간 잘라 내기·그 구간만 남기기), `VOLUME`(볼륨·페이드·음량 맞추기), `CLEANUP`(모두 음량 맞추기·무음 구간 줄이기) |
| `maxSourceCount` | 10 | `Pick`·`Multiple`로 한 번에 여는 파일 수(1..20) |
| `allowUndo`/`allowRedo` | `true` | 실행 취소·다시 실행 버튼 |
| `AudioExportConfig.bitrate` | 128 000 | AAC 비트레이트(32 000..320 000 bps) |

- 편집 화면은 위 줄(본 줄)과 아래 줄(겹친 소리)로 나뉩니다. 본 줄은 빈틈 없이 이어지고, 녹음·파일을 끼워 넣으면 뒤가 밀리고 지우면 당겨집니다. 겹친 소리는 끌어서 옮길 수 있습니다.
- 조각을 누르면 양 끝 손잡이로 자르고, 나누기·반복·삭제·볼륨(0~200%)·페이드인/아웃을 합니다. 모든 편집은 실행 취소 한 단계입니다.
- 결과는 AAC(M4A, `audio/mp4`), `MediaType.AUDIO`이며 `width`·`height`는 0입니다.
- 편집할 때마다 편집 내용을 저장해 프로세스가 끝났다가 돌아와도 이어서 편집합니다.
- 편집 화면의 녹음 도구는 아래쪽 시트로 열립니다. 끌어 내리기·바깥 누름·뒤로 가기로 닫으면 진행 중인 녹음은 버립니다.

## 음성 녹음

음성 편집기와 영상·움직이는 이미지 편집기의 소리 도구에서 마이크로 음성을 녹음해 넣을 수 있습니다. SDK는 녹음 권한을 직접 추가하지 않으므로, 녹음을 쓰려면 호스트 manifest에 선언합니다. 선언하지 않으면 녹음 버튼이 숨겨지고 음성은 파일로만 넣습니다.

```xml
<uses-permission android:name="android.permission.RECORD_AUDIO" />
```

- 음성 편집기도 선언하지 않으면 녹음 도구를 숨깁니다. 이때 `Capture(MediaKind.AUDIO)`로 열면 바로 `PERMISSION_DENIED`로, 마이크가 없는 기기면 `UNSUPPORTED_OPERATION`으로 실패합니다.
- 권한은 녹음 버튼을 처음 누를 때 묻습니다. 거부하면 설정에서 허용하라는 안내가 나옵니다.
- 녹음 파일(AAC, m4a)은 `files/framekit/recordings`에 둡니다. 편집을 이어 가는 데 필요해 편집이 끝나도 바로 지우지 않고, 마지막으로 바뀐 지 7일이 지났고 남은 편집 세션이 쓰지 않는 파일을 다음 편집기(영상·움직이는 이미지·음성) 실행 때 정리합니다.
- 한 번에 최대 10분까지 녹음합니다(`maxRecordingMs`).
- `recorderPresentation = RecorderPresentation.SHEET`이면 녹음만 하는 요청을 호스트 화면 위 시트로 띄웁니다. 뒤 화면은 어둡게 비치고, 결과·권한 처리·저장 실패 시 다시 시도는 전체 화면과 같습니다. 끌어 내리기·바깥 누름·뒤로 가기는 모두 닫기이며, 녹음 중이거나 돌려주지 못한 녹음이 있으면 버릴지 묻고 버리면 녹음을 지운 뒤 `Cancelled`를 한 번 돌려줍니다. `FrameKitContract`와 `AudioEditorContract` 모두 같습니다.

## 앱 안 갤러리 (사진·영상 고르기)

`framekit-picker`는 시스템 사진 선택기 대신 쓸 수 있는 갤러리 화면입니다. 앨범별 보기, 고른 순서 번호, 크게 보기(확대·축소), 개수·파일 크기·영상 길이·형식 제한을 지원합니다. 통합 모듈(`framekit`)에 들어 있고, 개별 모듈만 쓴다면 따로 추가합니다.

```kotlin
implementation("com.naurylab:framekit-picker:1.0.0-alpha16")
```

상단 바는 사진이 바 아래로 지나가며 흐리게 비칩니다. 블러는 Android 12 이상에서 그려지고, 그보다 낮은 버전에서는 거의 불투명한 바탕색으로 칠합니다.

### 단독으로 쓰기

```kotlin
val picker = registerForActivityResult(MediaPickerContract()) { result ->
    when (result) {
        is MediaPickerResult.Picked -> result.items.forEach { show(it.uri, it.mimeType, it.durationMs) } // 고른 순서
        MediaPickerResult.Cancelled -> Unit
        is MediaPickerResult.Failed -> showError(result.error.code) // 잘못된 요청: INVALID_CONFIGURATION
    }
}

picker.launch(
    MediaPickerRequest(
        kind = MediaKind.ANY,
        maxItems = 10,
        maxFileSizeBytes = 50L * 1024 * 1024,
        maxVideoDurationMs = 60_000,
        mimeTypes = setOf("image/jpeg", "image/png", "video/*"),
    ),
)
```

- 사진을 누르면 고르고, 칸의 크게 보기 버튼(또는 길게 누르기)으로 크게 봅니다. 크게 보는 화면에서도 고르고 끝낼 수 있습니다.
- 하나만 고르면(`maxItems = 1`) 누르는 즉시 돌려줍니다.
- 제한에 걸리는 항목은 흐리게 보이고, 누르면 이유를 알려 줍니다. 형식이 맞지 않는 항목은 보이지 않습니다.
- `PickedMedia`에는 Uri와 함께 형식·크기·가로세로(회전 반영)·영상 길이가 들어 있습니다.
- 요청이 `validate()`를 통과하지 못하면(`minItems > maxItems`, `kind = AUDIO` 등) 화면을 열지 않고 `Failed(INVALID_CONFIGURATION)`을 돌려줍니다. `style = SYSTEM`도 같습니다.

### 편집기에서

편집기가 원본을 고를 때(`EditorInput.Pick`, 쪽·슬라이드 추가)도 같은 화면이 열립니다. 시스템 선택기를 계속 쓰려면 `EditorUiConfig(picker = PickerStyle.SYSTEM)`으로 둡니다.

### 권한

SDK는 권한을 추가하지 않습니다. 앱 안 갤러리는 호스트가 아래 권한을 선언한 경우에만 열리고, 처음 열 때 권한을 묻습니다.

```xml
<uses-permission android:name="android.permission.READ_MEDIA_IMAGES" />
<uses-permission android:name="android.permission.READ_MEDIA_VIDEO" />
<!-- Android 14 이상에서 "일부만 허용"을 받으려면 -->
<uses-permission android:name="android.permission.READ_MEDIA_VISUAL_USER_SELECTED" />
<uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE" android:maxSdkVersion="32" />
```

- 권한을 선언하지 않았거나 사용자가 거부하면 시스템 사진 선택기가 대신 열립니다. 이때도 크기·길이·형식 제한은 고른 뒤 적용되고, 뺀 개수는 `MediaPickerResult.Picked.skipped`에 들어 있습니다. 시스템 선택기는 최소 개수(`minItems`)를 강제할 수 없어, 걸러 내고 남은 것이 그보다 적으면 `Cancelled`를 돌려줍니다.
- Android 14 이상에서 사용자가 일부만 허용하면 허용한 항목만 보이고, 위쪽 안내에서 더 허용할 수 있습니다. 허용한 항목이 하나도 없을 때도 빈 화면에서 더 허용할 수 있습니다.
- 갤러리를 연 뒤 권한이 없어지면(설정에서 끄고 돌아온 경우 등) 다시 허용, 설정 열기, 시스템 선택기로 고르기를 안내합니다.
- `framekit-picker` 없이 `MediaPickerContract`를 쓰면 시스템 사진 선택기가 열리며, 개수 외의 제한은 적용되지 않습니다.

> **Google Play 정책 주의:** `READ_MEDIA_IMAGES`·`READ_MEDIA_VIDEO`는 사진·영상 전체 접근이 앱의 핵심 기능인 경우에만 쓸 수 있습니다. 해당하지 않는 앱은 권한을 선언하지 말고 시스템 사진 선택기(기본 동작)를 쓰세요.

## 카메라 문서 스캐너

`framekit-scanner`는 카메라 미리보기에서 문서 테두리를 실시간으로 찾아 표시하고, 테두리가 잠시 흔들리지 않으면 자동으로 찍는 문서 스캐너입니다. 여러 쪽을 이어서 찍을 수 있고, 찍은 쪽은 반듯하게 펴서 스캔 보정(컬러·흑백 등)을 적용합니다. 통합 모듈(`framekit`)에 들어 있고, 개별 모듈만 쓴다면 따로 추가합니다.

```kotlin
implementation("com.naurylab:framekit-scanner:1.0.0-alpha16")
```

### FrameKit에서

사진을 찍어 PDF로 저장하는 요청이면 스캐너가 열리고, 찍은 쪽이 PDF 편집기로 넘어갑니다. 한 번에 찍을 수 있는 쪽 수는 `ImageEditorConfig.maxImageCount`와 50 중 작은 값입니다.

```kotlin
editor.launch(FrameKitRequest(EditorInput.Capture(MediaKind.IMAGE), imageExport = ImageExportConfig(format = ImageFormat.PDF)))
```

### 단독으로 쓰기

```kotlin
val scanner = registerForActivityResult(DocumentScanContract()) { result ->
    if (result is FrameKitResult.Success) result.outputs.forEach { show(it.uri) } // 찍은 순서대로 편 쪽(JPEG)
}
scanner.launch(DocumentScanRequest(maxPages = 10, scanMode = ScanMode.GRAYSCALE))
```

- 화면에서 자동 촬영과 플래시를 켜고 끌 수 있고(플래시가 없는 카메라는 플래시 버튼이 보이지 않습니다), 마지막 쪽을 눌러 지우고 다시 찍을 수 있습니다. 지운 직후에는 안내의 실행 취소로 되돌릴 수 있습니다.
- 찍은 쪽이 있을 때 닫기·뒤로 가기를 누르면 버릴지 먼저 묻습니다. 버리면 찍은 쪽을 지우고 `Cancelled`를 돌려줍니다.
- 가로 화면에서는 셔터 등 조작부가 미리보기 옆에 놓입니다.
- 결과 파일은 다른 결과와 같이 앱 내부 저장소에 있으며, 필요 없으면 `FrameKitOutputs.deleteOutput`으로 지웁니다.
- 앱 안 카메라는 호스트가 `CAMERA` 권한을 선언했을 때만 씁니다. 처음 열 때 권한을 묻고, 거부하면 `PERMISSION_DENIED`로 실패합니다(권한을 선언한 앱은 기기 카메라 앱도 열 수 없습니다). 선언하지 않은 앱은 기기 카메라 앱으로 한 장을 찍어 같은 방식으로 펴서 돌려줍니다.
- 권한 창이 떠 있는 동안 회전해도 권한을 두 번 묻지 않습니다.
- 찍는 도중 앱이 백그라운드에서 종료돼도 돌아오면 찍은 쪽과 자동 촬영 설정이 그대로 남아 있습니다.

## 배경 제거 선택 모듈

```kotlin
implementation(project(":framekit-segmentation"))
```

- 추가하면 manifest meta-data로 편집기가 구현을 찾아 "배경 제거" 도구를 보여 줍니다. 모듈이 없으면 도구는 숨겨지고 `ImageProcessor.canRemoveBackground`는 `false`입니다.
- 피사체 분할은 Google Play 서비스의 ML Kit으로 **기기 안에서** 수행됩니다. 사진을 서버로 보내지 않습니다.
- 모델은 Play 서비스가 내려받습니다. 아직 없으면 배경 제거 도구가 이유(기기 안에서 처리, 한 번만 받음)와 데이터 사용 안내를 보여 주고, 사용자가 동의하면 받습니다. 모바일 데이터에 연결되어 있으면 경고를 더 눈에 띄게 보여 줍니다.
- 받는 동안 패널과 사진 위에 진행률을 보여 주고, 다른 편집은 계속할 수 있습니다. 다 받으면 바로 배경을 지웁니다. 앱이 중간에 끝나도 Play 서비스는 계속 받으며, 다음에 도구를 열면 진행 상황을 이어서 보여 줍니다.
- 직접 다루려면 `BackgroundRemover.modelState()`와 `downloadModel()`(`OnDeviceModelState`)을 씁니다. headless에서 모델이 없으면 `UNSUPPORTED_OPERATION`이 반환됩니다.
- Play 서비스가 없는 기기(일부 중국향 기기 등)에서는 사용할 수 없습니다.
- 모델은 앱과 다른 프로세스(`:framekit_segmentation`)에서 돕니다. 배경을 지우는 동안 그 프로세스가 죽어도 편집기는 살아 있고, 한 번이면 실패로 알려 다시 시도할 수 있습니다. 연달아 두 번 죽으면(아래 알려진 문제) "이 기기에서는 배경 제거를 사용할 수 없습니다"가 나타나며, 그 뒤로는 도구를 숨기고 `BackgroundRemover.isAvailable`·`ImageProcessor.canRemoveBackground`가 `false`가 됩니다. 앱이나 OS를 업데이트하면 다시 시도합니다. 모델을 확인하거나 받는 중에 프로세스가 끝난 것(백그라운드에서 메모리 회수 등)은 받기 실패로만 보고 막지 않습니다.
- 글자 인식(`framekit-ocr`)도 같은 방식으로 `:framekit_ocr` 프로세스에서 돕니다. 인식 중에 프로세스가 연달아 두 번 죽으면 인식을 건너뛰고(PDF는 이미지만 담고 `TEXT_RECOGNITION_SKIPPED` 경고) 그 뒤로는 `TextRecognizer.isAvailable`이 `false`입니다.
- 분리 프로세스도 호스트의 `Application.onCreate`를 거칩니다. 그곳에서 하는 무거운 초기화(분석 SDK 등)는 기본 프로세스에서만 하도록 프로세스 이름을 확인하세요.
- ML Kit 의존성이 `INTERNET`, `ACCESS_NETWORK_STATE` 권한을 merge합니다. 앱 정책상 제거해야 한다면 호스트 manifest에서 직접 제거할 수 있지만, Play 서비스 동작은 직접 확인해야 합니다.

```xml
<uses-permission android:name="android.permission.INTERNET" tools:node="remove" />
```

- JPEG로 저장하면 제거된 배경은 `jpegBackgroundArgb` 색으로 채워집니다. 투명하게 남기려면 PNG나 WEBP를 쓰세요.

## 글자 인식(OCR) 선택 모듈

```kotlin
implementation("com.naurylab:framekit-ocr:1.0.0-alpha16")
```

- 추가하면 PDF로 저장할 때 쪽마다 글자를 인식해 **보이지 않는 글자 레이어**를 겹칩니다. PDF 뷰어에서 검색·선택·복사가 되고, 이미지는 그대로 보입니다. `PdfOptions.recognizeText = false`로 끌 수 있습니다.
- ML Kit 한국어 모델을 쓰며 영어·숫자도 함께 인식합니다. **기기 안에서** 처리하고 사진을 서버로 보내지 않습니다.
- 모델은 첫 사용 때 Play 서비스가 내려받습니다. 받는 중에 저장하면 그 쪽은 이미지만 들어가고 결과에 `TEXT_RECOGNITION_SKIPPED` 경고가 붙습니다.
- Play 서비스가 없는 기기에서는 사용할 수 없고, ML Kit 의존성이 `INTERNET`, `ACCESS_NETWORK_STATE` 권한을 merge합니다.

### ML Kit 모델 미리 받기

배경 제거·글자 인식 모델을 앱 설치 때 받아 두려면 호스트 manifest에 쓰는 모듈만 적습니다. 두 모듈 모두 쓰면 쉼표로 함께 적습니다. SDK는 이 값을 넣지 않습니다(두 모듈이 같은 키를 써서 merge가 충돌하기 때문).

```xml
<application>
    <meta-data
        android:name="com.google.mlkit.vision.DEPENDENCIES"
        android:value="subject_segment,ocr_korean" />
</application>
```

### 알려진 문제: Apple 실리콘 Mac의 arm64 에뮬레이터

일부 arm64 에뮬레이터(Apple 실리콘 호스트)에서는 ML Kit 모델의 네이티브 코드가 `SIGILL`로 프로세스를 종료시킵니다. 실기기(Galaxy Z Fold7)에서는 정상 동작을 확인했습니다. 배경 제거와 글자 인식은 분리 프로세스에서 돌아 앱은 종료되지 않고, 배경 제거 도구는 숨겨지며 PDF 글자 레이어는 건너뜁니다.

## 얼굴 찾기 선택 모듈

```kotlin
implementation("com.naurylab:framekit-faces:1.0.0-alpha16")
```

- 추가하면 manifest meta-data로 사진 편집기가 구현을 찾아 가리기 도구에 "얼굴 찾기"를 보여 줍니다([얼굴 자동 가리기](configuration.md#얼굴-자동-가리기)). 모듈이 없으면 단추가 숨겨지고 `FaceDetectors.find(context)`가 `null`입니다.
- ML Kit 얼굴 감지(`com.google.mlkit:face-detection`)를 쓰며 모델이 앱에 들어 있습니다. 내려받기가 없고 Google Play 서비스·인터넷 없이도 동작합니다. 앱 크기가 ABI마다 몇 MB 늘어납니다.
- **기기 안에서** 얼굴 상자만 찾습니다. 누구인지 알아보지 않고 사진을 서버로 보내지 않습니다. 권한을 추가하지 않습니다.
- 배경 제거·글자 인식처럼 앱과 다른 프로세스(`:framekit_faces`)에서 돕니다. 찾는 동안 그 프로세스가 죽으면 편집기는 살아 있고 "얼굴을 찾을 수 없었어요"를 띄우며, 연달아 두 번 죽으면 그 뒤로는 단추를 숨기고 `FaceDetector.isAvailable`이 `false`입니다. 앱이나 OS를 업데이트하면 다시 시도합니다.
- 다른 감지기를 쓰려면 `FaceDetector`를 구현하고 application meta-data `com.naury.framekit.FACE_DETECTOR`에 `(Context)` 생성자가 있는 클래스 이름을 넣습니다(R8에서 생성자를 keep).

## R8

SDK 모듈은 reflection을 쓰지 않으므로 별도 keep 규칙이 필요 없습니다. Parcelable request/result는 AGP 기본 규칙으로 유지됩니다.
