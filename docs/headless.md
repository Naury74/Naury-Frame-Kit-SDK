# Android 화면 없이 처리

`ImageProcessor`(사진), `VideoProcessor`(영상), `MotionProcessor`(슬라이드쇼·GIF), `AudioProcessor`(소리)는 편집 화면 없이 편집하고 저장합니다. 편집 화면과 같은 디코더·렌더러·저장 경로를 쓰므로, 같은 프로젝트는 같은 결과를 냅니다.

## 흐름

```kotlin
val processor = ImageProcessor(context)
val source = processor.open(EditorInput.UriSource(uri))          // 또는 open(bitmap)
val project = processor.newProject(source).copy(
    geometry = GeometryEdit(crop = RectN(0.1, 0.1, 0.9, 0.9)),
    adjustments = Adjustments(brightness = 0.1),
    filter = FilterSelection("bright", 0.8),
    overlays = listOf(
        ImageOverlay.Sticker("s1", EmojiCatalog.assetId("🎉")),
        // 빨간 테두리 사각형. 크기는 캔버스 대비 비율, 위치는 transform.center
        ImageOverlay.Shape("r1", ShapeKind.RECTANGLE, widthRatio = 0.4, heightRatio = 0.3, style = ShapeStyle(colorArgb = 0xFFFF3B30.toInt())),
    ),
)
val handle = processor.startExport(project, source, ImageExportConfig(format = ImageFormat.WEBP_LOSSY), scope = lifecycleScope)
handle.state.collect { state -> render(state) }   // 선택
val result = handle.awaitResult()
processor.close()
```

### 자르기

`GeometryEdit.crop`은 90° 회전 뒤 영역 기준 정규화 좌표(0~1)입니다.

- 기울인(`straightenDegrees`) 이미지 안에 들어가야 하고, 각 변은 원본 픽셀로 16px 이상이어야 합니다. 원본이 작거나 크게 기울여 가장 큰 자르기가 이보다 작으면 그 크기까지 허용합니다.
- 경계는 계산 오차(1e-9)만큼 넘어도 됩니다. 그보다 벗어나면 `INVALID_PROJECT`입니다.
- `CropBoundsCalculator.maxCrop`·`clampCrop`으로 조건에 맞는 값을 얻을 수 있습니다.

### 도형

`ImageOverlay.Shape`는 사각형·둥근 사각형·원·삼각형·별·선·화살표·양쪽 화살표(`ShapeKind`)를 그립니다.

- `widthRatio`·`heightRatio`: 배율 1에서의 상자 크기(캔버스 너비·높이 대비, 0 초과 4 이하). 선·화살표는 `heightRatio`를 쓰지 않고(0), 왼쪽에서 오른쪽으로 그은 뒤 `transform.rotationDegrees`로 방향을 정합니다.
- `ShapeStyle`: 색, 선 굵기(짧은 변 대비, 0 초과 0.1 이하), 채우기(`filled`, 선·화살표 제외), 점선(`dashed`, 채운 도형 제외).
- 선 굵기는 `transform.scale`로 키워도 그대로입니다.

## PDF

여러 사진을 문서 하나(또는 사진마다 하나)로 저장합니다. 쪽 설정은 [PdfOptions](configuration.md#pdf)를 따릅니다.

```kotlin
val pages = uris.map { uri ->
    val source = processor.open(EditorInput.UriSource(uri))
    processor.newProject(source).copy(filter = FilterSelection("document", 1.0)) to source
}
val handle = processor.startPdfExport(
    pages,
    ImageExportConfig(format = ImageFormat.PDF, quality = 85, pdf = PdfOptions(pageSize = PdfPageSize.A4, marginMm = 8.0)),
    scope = lifecycleScope,
)
val result = handle.awaitResult()   // Success.output.pageCount == pages.size
```

- 쪽마다 하나씩 처리해 바로 파일에 쓰므로 쪽 수가 많아도 메모리 사용이 일정합니다.
- `framekit-ocr` 모듈이 있으면 글자 레이어를 자동으로 넣습니다. 다른 인식기를 쓰려면 `ImageProcessor(context, textRecognizer = myRecognizer)`로 `TextRecognizer` 구현을 넘깁니다.
- 비스듬한 문서는 `DocumentRectifier.detect(bitmap)`로 네 모서리를 찾고 `DocumentRectifier(...).rectify(info, quad, file)`로 펴서, 그 파일을 `open(EditorInput.FileSource(path))`로 열어 쪽으로 씁니다.
- 중간에 실패하거나 취소하면 그 호출에서 만든 PDF를 모두 지웁니다.

## 영상

```kotlin
val processor = VideoProcessor(context)
val video = processor.open(EditorInput.UriSource(videoUri))
val music = processor.openAudio(EditorInput.UriSource(songUri))      // 선택
val base = processor.newProject(video)                                // 원본 전체가 한 클립
val project = base.copy(
    timeline = base.timeline.copy(
        videoClips = base.timeline.videoClips.map { it.copy(sourceRange = TimeRangeUs(0, 5_000_000), speed = 2.0) },
        audioClips = listOf(AudioClip("m", music.metadata.id, TimeRangeUs(0, 3_000_000), timelineStartUs = 0, loop = true)),
    ),
)
val handle = processor.startExport(project, listOf(video), VideoExportConfig(maxShortSide = 720), scope = lifecycleScope, music = listOf(music))
val result = handle.awaitResult()
```

- 여러 클립은 `open`으로 연 원본을 모두 `sources`에 넘기고 `VideoClip`을 이어 붙입니다.
- Media3 Transformer가 main looper에서 실행되므로 앱 프로세스 안에서 호출합니다(WorkManager 등도 같은 프로세스).
- `ExportState.Running.progress`는 Media3가 추정할 수 있을 때 `0..1`입니다.
- 앱 시작 때 `deleteStalePartials()`로 이전에 중단된 임시 파일을 지울 수 있습니다.

## 움직이는 이미지

사진 여러 장으로 슬라이드쇼를, GIF·움직이는 WebP로 움직이는 이미지를 만들어 MP4·GIF·움직이는 WebP로 저장합니다(`framekit-motion`).

```kotlin
val processor = MotionProcessor(context)
val slides = processor.openSlideshow(uris.map(EditorInput::UriSource))   // 또는 openAnimation(EditorInput.UriSource(gifUri))
val project = processor.newProject(slides).copy(slideDurationMs = 1_500, transition = MotionTransition.FADE)
val handle = processor.startExport(project, slides, MotionProcessor.settings(MotionFormat.GIF, MotionSize.MEDIUM), scope = lifecycleScope)
val result = handle.awaitResult()   // Success.output.mediaType == ANIMATED_IMAGE(GIF·WebP) 또는 VIDEO(MP4)
```

- `openSlideshow`는 사진 1..100장, `openAnimation`은 GIF·움직이는 WebP 하나를 엽니다. 움직이지 않는 이미지는 `UNSUPPORTED_FORMAT`입니다.
- `settings(format, size, frameRate, loopCount)`는 편집기 저장 화면과 같은 긴 변(`MotionSize`)과 초당 프레임 수(기본 MP4 30, WebP 20, GIF 15)를 씁니다. `MotionExportSettings`를 직접 만들면 긴 변 64..2160px, 초당 프레임 5..60, WebP 품질 1..100, 반복 0..65535입니다.
- 소리는 MP4에만 들어갑니다. `registerAudio(input)`이 돌려준 id를 `MotionAudio.sourceId`에 씁니다.
- 움직이는 원본의 프레임은 메모리에 풀어 두므로 `MotionProcessor(context, maxAnimationFrames = 300)`(10..1000)과 기기 메모리 예산의 1/3(최대 256MB)까지만 읽습니다. 넘는 프레임은 버립니다.
- 프로젝트가 원본과 맞지 않거나(종류·id) 값이 범위를 벗어나면 `startExport`가 즉시 `INVALID_PROJECT`를 던집니다.

## 소리

`AudioProcessor`(`framekit-video`)는 소리 편집(`AudioProject`)을 M4A(AAC)로 저장하고 음량을 맞춥니다. 음성 편집기와 같은 섞기·계산입니다.

```kotlin
val processor = AudioProcessor(context)
val sources = uris.map { processor.open(EditorInput.UriSource(it)) }
val project = processor.normalize(processor.newProject(sources), sources)   // 조각마다 −14 dBFS로
val result = processor.startExport(project, sources, bitrate = 128_000, scope = lifecycleScope).awaitResult()
```

- `newProject`는 원본을 순서대로 이어 붙입니다(모두 본 줄 `AudioRole.VOICE`). 자르기·겹치기는 `AudioProject.clips`를 고치거나 `AudioProjectEditing`을 씁니다.
- `normalize`는 [음량 맞추기](configuration.md#소리-다듬기)와 같은 계산으로 조각 볼륨(0~2)을 정합니다. 원본을 끝까지 읽으므로 시간이 걸리고, 소리가 거의 없거나 20분이 넘는 원본의 조각은 그대로 둡니다.
- 비트레이트는 32 000..320 000 bps입니다. 원본에 없는 조각, 원본 길이를 넘는 구간, 0~2 밖의 볼륨은 `INVALID_PROJECT`입니다.
- Media3 Transformer로 섞으므로 영상과 같이 앱 프로세스 안에서 부릅니다.

## iOS

iOS SDK에는 화면 없는 처리기가 없습니다.

## 카탈로그

호스트 필터·스티커·폰트를 쓰는 프로젝트는 처리기에도 같은 카탈로그를 넘깁니다: `ImageProcessor(context, catalog = catalog)`, `VideoProcessor(context, catalog = catalog)`, `MotionProcessor(context, catalog)`. `catalog`를 생략(`null`)하면 이미 등록된 카탈로그(열려 있는 편집기가 등록한 것 포함)를 그대로 씁니다.

## 입력

| 함수 | 설명 |
| --- | --- |
| `open(EditorInput.UriSource)` | 읽기 권한이 있는 Uri |
| `open(EditorInput.FileSource)` | 앱 내부 파일 |
| `open(Bitmap)` | 메모리의 Bitmap. 내부 캐시에 PNG로 복사한 뒤 사용합니다. 크기에 비례한 시간·저장 공간이 들고, 호출 후 원본 Bitmap은 호출한 쪽이 계속 소유합니다(recycle 가능). |

`EditorInput.Pick`·`Capture`는 UI가 필요하고 `Multiple`은 원본마다 `open`을 불러야 하므로 `INVALID_CONFIGURATION`입니다.

## ExportHandle

| 멤버 | 설명 |
| --- | --- |
| `state: StateFlow<ExportState>` | `Idle → Preparing → Running → Finalizing → Completed`, 또는 `Cancelling → Cancelled`, `Failed` |
| `awaitResult()` | 끝날 때까지 기다린 뒤 `FrameKitResult`를 반환. 몇 번 불러도 같은 결과. 저장 실패(메모리 부족 포함)는 예외가 아니라 `Failure`로 반환 |
| `cancel()` | 취소 요청. 완료 후에는 아무 일도 하지 않음 |

- 작업은 `startExport` 호출 시 **한 번만** 시작됩니다. `state`를 여러 번 구독해도 다시 실행되지 않습니다.
- 작업 수명은 넘긴 `scope`를 따릅니다. scope가 취소되면 저장도 취소되고 미완성 파일은 삭제됩니다.
- 파일이 공개(publish)된 뒤 도착한 취소는 결과를 되돌리지 않습니다.
- 잘못된 프로젝트나 설정(저장 위치 `target` 포함)은 `startExport`가 즉시 `FrameKitException`(`INVALID_PROJECT`/`INVALID_CONFIGURATION`)을 던집니다.
- `target`에 `OutputTarget.Gallery`·`Directory`를 넘기면 편집기와 같이 저장 뒤 옮깁니다([저장 위치](configuration.md#output-outputtarget)). 권한이 없으면 handle이 `PERMISSION_DENIED`로 끝납니다.

## 정리

`close()`는 GPU 컨텍스트와 `open(Bitmap)`으로 만든 임시 파일을 정리합니다. 저장된 결과 파일은 지우지 않습니다. 필요 없으면 `deleteOutput(uri)`를 호출하세요.
