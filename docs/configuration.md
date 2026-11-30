# Android 설정

`ImageEditorRequest`, `VideoEditorRequest`, `MotionEditorRequest`, `AudioEditorRequest`, `FrameKitRequest`의 모든 옵션입니다(Android). iOS 설정은 [iOS 연동 가이드](ios.md#설정)를 보세요. 잘못된 값은 기본값으로 바꾸지 않고 `INVALID_CONFIGURATION`으로 거부합니다. 실행 전에 `request.validate()`로 미리 확인할 수 있습니다.

```kotlin
ImageEditorRequest(
    input = EditorInput.Pick(),
    config = ImageEditorConfig(),
    export = ImageExportConfig(),
    ui = EditorUiConfig(),
    output = OutputTarget.AppFile,
)
```

## input: EditorInput

| 값 | 설명 |
| --- | --- |
| `UriSource(uri)` | 읽기 권한이 있는 Uri |
| `FileSource(absolutePath)` | 호스트 앱 내부 파일 |
| `Multiple(items)` | 여러 원본. 항목은 `UriSource`/`FileSource`만, 1개 이상 |
| `Pick(kind = MediaKind.IMAGE, maxItems = 1)` | 고르는 화면(`framekit-picker`가 있으면 앱 안 갤러리, 없으면 시스템 사진 선택기). 이미지 편집기는 `IMAGE`만 허용. `maxItems` 1..100 |
| `Capture(kind)` | 카메라 앱으로 촬영 후 편집. `IMAGE`·`VIDEO`만(`ANY` 불가). 통합 계약·음성 편집기는 `AUDIO`(SDK 녹음 화면) |

진입점별 예시와 카메라 권한 규칙은 [Android 연동 가이드](integration.md#입력)을 보세요.

## config: ImageEditorConfig

| 옵션 | 기본값 | 범위·규칙 |
| --- | --- | --- |
| `enabledTools` | `ImageTool.defaults`(전체) | 빠진 도구는 숨기고 해당 편집 요청도 거부. 빈 집합이면 미리보기와 저장만 가능. 레일 순서는 집합 순서 |
| `allowUndo` | `true` | |
| `allowRedo` | `true` | `allowUndo = false`이면서 `true`이면 오류 |
| `maxImageCount` | `20` | 한 번에 편집하는 사진 수, 1..100. 2 이상이면 쪽 목록(추가·순서 변경·삭제)이 나타남 |
| `watermark` | `null` | 호스트 워터마크(`WatermarkConfig`). 미리 채울 문구·추천 문구, 열 때 바로 얹기, 잠금. [Android 연동 가이드](integration.md#워터마크) 참고 |
| `initialTool` | `null` | 사진을 연 뒤 바로 열 도구. `enabledTools`에 있어야 하고 잠긴 `WATERMARK`는 안 됨. 기기에서 쓸 수 없는 `CUTOUT`이면 열지 않음. 여러 장이면 첫 사진에서 한 번만 |
| `crop` | `CropConfig()` | 자르기 제약. 아래 [자르기 제약](#자르기-제약) |
| `toolOptions` | `ToolOptions()` | 텍스트 길이·오버레이 수·색 견본. 아래 [도구 한도](#도구-한도) |

도구:

| 도구 | 포함 기능 |
| --- | --- |
| `CROP` | 비율 선택(자유, 원본, 1:1, 4:3, 3:4, 16:9, 9:16, 3:2, 2:3, 직접 입력), 핸들 드래그, 이동. `crop`으로 비율·최소 크기를 제한 |
| `ROTATE` | 90° 회전, 좌우·상하 반전, 수평 맞추기 -45°..45° |
| `ADJUST` | 보정 12종(슬라이더 -100..100 또는 0..100)과 "자동". 자동은 사진 밝기 분포로 노출·대비·밝은 영역·어두운 영역·채도·색온도·색조를 정해 undo 한 단계로 넣고, 슬라이더로 이어서 고칠 수 있음. 이미 고른 사진은 거의 바뀌지 않음 |
| `FILTER` | 템플릿·필터 프리셋과 강도 |
| `TEXT` | 텍스트 추가·편집. 위쪽 스타일 줄에서 프리셋(내장 + `catalog.textStyles`)을 누르면 모양이 한 번에 바뀌고 그 뒤로 평소처럼 고칠 수 있음(사진·영상·움직이는 이미지 공통) |
| `STICKER` | 표준 이모지 스티커와 사진·로고 스티커. "사진 추가"로 기기의 사진을 골라 옮기고 크기·회전을 바꿀 수 있음([사진·로고 스티커](#사진로고-스티커)). 배경 제거 뒤 "스티커로 쓰기"로 만든 피사체도 이 패널 맨 앞에 보이며 어느 쪽에든 붙일 수 있음 |
| `DRAW` | 펜·마커·형광펜·지우개 |
| `PRIVACY` | 모자이크·블러. `framekit-faces`가 있으면 "얼굴 찾기"로 찾은 얼굴마다 지금 설정(모자이크·블러, 강도, 사각형이 아니면 원)의 마스크를 놓음. 찾은 마스크 전체가 undo 한 단계이고, 손으로 그린 마스크와 같이 저장·복원됨 |
| `DOCUMENT` | 문서 보정(스캔). 사진을 열 때 문서로 판별되면 툴바에 나타나고 "문서가 감지됐어요" 제안을 띄움(일반 사진에서는 숨김). PDF로 저장할 때는 감지 여부와 상관없이 툴바 맨 앞에 나오고, 여러 쪽이면 "모든 쪽 스캔"으로 남은 쪽을 한 번에 폄(문서를 찾지 못한 쪽은 그대로 둠). 네 모서리를 자동으로 찾고(직접 맞출 수 있음, 돋보기 표시) 반듯하게 편 뒤 스캔 보정(컬러·흑백·선명한 흑백·원래 색)을 적용. 펴낸 이미지가 그 쪽의 새 원본이 되고 보정·필터는 이어짐. `framekit-ocr`이 있으면 인식한 글자를 보여 주고 복사할 수 있음. "원본으로"로 되돌림 |
| `CUTOUT` | 배경 제거. `framekit-segmentation`이 있을 때만 표시. 지운 뒤 "스티커로 쓰기"는 피사체를 둘레로 잘라(90° 회전·반전 반영) 스티커 패널 맨 앞에 넣고 스티커 도구를 엶. `STICKER`가 꺼져 있으면 숨김 |
| `WATERMARK` | 글자 워터마크 |
| `CANVAS` | 틀. 사진을 자르지 않고 원본·1:1·4:5·9:16·16:9 비율의 바탕 안에 맞춰 넣고, 둘레를 색이나 흐린 사진으로 채움. 여백 0..30(바탕 짧은 변 대비 %). 저장 크기는 바탕 크기(사진을 줄이지 않는 크기를 `export` 한도 안으로). 텍스트·스티커·그리기·가리기는 사진 영역 기준, 워터마크는 바탕 전체 기준. 기본으로 켜져 있음 |

자르기·회전·텍스트·틀·워터마크는 도구를 열고 적용할 때까지의 모든 변경이 undo 한 단계입니다. 보정·필터·스티커·그리기·가리기는 바로 반영되며, 슬라이더 드래그 1회·선택 1회·획 1개·도형 1개(그리기와 옮기기·모양 바꾸기 각각)·마스크 1개가 각각 한 단계입니다. undo 기록은 최대 50단계이며 이미지(Bitmap)가 아닌 편집 값만 저장합니다.

### 자르기 제약

`ImageEditorConfig.crop: CropConfig`. 프로필 사진처럼 결과 모양이 정해진 흐름에 씁니다.

| 옵션 | 기본값 | 범위·규칙 |
| --- | --- | --- |
| `aspects` | `CropAspect.presets` | 칩에 보일 비율(`Free`, `Original`, `Fixed(w, h)`), 1..16개, 중복 불가, `Fixed`는 1..9999. 하나뿐이면 칩 줄을 숨김. `Free`가 있을 때만 "직접 입력"이 보임 |
| `circleGuide` | `false` | 자르기 틀 안에 원 안내선. 결과는 사각형 그대로이고 원으로 오리는 것은 호스트 몫. `true`면 `aspects`가 1:1 하나여야 함 |
| `minWidthPx` | `0` | 자르기 영역 최소 너비(원본 px), 0..16384. 손잡이와 수평 맞추기가 이 크기에서 멈춤 |
| `minHeightPx` | `0` | 자르기 영역 최소 높이(원본 px), 0..16384 |

- `aspects`에 `Free`가 없으면 결과는 늘 목록의 비율입니다. 사진을 열 때 첫 비율의 가장 큰 가운데 자르기로 시작하고(원본 비율이 목록에 있으면 그대로), 자르기 도구를 열지 않고 저장해도 같습니다. 회전 도구로 90° 돌려도 비율을 유지합니다.
- 원본(또는 첫 비율의 가장 큰 자르기)이 최소 크기를 채우지 못하면 편집기는 오류 화면을 보이고 `SOURCE_TOO_SMALL`(`CHOOSE_ANOTHER_SOURCE`)로 끝납니다.
- `export.maxWidth`·`maxHeight`·`maxOutputPixels`가 최소 크기보다 작으면 `INVALID_CONFIGURATION`입니다. 저장 크기는 자르기 영역을 늘리지 않으므로 결과는 최소 크기 이상입니다(틀을 켜면 바탕 크기).
- 영상 편집기는 `VideoEditorConfig.crop`으로 같은 제약을 씁니다([영상 자르기 제약](#영상-자르기-제약)).

```kotlin
// 1:1 프로필 사진, 자르기부터 시작, 최소 400×400 px
ImageEditorConfig(
    enabledTools = setOf(ImageTool.CROP, ImageTool.ROTATE, ImageTool.ADJUST, ImageTool.FILTER),
    initialTool = ImageTool.CROP,
    crop = CropConfig(aspects = listOf(CropAspect.Fixed(1, 1)), circleGuide = true, minWidthPx = 400, minHeightPx = 400),
)
```

### 도구 한도

`ImageEditorConfig.toolOptions: ToolOptions`. `null`이면 SDK 기본 동작입니다.

| 옵션 | 기본값 | 범위·규칙 |
| --- | --- | --- |
| `maxTextLength` | `null` | 텍스트 하나의 최대 글자 수(UTF-16 문자), 1..2000. 넘게 입력하면 잘림 |
| `maxOverlayCount` | `null` | 사진 하나의 텍스트·스티커·도형 수 합, 1..200. 다 차면 추가·복제하지 않고 안내를 띄움. 그리기 획·가리기는 세지 않음 |
| `colorSwatches` | `null` | 텍스트·그리기 색 견본(0xAARRGGBB, 알파는 무시), 1..24개, 중복 불가. 새 텍스트와 펜은 첫 색으로 시작 |

### 사진·로고 스티커

- 사진·영상·움직이는 이미지 편집기의 스티커 패널 "사진 추가"는 원본 고르기와 같은 화면(`framekit-picker`가 있으면 앱 안 갤러리, 없으면 시스템 사진 선택기)을 엽니다. 시스템 사진 선택기는 권한이 필요 없습니다. `STICKER`를 빼면 함께 숨겨집니다.
- 고른 이미지는 방향을 바로잡고 긴 변 1280px 이하로 줄여 편집 세션 폴더에 복사합니다(투명한 부분이 있으면 PNG, 없으면 JPEG). 원본 권한이 사라져도 실행 취소·세션 복원·저장에 그대로 쓰입니다. 이미지가 아니거나 읽지 못하면 안내만 띄웁니다.
- 처음 크기는 캔버스 너비의 40%이고, 세로로 긴 이미지는 높이가 캔버스 절반을 넘지 않게 줄입니다. 영상·움직이는 이미지에서는 다른 스티커처럼 재생 위치부터 보입니다.
- 사진 편집기의 스티커 수는 이모지 스티커와 함께 `toolOptions.maxOverlayCount`에 들어갑니다.
- 영상 편집기는 세션을 만들 수 없는 입력이면 "사진 추가"를 숨깁니다.
- 프로젝트에는 `ImageOverlay.Sticker`로 남고 `assetId`는 `image:<에셋 파일 id>`(`StickerCatalog.imageAssetId`) 형식입니다.

### 피사체 스티커

배경 제거 도구에서 배경을 지운 뒤 "스티커로 쓰기"를 누르면 피사체 둘레로 자른 이미지를 만들어 스티커 패널 맨 앞 줄에 넣고 스티커 도구를 엽니다. 편집 내용은 바뀌지 않습니다. 줄의 피사체를 누르면 지금 사진에 스티커로 붙고, 여러 장 편집이면 다른 사진으로 옮겨 붙일 수도 있습니다(그 사진의 세션으로 복사). 90° 회전·반전은 사진과 같게 맞추고 수평 맞추기·색 보정은 넣지 않습니다. 피사체를 만든 사진을 빼면 줄에서도 빠집니다.

### 얼굴 자동 가리기

`framekit-faces`([통합 문서](integration.md#얼굴-찾기-선택-모듈))가 있으면 가리기 도구에 "얼굴 찾기"가 보입니다. 미리보기 크기의 사진에서 얼굴을 찾아, 얼굴마다 상자를 좌우 20%·위 35%·아래 15% 넓힌 뒤 지금 회전·반전·수평·자르기에 맞춰 마스크를 놓습니다. 자르기 밖에 거의 다 걸친 얼굴은 뺍니다. 찾은 마스크 전체가 undo 한 단계이며 손으로 그린 마스크와 똑같이 저장·복원됩니다. 얼굴이 없으면 "얼굴을 찾지 못했어요"를 띄웁니다. 작게 찍힌 얼굴이나 옆얼굴은 놓칠 수 있으니 결과를 확인하도록 안내하세요. 영상의 얼굴 따라가기는 없습니다.

## export: ImageExportConfig

| 옵션 | 기본값 | 단위·범위 |
| --- | --- | --- |
| `format` | `JPEG` | `JPEG`, `PNG`, `WEBP_LOSSY`, `WEBP_LOSSLESS`(API 30+), `PDF` |
| `quality` | `92` | JPEG·손실 WEBP 품질 0..100. PNG·무손실 WEBP에는 적용되지 않음 |
| `maxWidth` | `null` | 출력 폭 상한(px), 양수 |
| `maxHeight` | `null` | 출력 높이 상한(px), 양수 |
| `maxOutputPixels` | `16_000_000` | `width × height` 상한, 양수 |
| `metadataPolicy` | `SAFE` | `SAFE`, `NONE`, `ALL` |
| `jpegBackgroundArgb` | `0xFF000000` | JPEG에서 투명 영역을 채울 색 |
| `pdf` | `PdfOptions()` | `format = PDF`일 때 쪽 설정. 아래 표 |

### PDF

`format = ImageFormat.PDF`이면 편집한 사진을 PDF 문서로 저장합니다. 사진 한 장이면 1쪽, 여러 장이면 쪽 목록 순서대로 쪽이 됩니다. 결과 `EditedMedia`의 `mediaType`은 `DOCUMENT`, `mimeType`은 `application/pdf`, `pageCount`는 쪽 수입니다.

| `PdfOptions` | 기본값 | 단위·범위 |
| --- | --- | --- |
| `pageSize` | `A4` | `A4`, `A5`, `LETTER`, `LEGAL`, `FIT_IMAGE`(사진 크기에 맞춘 쪽) |
| `orientation` | `AUTO` | `AUTO`(사진이 가로로 길면 가로 쪽), `PORTRAIT`, `LANDSCAPE` |
| `marginMm` | `10.0` | 네 변 여백(mm), 0..50 |
| `dpi` | `200` | 쪽에 넣는 해상도, 72..600. 원본보다 키우지 않음 |
| `backgroundArgb` | 흰색 | 여백과 투명 영역 색 |
| `combinePages` | `true` | `false`면 사진마다 PDF 한 개(`Success.outputs`에 여러 개) |
| `recognizeText` | `true` | `framekit-ocr` 모듈이 있으면 쪽마다 글자를 인식해 보이지 않는 글자 레이어를 넣음(검색·복사 가능) |

- 쪽 이미지는 JPEG(`quality` 적용)로 넣습니다. 쪽마다 디코딩·인코딩한 뒤 바로 파일에 써서 쪽 수가 많아도 메모리가 늘지 않습니다.
- 문서를 비스듬히 찍었으면 편집기의 **문서 보정**(`ImageTool.DOCUMENT`)으로 네 모서리를 맞춰 반듯하게 편 뒤(여러 쪽은 "모든 쪽 스캔"), 필터의 `문서`(밝고 선명하게)·`문서 흑백` 프리셋을 함께 쓰면 좋습니다.
- 메타데이터 정책은 PDF에 적용되지 않습니다. PDF에는 EXIF를 쓰지 않고 제작 프로그램 이름만 기록합니다.

- 출력 크기는 자른 영역의 원본 픽셀 크기에서 시작해 상한에 맞게 비율을 유지하며 줄입니다. **확대하지 않습니다.**
- 기기 메모리 예산(앱 memory class 기준)을 넘으면 `INSUFFICIENT_MEMORY`로 실패하며, 사용자 동의 없이 해상도를 낮추지 않습니다.
- `SAFE`는 촬영 시각(DateTimeOriginal 등)과 카메라 설정(제조사, 모델, 노출, 조리개, ISO, 초점 거리, 플래시, 화이트밸런스)만 복사합니다. GPS, 소유자, 일련번호, 주석, 원본 썸네일은 복사하지 않고, orientation은 normal로, 크기는 새 값으로 기록합니다. PNG에는 메타데이터를 쓰지 않습니다.
- `NONE`은 메타데이터를 쓰지 않습니다.
- `ALL`은 사용자가 명시적으로 원할 때만 쓰세요. 위치·작성자·일련번호까지 복사합니다. 방향·크기·썸네일은 이 경우에도 새로 씁니다.
- 무손실 WEBP는 API 30 미만에서 손실 압축으로 바꾸지 않고 `UNSUPPORTED_FORMAT`을 반환합니다.

> 문서의 초기 설계에서는 `maxOutputPixels`를 편집기 설정에 두었지만, UI 없이 export하는 경우에도 같은 제한이 필요해 `ImageExportConfig`로 옮겼습니다.

## ui: EditorUiConfig

| 옵션 | 기본값 | 범위·규칙 |
| --- | --- | --- |
| `themeMode` | `DARK` | `DARK`, `LIGHT`, `SYSTEM` |
| `primaryArgb` | `null` (`#635BFF`) | 프라이머리(브랜드) 색, ARGB Int. 저장 버튼·선택된 칩과 도구·슬라이더·자르기 핸들·체크 표시에 쓰임 |
| `cornerRadiusDp` | `14` | 0..32 |
| `showExportProgress` | `true` | `false`이면 단계 대신 "저장하는 중"만 표시 |
| `enableHaptics` | `true` | 시스템 햅틱 설정은 항상 존중 |
| `localeTag` | `null` | BCP 47 태그(`ko`, `en`, `ja`, `zh-CN`, `zh-TW`, `vi`, `th`, `id`, `ru`, `es`, `pt-BR`, `fr`, `de`). `null`은 기기 언어, 제공하지 않는 언어는 영어. 빈 문자열은 오류 |
| `palette` | `null` | `EditorPalette`. 배경·패널·강조 패널·글자·보조 글자·캔버스 여백·프라이머리 색 위 글자 색(ARGB)을 바꿈. `null`인 항목은 테마 기본값 |
| `uiFontId` | `null` | 편집기 문구 폰트. `catalog.fonts`에 있는 id여야 함 |
| `picker` | `AUTO` | 원본을 고르는 화면. `AUTO`: `framekit-picker`가 있고 사진 읽기 권한을 선언했으면 앱 안 갤러리, 아니면 시스템 사진 선택기. `SYSTEM`: 항상 시스템 사진 선택기 |

기본 다크 팔레트: background `#0D0D0E`, surface `#171719`, raised `#242428`, foreground `#FFFFFF`, foregroundMuted `#A1A1AA`, primary `#635BFF`, onPrimary 자동(기본 색에서는 `#FFFFFF`).

### 프라이머리 색

호스트 앱의 브랜드 색을 그대로 넘기면 됩니다. 리소스 색은 `ContextCompat.getColor(context, R.color.brand)`로 ARGB를 얻어 넘깁니다.

```kotlin
FrameKitRequest(
    input = EditorInput.Pick(MediaKind.ANY),
    ui = EditorUiConfig(primaryArgb = ContextCompat.getColor(context, R.color.brand_primary)),
)
```

- 저장 버튼처럼 프라이머리 색을 배경으로 쓰는 곳의 글자색은 `palette.onPrimaryArgb`를 주지 않으면 흰색·검정 중 명암비가 높은 쪽을 자동으로 고릅니다. 노랑 같은 밝은 색도 글자가 보입니다. 같은 계산은 `EditorPalette.readableOn(argb)`로 쓸 수 있습니다.
- 다크·라이트 테마 모두 같은 프라이머리 색을 씁니다.

`EditorPalette.contrastWarnings(base, primaryArgb)`는 다음 조합을 알려 줍니다.

- 글자·배경 명암비가 WCAG 기준(본문 4.5:1, 보조 글자·프라이머리 색 위 글자 3:1)보다 낮은 조합
- 프라이머리 색이 패널 색과 너무 비슷해(1.5:1 미만) 선택 표시가 잘 안 보이는 경우

편집기는 경고가 있어도 그대로 쓰므로 호스트가 확인하세요. Showcase Playground가 고른 색에 대해 이 경고를 보여 줍니다.

## catalog: EditorCatalog

세 request(`ImageEditorRequest`, `VideoEditorRequest`, `FrameKitRequest`)와 headless 처리기(`ImageProcessor`, `VideoProcessor`)가 같은 카탈로그를 받습니다.

```kotlin
EditorCatalog(
    filters = listOf(CustomFilter("brand-warm", "Warm", temperature = 0.4, saturation = 0.1, fade = 0.05)),
    stickers = listOf(CustomSticker("logo", "Logo", CatalogFile.Asset("stickers/logo.png"))),
    fonts = listOf(CustomFont("brand", "Brand", CatalogFile.Asset("fonts/brand.ttf"))),
    textStyles = listOf(
        CustomTextStyle("brand-badge", "Badge", TextStyleSpec(fontId = "brand", colorArgb = 0xFFFFFFFF.toInt(), background = BackgroundSpec(0xFF635BFF.toInt()))),
    ),
    showDefaultFilters = true,
    showDefaultStickers = true,
    showDefaultFonts = true,
    showDefaultTextStyles = true,
)
```

| 항목 | 규칙 |
| --- | --- |
| id | `a-z 0-9 . _ -` 1..64자, 종류 안에서 중복 불가, 내장 필터·폰트 id와 겹치면 안 됨. 프로젝트·세션에는 id만 저장되므로 앱 버전이 바뀌어도 같은 항목을 가리켜야 함 |
| label | 화면에 그대로 표시. 빈 문자열 불가. 언어별 문구는 호스트가 고른 값으로 넘김 |
| 개수 | 필터·스티커 각 200개, 폰트 20개, 텍스트 스타일 50개까지 |
| `CustomFilter` | 색온도·색조·밝기·대비·채도 `-1..1`, 어두운/밝은 영역 색 이동 RGB 각 `-0.2..0.2`, 페이드 `0..1`. 내장 필터와 같은 수식으로 사진·영상에 같은 색을 냄. 값을 바꾸면 `version`을 올림 |
| `CustomSticker` | PNG·WEBP 등 투명 이미지. 긴 변 512px로 줄여 읽고 이미지 비율대로 표시. 에셋 id는 `StickerCatalog.assetId(id)` (`sticker:<id>`) |
| `CustomFont` | TTF·OTF. 텍스트 도구 폰트 목록 끝에 붙음 |
| `CustomTextStyle` | 텍스트 도구 스타일 줄의 내장 프리셋 뒤에 붙음. 누르면 `style`의 글꼴·색·정렬·자간·외곽선·그림자·배경을 한 번에 적용하고 글자 크기·줄바꿈 너비·행간은 그대로 둠. `fontId`는 내장 폰트나 같은 카탈로그의 `fonts` id, 꾸밈 크기(캔버스 높이 비율)는 `0..0.05`, 자간 `-0.1..0.5`em. id는 내장 프리셋(`classic`·`outline`·`label`·`caption`·`highlight`·`neon`·`elegant`·`mono`)과 겹치면 안 됨 |
| `CatalogFile` | `Asset(path)`(앱 assets), `LocalFile(absolutePath)`(앱 내부 파일), `UriFile(uri)`(호스트가 읽을 수 있는 `content://`·`android.resource://`) |
| `showDefault*` | `false`이면 내장 필터(원본은 유지)·이모지 스티커·내장 폰트(기본 산세리프만 유지)·내장 텍스트 스타일을 숨김. 내장 폰트만 숨기면 내장 스타일의 글꼴은 기본 산세리프로 바뀜 |

- 편집기는 시작할 때와 Activity가 다시 만들어질 때마다 카탈로그를 다시 등록합니다. 파일은 편집이 끝날 때까지 같은 위치에 있어야 합니다.
- 읽지 못한 스티커 이미지는 그리지 않고, 폰트는 기본 폰트로 대신합니다. 앱을 멈추지 않습니다.
- 카탈로그는 프로세스 전체에 하나만 등록됩니다. 서로 다른 카탈로그로 편집기 두 개를 동시에 띄우지 마세요.

## VideoEditorRequest

```kotlin
VideoEditorRequest(
    input = EditorInput.Pick(MediaKind.VIDEO),
    config = VideoEditorConfig(),
    export = VideoExportConfig(),
    ui = EditorUiConfig(),
    output = OutputTarget.AppFile,
)
```

`input`이 `Pick`·`Capture`이면 `kind`는 `VIDEO`여야 합니다. `Multiple`이면 고른 순서대로 클립을 이어 붙입니다.

`project`(기본 `null`)에 이전 결과의 `EditedProject`를 넘기면 그 편집 상태로 엽니다. 사진 편집기(`ImageEditorRequest.project`)와 통합 계약(`FrameKitRequest.project`)도 같습니다. `input`은 같은 수의 `UriSource`·`FileSource`(또는 `Multiple`)여야 하며, 어기거나 다른 편집기의 내용이면 `INVALID_CONFIGURATION`입니다. 자세한 동작은 [연동 가이드](integration.md#다시-편집)를 보세요.

### config: VideoEditorConfig

| 옵션 | 기본값 | 단위·범위·규칙 |
| --- | --- | --- |
| `enabledTools` | 전체 14종 | 빠진 도구는 숨김. 빈 집합이면 미리보기와 저장만 가능 |
| `allowUndo` / `allowRedo` | `true` | 이미지와 같은 규칙 |
| `minClipDurationUs` | `1_000_000` (1초) | 출력 시간 기준 최소 길이(µs). 100_000 이상 |
| `maxTimelineDurationUs` | `600_000_000` (10분) | 출력 시간 기준 전체 최대 길이(µs). `minClipDurationUs` 이상, 1시간 이하. 더 긴 원본은 앞부분만 남긴 채로 열림 |
| `maxClipCount` | `10` | 클립 수 상한, 1..20. 2 이상이면 타임라인 아래에 클립 추가·나누기·이동·삭제 버튼이 나타남. 1이면 숨김 |
| `watermark` | `null` | 호스트 워터마크(`WatermarkConfig`). 영상 처음부터 끝까지 들어감 |
| `saveOptions` | `null` | `VideoSaveOptions`를 넘기면 저장 버튼을 눌렀을 때 해상도·화질을 고르는 화면이 뜸. `null`이면 `export` 설정으로 바로 저장 |
| `maxFrameGrabs` | `10` | `FRAME` 도구로 사진으로 담을 수 있는 장면 수, 0..20. 0이면 사진 담기를 숨김 |
| `crop` | `CropConfig()` | 자르기 비율·원 안내선·최소 크기. 아래 [영상 자르기 제약](#영상-자르기-제약) |

| 도구 | 포함 기능 |
| --- | --- |
| `TRIM` | 타임라인에서 고른 클립의 양 끝 손잡이를 끌어 자르기(도구 목록에는 나오지 않음). 빼면 손잡이가 숨겨짐 |
| `CROP` / `ROTATE` | 사진과 같은 비율·핸들, 90° 회전·반전·수평 맞추기. `crop`으로 비율·최소 크기를 제한 |
| `ADJUST` / `FILTER` | 사진과 같은 보정 값과 필터·템플릿. 보정의 "자동"은 고른 클립의 재생 위치 프레임(재생 위치가 클립 밖이면 첫 프레임)을 자르기·회전대로 보고 노출·대비·밝은/어두운 영역·채도·색온도·색조를 정함(undo 한 단계, 클립 전체에 같은 값). 선명도는 영상에 적용되지 않음 |
| `CANVAS` | 결과 화면 비율(첫 클립·9:16·16:9·1:1·4:5·3:4)과 맞추기·채우기 |
| `SPEED` | 0.25·0.5·1·1.5·2·4배, 적용·취소. 결과 길이가 제한을 벗어나는 배속은 선택되지 않음 |
| `AUDIO` | 고른 클립의 음소거·볼륨 0~200%, 배경 음악(추가·볼륨·반복·시작 위치·곡 시작 위치), 음성 나올 때 음악 줄이기([소리 다듬기](#소리-다듬기)). 타임라인에서 고른 소리 조각에는 음량 맞추기가 있음. 재생 줄의 음소거 버튼도 이 도구가 켜져 있을 때만 표시 |
| `TEXT` / `STICKER` | 재생 위치부터 3초 동안 보이는 텍스트·이모지 스티커. 시작·끝을 재생 위치로 옮길 수 있음. 텍스트는 등장·퇴장 효과(없음·페이드·올라오기·팝·타자기, 각 0.1~3초)를 고를 수 있음([텍스트 등장·퇴장 효과](#텍스트-등장퇴장-효과)). 스티커 패널의 "사진 추가"로 사진·로고도 같은 방식으로 붙임([사진·로고 스티커](#사진로고-스티커)) |
| `PRIVACY` | 사각형·원 모자이크·블러. 재생 위치부터 3초 동안 적용되고 시작·끝을 옮길 수 있음. 최대 8개 |
| `WATERMARK` | 글자 워터마크. 호스트가 `watermark`를 잠그면 숨김 |
| `TRANSITION` | 클립 경계 전환(검은 화면으로·흰 화면으로). 도구 목록에는 없고, 클립이 둘 이상일 때 타임라인의 클립 경계 표시를 눌러 종류·길이(0.5~2초)를 고름. 앞 클립 끝에서 사라지고 다음 클립 처음에서 나타나며 결과 길이는 그대로. 화면에만 적용되고 소리는 이어짐 |
| `FRAME` | 재생 위치의 장면을 사진으로 담기, 정지 화면(1·2·3·5초) 넣기. 정지 화면은 그 장면을 정한 길이만큼 보여 주는 소리 없는 클립으로, 클립 가운데면 클립을 나눠 사이에 넣음. 클립 수·전체 길이 한도를 넘으면 넣지 않음 |

구간·자르기·회전·속도·텍스트는 도구를 열고 적용할 때까지가 undo 한 단계이고, 나머지는 선택 1회·슬라이더 드래그 1회·마스크 1개·스티커 1개·클립 나누기·이동·추가·삭제·전환 변경·정지 화면 넣기가 각각 한 단계입니다(장면 사진 담기는 undo 대상이 아님). 전환은 앞 클립을 따라 움직이고, 그 클립을 지우면 함께 빠집니다. 정지 화면 클립에는 구간·속도 도구와 원본 소리 조절이 없습니다. 클립 단위 도구(구간·자르기·회전·보정·필터·속도·소리)는 타임라인에서 고른 클립을 고칩니다. 텍스트·스티커·마스크·배경 음악은 출력 시간에 붙어 있어 클립을 옮기거나 나눠도 그 시간에 남고, 결과가 짧아지면 끝을 넘는 부분이 잘립니다.

### 텍스트 등장·퇴장 효과

`TimedOverlay.animation`(`TextAnimation`)은 텍스트 구간 처음에 나타나고 끝에 사라지는 효과입니다. 미리보기와 저장 결과가 같은 계산(`TextAnimations`)을 씁니다.

| 값 | 규칙 |
| --- | --- |
| `enter` / `exit` | `NONE`·`FADE`·`SLIDE_UP`(캔버스 높이의 12%만큼 이동)·`POP`·`TYPEWRITER`(글자를 앞에서부터 보이고 뒤에서부터 지움, 텍스트에만 적용) |
| `enterDurationUs` / `exitDurationUs` | µs, `100_000..3_000_000`, 기본 `500_000`. 두 시간의 합이 구간보다 길면 같은 비율로 줄임. 범위를 벗어나면 `VideoProjectValidator`가 `OUT_OF_RANGE`로 알림 |

텍스트 도구에서는 재생하는 동안만 효과가 보이고, 멈춘 동안은 옮기기 쉽게 놓인 자리 그대로 보입니다. 효과는 텍스트 도구의 다른 변경과 함께 undo 한 단계입니다. 이전 판 세션·`EditedProject`는 효과 없이 열립니다.

### 영상 자르기 제약

`VideoEditorConfig.crop: CropConfig`. 옵션과 범위는 [사진의 자르기 제약](#자르기-제약)과 같고, 클립마다 따로 지킵니다.

- `aspects`에 `Free`가 없으면 클립을 열거나 붙일 때 첫 비율의 가장 큰 가운데 자르기로 시작합니다(원본 비율이 목록에 있으면 그대로). 자르기 칩은 목록의 비율만 보이고, 회전 도구로 90° 돌려도 비율을 유지합니다.
- `minWidthPx`·`minHeightPx`는 각 클립의 자른 영역(원본 px)입니다. 손잡이와 수평 맞추기가 이 크기에서 멈춥니다.
- 처음 연 영상이 최소 크기를 채우지 못하면 오류 화면을 보이고 `SOURCE_TOO_SMALL`로 끝납니다. 나중에 붙이는 영상이 작으면 붙이지 않고 안내합니다.
- `export.maxShortSide`가 `max(minWidthPx, minHeightPx)`보다 작으면 `INVALID_CONFIGURATION`입니다. 저장 설정 화면은 결과가 최소 크기보다 작아지는 해상도 선택지를 숨깁니다(`export.maxShortSide` 값은 남김).
- 결과 화면 크기는 첫 클립의 자른 크기를 따르므로, `CANVAS` 도구로 다른 비율을 고르거나 아주 길쭉하게 잘라 긴 변이 4096px을 넘으면 결과가 최소 크기보다 작아질 수 있습니다. 결과 크기를 지켜야 하면 `CANVAS`를 빼세요.
- 세션 복원 때 지금 제약에 맞지 않는 클립이 있으면 이어 열지 않고 처음부터 엽니다.

```kotlin
// 1:1 프로필 영상, 최소 720×720 px
VideoEditorConfig(
    enabledTools = VideoTool.defaults - VideoTool.CANVAS,
    crop = CropConfig(aspects = listOf(CropAspect.Fixed(1, 1)), circleGuide = true, minWidthPx = 720, minHeightPx = 720),
)
```

### export: VideoExportConfig

| 옵션 | 기본값 | 단위·범위 |
| --- | --- | --- |
| `maxShortSide` | `1080` | 출력의 짧은 변 상한(px), 144..2160. 원본보다 키우지 않음. 긴 변은 인코더 한도 때문에 4096px을 넘지 않게 함께 줄임 |
| `maxFrameRate` | `30` | 초당 프레임 상한, 1..60. 넘는 프레임은 버리고 `FRAME_RATE_REDUCED` 경고 |
| `allowFallback` | `true` | `false`이면 인코더가 다른 해상도·설정을 제안할 때 실패. `true`이면 `ENCODER_FALLBACK_APPLIED` 경고 |
| `quality` | `HIGH` | `LOW`·`STANDARD`·`HIGH`. 화소·프레임당 0.05·0.09·0.14비트(H.264 기준)로 비트레이트를 정함. `HIGH`는 이전 판과 같은 화질 |
| `codec` | `H264` | `HEVC`이면 같은 화질에서 비트레이트를 0.6배로 낮춤. 기기에 HEVC 인코더가 없으면 H.264로 저장하고 `CODEC_FALLBACK` 경고 |
| `maxVideoBitrate` | `null` | 영상 비트레이트 상한(bps), 100_000..200_000_000 |
| `maxFileSizeBytes` | `null` | 결과 파일 크기 상한(바이트), 100_000 이상. 아래 참고 |

출력은 MP4(H.264 또는 HEVC 영상, AAC 128kbps 음성)입니다. HDR 원본은 SDR로 변환하고 `HDR_CONVERTED_TO_SDR` 경고를 붙입니다.

`maxFileSizeBytes`를 주면 결과 길이와 소리 비트레이트로 영상 비트레이트를 계산해, 고른 화질로 넘으면 낮춰 맞추고 `QUALITY_REDUCED_FOR_SIZE` 경고를 붙입니다. `LOW` 화질로도 넘는 길이·해상도이면 파일을 만들지 않습니다: 편집기는 안내를 띄우고 편집을 이어 가며, `VideoExportCoordinator`·`VideoProcessor`는 `UNSUPPORTED_OPERATION`으로 실패합니다. 인코더가 목표보다 큰 파일을 만들면 한 번 더 낮춰 저장하고, 그래도 넘으면 같은 오류로 실패합니다. 실제 크기는 장면에 따라 달라지므로 목표에 여유를 두세요. 저장 전에 예상 크기와 HEVC 지원 여부는 `VideoExportEstimator.estimate`·`isHevcSupported`로 알 수 있습니다.

### 저장 설정 화면: VideoSaveOptions

| 옵션 | 기본값 | 단위·범위·규칙 |
| --- | --- | --- |
| `resolutions` | `480, 720, 1080` | 짧은 변 상한(px) 선택지, 각각 144..2160. 편집한 영상보다 커서 같은 크기가 되는 선택지는 하나로 합쳐 보여 줌 |
| `qualities` | 세 화질 모두 | 화질 선택지. 하나뿐이면 화질 줄을 숨김 |
| `allowHevc` | `true` | HEVC(작은 파일) 스위치. 기기에 HEVC 인코더가 없으면 숨김 |

처음 선택은 `export`의 값이고, 화면에는 고른 값의 예상 크기를 보여 줍니다. `maxFileSizeBytes`에 맞출 수 없는 선택이면 저장 버튼이 꺼집니다. 혼합 편집 화면에서는 이 화면 없이 `export` 설정으로 저장합니다.

### 장면 사진 결과

`FRAME` 도구로 담은 사진은 영상을 저장할 때 함께 전달됩니다. `FrameKitResult.Success.output`은 영상이고, `outputs`는 영상 다음에 담은 순서대로 사진(JPEG, `MediaType.IMAGE`, 결과 영상과 같은 크기·편집·텍스트·워터마크)이 이어집니다. 저장하지 않고 닫으면 담은 사진은 지워집니다.

```kotlin
is FrameKitResult.Success -> {
    val video = result.output
    val photos = result.outputs.drop(1).filter { it.mediaType == MediaType.IMAGE }
}
```

## MotionEditorRequest

```kotlin
MotionEditorRequest(
    input = EditorInput.Pick(MediaKind.IMAGE, maxItems = 20),
    config = MotionEditorConfig(),
    export = MotionExportConfig(),
    ui = EditorUiConfig(),
    output = OutputTarget.AppFile,
)
```

`input`은 `Pick(MediaKind.IMAGE, n)`(n은 1..`maxImageCount`), `Multiple`(1..`maxImageCount`개), `UriSource`, `FileSource`입니다. `Capture`는 받지 않습니다.

### config: MotionEditorConfig

| 옵션 | 기본값 | 단위·범위·규칙 |
| --- | --- | --- |
| `enabledTools` | 전체(`MOTION`, `TRANSITION`, `TIMING`, `LOOP`, `CANVAS`, `ADJUST`, `FILTER`, `TEXT`, `STICKER`, `AUDIO`) | 빠진 도구는 숨김. 원본 종류에 맞지 않는 도구는 저절로 숨김 |
| `maxImageCount` | `20` | 슬라이드쇼에 넣을 최대 사진 수, 1..50 |
| `slideDurationMs` | `2000` | 사진 한 장의 처음 시간(ms), 300..10000 |
| `maxAnimationFrames` | `300` | 움직이는 원본에서 읽을 최대 프레임 수, 10..1000. 넘는 프레임은 버림 |
| `allowUndo` / `allowRedo` | `true` | `allowRedo = true`이면 `allowUndo`도 `true`여야 함 |

움직이는 이미지의 `TEXT` 패널은 반복 움직임(통통·흔들기·두근두근)과 등장·퇴장 효과를 따로 고릅니다. 등장·퇴장 효과(`MotionOverlay.textAnimation`)는 영상과 같은 값이며, 결과 한 번 재생 길이의 처음과 끝에 적용됩니다. 이전 판에서 텍스트에 고른 등장 움직임은 텍스트 패널에서 등장 효과로 보이고, 고치면 등장 효과로 옮겨집니다.

움직이는 이미지의 `STICKER` 패널에도 "사진 추가"가 있어 사진·로고를 스티커로 넣고 등장 효과를 줄 수 있습니다([사진·로고 스티커](#사진로고-스티커)).

### export: MotionExportConfig

| 옵션 | 기본값 | 단위·범위·규칙 |
| --- | --- | --- |
| `formats` | `MP4`, `GIF`, `WEBP` | 저장할 때 보여 줄 형식. 비어 있으면 안 됨 |
| `format` | `MP4` | 처음 선택된 형식. `formats`에 있어야 함 |
| `size` | `MEDIUM` | 처음 선택된 크기(`SMALL`·`MEDIUM`·`LARGE`). 형식별 긴 변은 [연동 가이드](integration.md#움직이는-이미지) 참고 |
| `frameRate` | `null` | 초당 프레임 수, 5..60. `null`이면 MP4 30, WebP 20, GIF 15 |
| `webpQuality` | `80` | 움직이는 WebP 품질, 1..100 |
| `loopCount` | `0` | GIF·WebP 반복 횟수, 0..65535. `0`은 무한 반복 |

남은 저장 공간이 5MB보다 적으면 저장을 시작하지 않고 `INSUFFICIENT_STORAGE`를 알립니다.

## AudioEditorRequest

```kotlin
AudioEditorRequest(
    input = EditorInput.Capture(MediaKind.AUDIO),
    config = AudioEditorConfig(),
    export = AudioExportConfig(),
    ui = EditorUiConfig(),
    output = OutputTarget.AppFile,
)
```

`AudioEditorConfig`와 `AudioExportConfig`의 옵션은 [연동 가이드](integration.md#음성-편집기)의 표를 보세요. `AudioTool.CLEANUP`(다듬기)은 모든 조각 음량 맞추기와 긴 무음 구간 줄이기를 담고, 기본 `enabledTools`에 들어 있습니다. 빼면 다듬기 도구가 숨고, 고른 조각의 음량 맞추기(`VOLUME`)는 남습니다. `allowRedo = true`이면 `allowUndo`도 `true`여야 합니다. `recorderPresentation = RecorderPresentation.SHEET`는 `Capture(MediaKind.AUDIO)`이고 `editAfterRecording = false`일 때만 쓰고, 그 밖에는 검증 오류 없이 무시합니다. 저장 크기는 비트레이트와 길이로 어림해 공간이 모자라면 저장을 시작하지 않고 `INSUFFICIENT_STORAGE`를 알립니다.

### 소리 다듬기

음성 편집기·영상 편집기·움직이는 이미지 편집기에 같은 계산(`framekit-core`의 `AudioLoudness`·`SilenceTrimming`·`AudioDucking`)을 씁니다. 모두 보통 편집처럼 실행 취소 한 단계이고, 이어 편집(프로세스 종료 뒤 복원)에도 남습니다.

| 기능 | 동작 |
| --- | --- |
| 음량 맞추기 | 조각에서 소리가 나는 부분(−45 dBFS 이상)의 20ms 봉우리 RMS를 재서 −14 dBFS가 되는 볼륨을 넣습니다(0~200%). 가장 큰 봉우리가 −1 dBFS를 넘지 않도록 덜 키워 소리가 깨지지 않습니다. 파형을 아직 읽지 못했거나 소리가 거의 없으면 바꾸지 않고 알립니다 |
| 모두 음량 맞추기 | 음성 편집기 다듬기 도구. 잴 수 있는 모든 조각에 위 계산을 한 번에 적용합니다 |
| 무음 구간 줄이기 | 음성 편집기 다듬기 도구. 들리는 모든 조각이 각자 크기보다 26 dB 이상 작은(아래 한계 −60 dBFS) 구간이 0.6초 이상 이어지면 앞뒤 0.15초를 남기고 지운 뒤 뒤를 당깁니다. 적용 전에 줄일 곳 수와 줄어드는 길이를 보여 줍니다. 파형이 닿지 않는 부분(아주 긴 파일의 20분 뒤 등)은 지우지 않습니다 |
| 음성 나올 때 음악 줄이기 | 영상·움직이는 이미지 편집기 소리 도구의 스위치. 기본은 꺼짐(켜면 배경 음악 크기가 바뀌므로 사용자가 고르게 함). 켜면 음성 조각(`AudioRole.VOICE`, 녹음 포함)이 들리는 동안 배경 음악(`AudioRole.MUSIC`)을 12 dB 줄이고, 음성 앞뒤 0.3초 동안 서서히 줄였다가 되돌립니다. 음성 사이가 0.6초보다 짧으면 줄인 채로 둡니다. 미리보기와 저장 결과가 같습니다 |

편집 내용을 직접 다루는 호스트용 공개 값:

- `Timeline.duckMusic`, `MotionProject.duckMusic`(기본 `false`): 음악 줄이기 설정. `VideoProjectSnapshot.duckMusic`에 저장되고, 이 값이 없는 이전 저장본은 `false`로 읽힙니다.
- `AudioTrackMixer.mix(..., duckMusic = true, ...)`: 직접 섞을 때 같은 줄이기를 적용합니다.
- `Waveform.levels()`: 보기 좋게 키우기 전의 원래 진폭(`AudioLevels`). `AudioLoudness.match`·`SilenceTrimming.findSilences`에 넘깁니다.

## FrameKitRequest

```kotlin
FrameKitRequest(
    input = EditorInput.Pick(MediaKind.ANY),
    image = ImageEditorConfig(),
    imageExport = ImageExportConfig(),
    video = VideoEditorConfig(),
    videoExport = VideoExportConfig(),
    motion = MotionEditorConfig(),
    motionExport = MotionExportConfig(),
    audio = AudioEditorConfig(),
    audioExport = AudioExportConfig(),
    ui = EditorUiConfig(),
    output = OutputTarget.AppFile,
    catalog = EditorCatalog(),
    openAnimatedInMotionEditor = true,
    chooser = EditorChooser.AUTO,
    chooserActions = EditorAction.entries.toSet(),
    mixedSelection = MixedSelection.EDIT,
)
```

열리는 편집기와 상관없이 모든 설정을 검증합니다. 사진이면 `image`·`imageExport`, 영상이면 `video`·`videoExport`, 움직이는 이미지면 `motion`·`motionExport`, 소리면 `audio`·`audioExport`가 쓰이고 `ui`·`output`·`catalog`는 공통입니다. `openAnimatedInMotionEditor`·`chooser`·`chooserActions`·`mixedSelection`은 [연동 가이드](integration.md#자동으로-열기와-고르기-시트)를 보세요.

## output: OutputTarget

| 값 | 설명 |
| --- | --- |
| `AppFile` | `files/framekit/exports/`에 저장하고 FileProvider Uri 반환 (기본) |
| `Gallery(albumName, fileNamePattern)` | MediaStore(사진 `Pictures/`, 영상 `Movies/`, 소리 `Music/`, PDF `Download/`)의 `albumName` 폴더. MediaStore Uri 반환. API 28 이하는 `WRITE_EXTERNAL_STORAGE` 필요 |
| `Directory(absolutePath, fileNamePattern)` | 앱이 쓸 수 있는 폴더. `file://` Uri 반환 |

- `albumName`: 1..64자, `null`이면 각 폴더 바로 아래.
- `fileNamePattern`: 확장자를 뺀 이름, 1..100자, 기본 `FrameKit_{date}_{time}`. `{date}`(`yyyyMMdd`)·`{time}`(`HHmmss`)만 쓸 수 있습니다.
- 이름·폴더에는 `/ \ : * ? " < > |`를 쓸 수 없고 `.`으로 시작할 수 없습니다. 어기거나 `absolutePath`가 상대 경로면 `INVALID_CONFIGURATION`입니다.

자세한 동작은 [연동 가이드](integration.md#갤러리나-앱-폴더에-저장)를 보세요.

## MediaPickerRequest

`MediaPickerContract`로 여는 사진·영상 고르기 요청입니다. 자세한 사용법은 [연동 가이드](integration.md#앱-안-갤러리-사진영상-고르기)를 보세요.

| 필드 | 기본값 | 설명 |
| --- | --- | --- |
| `kind` | `ANY` | `IMAGE`, `VIDEO`, `ANY`. `AUDIO`는 지원하지 않음 |
| `maxItems` | `1` | `1..100`. 1이면 누르는 즉시 돌려줌 |
| `minItems` | `1` | `1..maxItems`. 이보다 적으면 완료할 수 없음 |
| `maxFileSizeBytes` | `null` | 파일 하나의 최대 크기(byte). `null`이면 제한 없음 |
| `maxVideoDurationMs` | `null` | 영상 하나의 최대 길이(ms). `null`이면 제한 없음 |
| `mimeTypes` | 비어 있음 | 보여 줄 형식. `image/jpeg`, `video/*` 형태. 비어 있으면 `kind`의 모든 형식 |
| `style` | `AUTO` | `SYSTEM`이면 항상 시스템 사진 선택기 |
| `ui` | 기본값 | 갤러리의 색·언어(`EditorUiConfig`) |

범위를 벗어난 요청은 화면을 열지 않고 `MediaPickerResult.Failed(INVALID_CONFIGURATION)`입니다.

## DocumentScanRequest

`DocumentScanContract`로 여는 카메라 문서 스캔 요청입니다.

| 필드 | 기본값 | 설명 |
| --- | --- | --- |
| `maxPages` | `20` | 한 번에 찍을 수 있는 최대 쪽 수, `1..50` |
| `autoCapture` | `true` | 문서 테두리가 잠시 흔들리지 않으면 자동으로 찍음. 화면에서 끌 수 있음 |
| `scanMode` | `COLOR` | 찍은 쪽에 적용할 스캔 보정(`COLOR`, `GRAYSCALE`, `BLACK_WHITE`, `ORIGINAL`) |
| `ui` | 기본값 | 화면의 색·언어(`EditorUiConfig`) |
