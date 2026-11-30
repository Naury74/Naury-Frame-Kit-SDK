package com.naury.framekit.ui.video.editor

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.withMatrix
import com.naury.framekit.core.geometry.Affine2D
import com.naury.framekit.core.geometry.RectN
import com.naury.framekit.core.geometry.Size2D
import com.naury.framekit.core.geometry.ViewportTransform
import com.naury.framekit.core.model.PixelSize
import com.naury.framekit.core.overlay.ImageOverlay
import com.naury.framekit.core.overlay.MaskShape
import com.naury.framekit.core.video.TimedPrivacyMask
import com.naury.framekit.image.overlay.OverlayRenderer
import com.naury.framekit.image.overlay.WatermarkRenderer
import com.naury.framekit.image.render.toAndroidMatrix
import com.naury.framekit.ui.canvas.CanvasZoom
import com.naury.framekit.ui.canvas.CropFrameHitTest
import com.naury.framekit.ui.canvas.EditStart
import com.naury.framekit.ui.canvas.OverlayBoxCallbacks
import com.naury.framekit.ui.canvas.OverlayTransformBox
import com.naury.framekit.ui.canvas.ZoomResetButton
import com.naury.framekit.ui.canvas.awaitEditStart
import com.naury.framekit.ui.canvas.drawCropFrame
import com.naury.framekit.ui.canvas.excludeCropHandleGestures
import com.naury.framekit.ui.design.FrameKitTheme
import com.naury.framekit.ui.video.R
import com.naury.framekit.ui.video.contract.VideoTool
import com.naury.kinetica.ui.KZoomCanvas
import com.naury.kinetica.ui.rememberKZoomCanvasState
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import com.naury.framekit.ui.R as UiR

/**
 * TextureView 위의 영상 미리보기. 그 위에 자르기 프레임과 가리기 마스크를 그린다.
 *
 * 오버레이 좌표가 출력 캔버스와 일치하도록 surface를 맞춰진 콘텐츠 위에 정확히 배치한다.
 * 도구 밖에서는 탭하면 재생/일시정지가 전환된다. 텍스트·스티커 도구에서는 변환 상자가 고르기·옮기기·크기·회전을 받는다.
 *
 * @param circleGuide 자르기 도구에서 틀 안에 원 안내선을 그린다.
 */
@Composable
internal fun VideoCanvas(
    state: VideoEditorUiState.Ready,
    previewSize: Pair<Int, Int>?,
    positionUs: Long,
    actions: VideoCanvasActions,
    onAttachSurface: (Surface, Int, Int) -> Unit,
    onDetachSurface: (Surface) -> Unit,
    onTap: () -> Unit,
    playing: Boolean,
    modifier: Modifier = Modifier,
    circleGuide: Boolean = false,
) {
    val colors = FrameKitTheme.colors
    val density = LocalDensity.current
    val toolMode = state.activeTool?.isGeometry == true
    // 화면 확대는 결과에 영향이 없다. 도구를 바꾸면 처음 크기로 돌아온다.
    val zoom = rememberKZoomCanvasState(maxScale = CanvasZoom.MAX_ZOOM)
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.activeTool) { zoom.snapTo(1f) }
    // 텍스트·스티커 도구에서는 플레이어 대신 화면이 오버레이를 그려 손가락을 바로 따라가게 한다.
    val overlayMode = state.activeTool == VideoTool.TEXT || state.activeTool == VideoTool.STICKER
    val currentOnTap by rememberUpdatedState(onTap)
    KZoomCanvas(
        state = zoom,
        modifier = modifier.fillMaxSize().background(colors.canvasBackground),
        doubleTapScale = null,
        // 도구 밖에서는 탭이 재생·일시정지이고, 텍스트·스티커 도구에서는 빈 곳 탭이 선택을 푼다.
        onTap = when {
            state.activeTool == null -> { _: Offset -> currentOnTap() }
            overlayMode -> { _: Offset -> actions.selectOverlay(null) }
            else -> null
        },
        // 텍스트·스티커 도구의 한 손가락은 요소를 다루므로, 확대해도 화면 이동은 두 손가락으로만 한다.
        singleFingerPan = !overlayMode,
        // 자르기·회전에서는 자동 맞춤이 배율을 정하고, 버튼이 왼쪽 아래 핸들을 가리므로 숨긴다.
        overlay = { if (!toolMode) ZoomResetButton(zoom.scale, { scope.launch { zoom.animateToFit() } }, Modifier.align(Alignment.BottomStart)) },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val size = previewSize ?: return@BoxWithConstraints
            val padding = with(density) { (if (toolMode) 28.dp else 16.dp).toPx().toDouble() }
            val viewport = ViewportTransform(
                contentSize = Size2D(size.first.toDouble(), size.second.toDouble()),
                viewportWidth = constraints.maxWidth.toDouble().coerceAtLeast(1.0),
                viewportHeight = constraints.maxHeight.toDouble().coerceAtLeast(1.0),
                padding = padding,
            )
            val content = viewport.toViewport(RectN.Full)
            val cropFrame = viewport.toViewport(state.clip.effects.geometry.crop)
            val currentViewport by rememberUpdatedState(viewport)
            val currentFrame by rememberUpdatedState(cropFrame)
            val visibleMasks = if (state.activeTool == VideoTool.PRIVACY) {
                state.displayed.timeline.privacyMasks.filter { positionUs in it.range || it.mask.id == state.selectedMaskId }
            } else {
                emptyList()
            }
            val currentMasks by rememberUpdatedState(visibleMasks)
            val currentSelectedMask by rememberUpdatedState(state.selectedMaskId)
            val visibleTimed = if (overlayMode) {
                state.displayed.timeline.overlays
                    .filter { positionUs in it.range || it.overlay.id == state.selectedOverlayId || it.overlay.id == state.editingTextId }
            } else {
                emptyList()
            }
            val visibleOverlays = visibleTimed.map { it.overlay }
            // 재생 중에는 등장·퇴장 효과를 저장 결과와 같게 보여 주고, 멈춘 동안은 손으로 옮길 수 있게 놓인 자리 그대로 그린다.
            val drawnOverlays = if (playing) visibleTimed.map { it.overlayAt(positionUs) } else visibleOverlays
            val revealed = if (playing) {
                visibleTimed.mapNotNull { timed ->
                    val length = timed.revealedLength(positionUs) ?: return@mapNotNull null
                    if (length < (timed.overlay as ImageOverlay.Text).text.length) timed.overlay.id to length else null
                }.toMap()
            } else {
                emptyMap()
            }
            val outputSize = PixelSize(size.first, size.second)
            val outputToViewport = viewport.contentToViewport * Affine2D.scale(1.0 / size.first, 1.0 / size.second)
            val overlayRenderer = remember { OverlayRenderer() }
            val watermarkRenderer = remember { WatermarkRenderer() }
            // 확대된 내용 층 안 좌표라 손가락 기준 반경을 배율만큼 줄여 화면에서 같은 크기로 잡히게 한다.
            val zoomFactor = zoom.canvasScale.coerceAtLeast(1f)
            val touchRadius = with(density) { 24.dp.toPx().toDouble() } / zoomFactor
            val currentTouchRadius by rememberUpdatedState(touchRadius)
            // 자르기·회전 중에는 손을 뗄 때마다 남은 영역이 화면을 채우도록 부드럽게 확대해 맞춘다.
            val areaSize = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            val geometry = state.clip.effects.geometry
            LaunchedEffect(toolMode, geometry.crop, geometry.quarterTurns, state.draggingCrop, areaSize) {
                if (!toolMode || state.draggingCrop) return@LaunchedEffect
                val target = Rect(cropFrame.left.toFloat(), cropFrame.top.toFloat(), cropFrame.right.toFloat(), cropFrame.bottom.toFloat())
                zoom.animateTo(CanvasZoom.fitScale(target, areaSize, padding.toFloat()), target.center)
            }

            // TextureView는 일반 View라 확대 레이어와 잘라내기가 그대로 적용된다(SurfaceView는 키우면 화면이 깨진다).
            val currentAttach by rememberUpdatedState(onAttachSurface)
            val currentDetach by rememberUpdatedState(onDetachSurface)
            AndroidView(
                factory = { context -> TextureView(context).apply { surfaceTextureListener = PreviewSurfaceListener({ s, w, h -> currentAttach(s, w, h) }, { currentDetach(it) }) } },
                onRelease = { view -> (view.surfaceTextureListener as? PreviewSurfaceListener)?.release() },
                modifier = Modifier
                    .offset { IntOffset(content.left.roundToInt(), content.top.roundToInt()) }
                    .size(with(density) { content.width.toFloat().toDp() }, with(density) { content.height.toFloat().toDp() }),
            )

            val cropDescription = stringResource(UiR.string.framekit_crop_area)
            val tapLabel = stringResource(if (playing) R.string.framekit_pause else R.string.framekit_play)
            val gestures = when (state.activeTool) {
                VideoTool.CROP -> Modifier
                    .excludeCropHandleGestures(cropFrame, touchRadius.toFloat())
                    .semantics { contentDescription = cropDescription }
                    .pointerInput(state.activeTool) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val handle = CropFrameHitTest.find(currentFrame, down.position.x.toDouble(), down.position.y.toDouble(), currentTouchRadius)
                                ?: return@awaitEachGesture
                            if (awaitEditStart(down) !is EditStart.Moved) return@awaitEachGesture
                            actions.beginCropDrag(handle)
                            try {
                                do {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    val total = change.position - down.position
                                    val fitted = currentViewport.fittedSize
                                    actions.dragCrop(total.x / fitted.width, total.y / fitted.height)
                                    change.consume()
                                } while (change.pressed)
                            } finally {
                                actions.endCropDrag()
                            }
                        }
                    }
                VideoTool.PRIVACY -> Modifier.pointerInput(state.activeTool) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val start = currentViewport.toContent(down.position.x.toDouble(), down.position.y.toDouble()) ?: return@awaitEachGesture
                        // 선택된 마스크의 오른쪽 아래 모서리를 잡으면 크기를, 안쪽을 잡으면 위치를 바꾼다.
                        val selected = currentMasks.firstOrNull { it.mask.id == currentSelectedMask }
                        val corner = selected?.bounds()?.let { r -> currentViewport.toViewport(r) }
                        val onCorner = corner != null &&
                            abs(down.position.x - corner.right) <= currentTouchRadius && abs(down.position.y - corner.bottom) <= currentTouchRadius
                        val hit = if (onCorner) selected else currentMasks.lastOrNull { it.bounds()?.let { r -> start.x in r.left..r.right && start.y in r.top..r.bottom } == true }
                        // 두 번째 손가락이 먼저 닿으면 확대·이동이다. 움직이지 않고 떼면 고르기만 하거나 아주 작은 마스크로 끝낸다.
                        when (val began = awaitEditStart(down)) {
                            EditStart.Yielded -> return@awaitEachGesture
                            is EditStart.Tapped -> {
                                began.up.consume()
                                if (hit != null) {
                                    actions.beginMaskEdit(hit.mask.id, resize = onCorner)
                                    actions.finishMaskEdit()
                                } else {
                                    actions.beginMask(start.x, start.y)
                                    actions.finishMask()
                                }
                                return@awaitEachGesture
                            }
                            is EditStart.Moved -> Unit
                        }
                        val fitted = currentViewport.fittedSize
                        var change = currentEvent.changes.first { it.id == down.id }
                        if (hit != null) {
                            actions.beginMaskEdit(hit.mask.id, resize = onCorner)
                            while (true) {
                                val delta = change.position - down.position
                                actions.dragMaskEdit(delta.x / fitted.width, delta.y / fitted.height)
                                change.consume()
                                if (!change.pressed) break
                                val event = awaitPointerEvent()
                                // 옮기는 중에 두 번째 손가락이 닿으면 거기서 마친다.
                                if (event.changes.count { it.pressed } >= 2) break
                                change = event.changes.firstOrNull { it.id == down.id } ?: break
                            }
                            actions.finishMaskEdit()
                            return@awaitEachGesture
                        }
                        actions.beginMask(start.x, start.y)
                        while (true) {
                            val point = currentViewport.toContentUnbounded(change.position.x.toDouble(), change.position.y.toDouble())
                            actions.extendMask(point.x.coerceIn(0.0, 1.0), point.y.coerceIn(0.0, 1.0))
                            change.consume()
                            if (!change.pressed) break
                            val event = awaitPointerEvent()
                            if (event.changes.count { it.pressed } >= 2) {
                                // 그리는 중에 두 번째 손가락이 닿으면 그리던 마스크는 남기지 않는다.
                                event.changes.forEach { it.consume() }
                                actions.cancelMask()
                                return@awaitEachGesture
                            }
                            change = event.changes.firstOrNull { it.id == down.id } ?: break
                        }
                        actions.finishMask()
                    }
                }
                null -> Modifier.semantics {
                    contentDescription = tapLabel
                    role = Role.Button
                    onClick {
                        onTap()
                        true
                    }
                }
                else -> Modifier
            }

            Canvas(Modifier.fillMaxSize().then(gestures)) {
                if (toolMode) {
                    drawCropFrame(
                        frame = cropFrame,
                        accent = colors.accent,
                        showGrid = state.draggingCrop || state.activeTool == VideoTool.ROTATE,
                        showHandles = state.activeTool == VideoTool.CROP,
                        zoom = zoomFactor,
                    )
                    if (circleGuide && state.activeTool == VideoTool.CROP) drawCircleGuide(cropFrame, zoomFactor)
                }
                visibleMasks.forEach { drawMask(it, viewport, selected = it.mask.id == state.selectedMaskId, accent = colors.accent, zoom = zoomFactor) }
                if (visibleOverlays.isNotEmpty()) {
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.withMatrix(outputToViewport.toAndroidMatrix()) {
                            overlayRenderer.draw(this, outputSize, drawnOverlays, emptyList(), null, revealed)
                        }
                    }
                }
                // 워터마크 도구에서는 플레이어 대신 화면이 워터마크를 그려 설정이 바로 보이게 한다.
                val editingWatermark = state.displayed.timeline.watermark.takeIf { state.activeTool == VideoTool.WATERMARK }
                if (editingWatermark != null) {
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.withMatrix(outputToViewport.toAndroidMatrix()) {
                            // 반복·대각선 무늬가 사진 밖 화면으로 번지지 않게 출력 영역으로 자른다.
                            clipRect(0f, 0f, outputSize.width.toFloat(), outputSize.height.toFloat())
                            watermarkRenderer.draw(this, outputSize, editingWatermark)
                        }
                    }
                }
            }

            if (visibleOverlays.isNotEmpty()) {
                val fitted = viewport.fittedSize
                // 출력 px을 화면 px로 바꾸는 배율. 화면에 맞춘 영상은 비율을 지키므로 가로·세로가 같다.
                val outputToScreen = (fitted.width / outputSize.width).toFloat()
                val area = Rect(content.left.toFloat(), content.top.toFloat(), content.right.toFloat(), content.bottom.toFloat())
                val snap = with(density) { 6.dp.toPx().toDouble() }
                val textName = stringResource(UiR.string.framekit_tool_text)
                val stickerName = stringResource(UiR.string.framekit_tool_sticker)
                // 고른 것을 마지막에 두어 손잡이가 다른 항목 아래에 가리지 않게 한다.
                visibleOverlays.sortedBy { it.id == state.selectedOverlayId }.forEach { overlay ->
                    key(overlay.id) {
                        val id = overlay.id
                        val box = overlayRenderer.layout(overlay, outputSize)
                        OverlayTransformBox(
                            transform = overlay.transform,
                            size = Size(box.width * outputToScreen, box.height * outputToScreen),
                            area = area,
                            label = (overlay as? ImageOverlay.Text)?.text?.ifBlank { textName } ?: stickerName,
                            selected = id == state.selectedOverlayId,
                            callbacks = OverlayBoxCallbacks(
                                onSelect = { actions.selectOverlay(id) },
                                onGestureStart = { actions.beginOverlayGesture(id) },
                                onGesture = { panX, panY, scale, rotation ->
                                    actions.updateOverlayGesture(panX, panY, scale, rotation, snap / fitted.width, snap / fitted.height)
                                },
                                onGestureEnd = actions::finishOverlayGesture,
                                onTap = if (overlay is ImageOverlay.Text) {
                                    { wasSelected -> if (wasSelected) actions.editText(id) }
                                } else {
                                    null
                                },
                            ),
                            color = colors.accent,
                        )
                    }
                }
            }
        }
    }
}

/**
 * TextureView의 surface가 준비되거나 크기가 바뀌면 미리보기에 연결하고, 사라지면 뗀다.
 * surface 객체는 여기서 만들고 해제한다.
 */
private class PreviewSurfaceListener(
    private val onAttach: (Surface, Int, Int) -> Unit,
    private val onDetach: (Surface) -> Unit,
) : TextureView.SurfaceTextureListener {
    private var surface: Surface? = null

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        val created = Surface(texture)
        surface = created
        onAttach(created, width, height)
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        surface?.let { onAttach(it, width, height) }
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        release()
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

    fun release() {
        val current = surface ?: return
        surface = null
        onDetach(current)
        current.release()
    }
}

private fun TimedPrivacyMask.bounds(): RectN? = when (val shape = mask.shape) {
    is MaskShape.Rectangle -> shape.rect
    is MaskShape.Ellipse -> shape.rect
    is MaskShape.Brush -> null
}

private fun DrawScope.drawMask(timed: TimedPrivacyMask, viewport: ViewportTransform, selected: Boolean, accent: Color, zoom: Float) {
    val unit = 1f / zoom.coerceAtLeast(1f)
    val rect = viewport.toViewport(timed.bounds() ?: return)
    val topLeft = Offset(rect.left.toFloat(), rect.top.toFloat())
    val size = Size(rect.width.toFloat(), rect.height.toFloat())
    val color = if (selected) accent else Color.White.copy(alpha = 0.8f)
    val stroke = Stroke((if (selected) 2.dp else 1.dp).toPx() * unit)
    if (timed.mask.shape is MaskShape.Ellipse) drawOval(color, topLeft, size, style = stroke) else drawRect(color, topLeft, size, style = stroke)
    if (selected) {
        // 크기 조절 손잡이. 모양과 상관없이 감싸는 사각형의 오른쪽 아래에 둔다.
        val handle = Offset(rect.right.toFloat(), rect.bottom.toFloat())
        drawCircle(Color.Black.copy(alpha = 0.4f), 9.dp.toPx() * unit, handle)
        drawCircle(accent, 7.dp.toPx() * unit, handle)
    }
}

// 자르기 틀에 내접하는 원 안내선. 원 밖은 호스트가 원으로 오릴 때 잘리는 곳이다. 결과는 사각형 그대로다.
private fun DrawScope.drawCircleGuide(frame: RectN, zoom: Float) {
    val unit = 1f / zoom.coerceAtLeast(1f)
    val center = Offset(frame.centerX.toFloat(), frame.centerY.toFloat())
    val radius = (minOf(frame.width, frame.height) / 2.0).toFloat()
    val corners = Path().apply {
        fillType = PathFillType.EvenOdd
        addRect(Rect(frame.left.toFloat(), frame.top.toFloat(), frame.right.toFloat(), frame.bottom.toFloat()))
        addOval(Rect(center, radius))
    }
    drawPath(corners, Color.Black.copy(alpha = 0.45f))
    drawCircle(Color.White, radius, center, style = Stroke(1.5.dp.toPx() * unit))
}
