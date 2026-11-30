package com.naury.framekit.ui.image.editor

import com.naury.framekit.image.overlay.WatermarkRenderer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.positionChanged
import androidx.core.graphics.withMatrix
import com.naury.framekit.core.geometry.PointN
import com.naury.framekit.core.overlay.ImageOverlay
import com.naury.framekit.image.overlay.OverlayRenderer
import com.naury.framekit.image.render.toAndroidMatrix
import kotlin.math.abs
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlin.math.hypot
import androidx.compose.ui.graphics.PathFillType
import com.naury.framekit.core.document.DocumentQuad
import kotlin.math.atan2
import kotlin.math.roundToInt
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.Stable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import com.naury.framekit.ui.image.R
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import com.naury.framekit.core.effect.Adjustments
import com.naury.framekit.core.effect.FilterSelection
import com.naury.framekit.core.geometry.Affine2D
import com.naury.framekit.core.geometry.CropHandle
import com.naury.framekit.core.geometry.GeometryEdit
import com.naury.framekit.core.geometry.RectN
import com.naury.framekit.core.geometry.Size2D
import com.naury.framekit.core.geometry.ViewportTransform
import com.naury.framekit.ui.canvas.CropFrameHitTest
import com.naury.framekit.ui.canvas.drawCropFrame
import com.naury.framekit.ui.canvas.excludeCropHandleGestures
import com.naury.framekit.image.render.CanvasGeometryRenderer
import com.naury.framekit.image.render.ImageRenderPlanFactory
import com.naury.framekit.image.render.ImageRenderPlan
import com.naury.framekit.android.result.FrameKitException
import android.util.Log
import com.naury.framekit.image.render.PreviewMode
import com.naury.framekit.ui.canvas.CanvasZoomState
import androidx.compose.ui.geometry.Rect
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import com.naury.framekit.ui.canvas.ZoomableCanvas
import com.naury.framekit.ui.canvas.ZoomResetButton
import com.naury.framekit.ui.design.FrameKitTheme
import com.naury.framekit.ui.image.contract.ImageTool
import com.naury.framekit.ui.R as UiR
import com.naury.framekit.core.canvas.PhotoCanvasLayout
import com.naury.framekit.core.model.PixelSize
import com.naury.framekit.image.render.PhotoCanvasRenderer

/**
 * 공용 렌더러로 프로젝트를 그리고 캔버스 제스처를 처리한다.
 *
 * 도구 밖에서는 편집 결과를 보여주고, 길게 누르면 원본을 보여준다. 기하 도구가 열려 있는 동안에는
 * 회전된 이미지 전체 위에 자르기 프레임을 표시한다. 틀이 있으면 결과 화면에서 바탕을 먼저 그리고 그 안에 사진을 놓는다.
 *
 * @param canvasBackdrop 틀의 흐린 바탕. 아직 없으면 바탕을 비워 둔다.
 * @param circleGuide 자르기 도구에서 틀 안에 원 안내선을 그린다.
 */
@Composable
internal fun ImageCanvas(
    state: ImageEditorUiState.Ready,
    rendered: RenderedPreview?,
    cutoutMask: Bitmap?,
    actions: ImageCanvasActions,
    modifier: Modifier = Modifier,
    canvasBackdrop: Bitmap? = null,
    circleGuide: Boolean = false,
) {
    val colors = FrameKitTheme.colors
    val density = LocalDensity.current
    val metadata = state.source.metadata
    val toolMode = state.activeTool?.isGeometry == true
    // 문서 보정은 편집 전 원본 전체를 보여 주고 그 위에 네 모서리를 맞춘다.
    val documentMode = state.activeTool == ImageTool.DOCUMENT
    val project = if (documentMode) {
        state.displayed.copy(
            geometry = GeometryEdit(), cutout = null, adjustments = Adjustments(), filter = FilterSelection(),
            overlays = emptyList(), drawing = emptyList(), privacyMasks = emptyList(),
        )
    } else if (state.showingOriginal) {
        state.displayed.copy(geometry = GeometryEdit(), cutout = null, adjustments = Adjustments(), filter = FilterSelection(), privacyMasks = emptyList())
    } else {
        state.displayed
    }
    val mode = if (toolMode) PreviewMode.UNCROPPED else PreviewMode.RESULT
    // 색 효과가 있으면 같은 형태(geometry)로 렌더된 미리보기를 쓴다. 새 값이 렌더되는 동안에는 직전 결과를 보여 준다.
    val effectedBitmap = rendered
        ?.takeIf { project.needsRenderedPreview && it.mode == mode && it.project.geometry == project.geometry }
        ?.bitmap
    val previewLongEdge = maxOf(state.preview.bitmap.width, state.preview.bitmap.height)
    // 제스처 중의 초안이 검증을 통과하지 못해도 화면 구성에서 예외를 던져 앱이 멈추지 않게 직전 계획을 유지한다.
    val lastPlan = remember { arrayOfNulls<ImageRenderPlan>(1) }
    val plan = remember(project, toolMode, documentMode) {
        try {
            if (toolMode || documentMode) {
                ImageRenderPlanFactory.uncropped(project, metadata, previewLongEdge)
            } else {
                ImageRenderPlanFactory.create(project, metadata, ImageRenderPlanFactory.outputSize(project, metadata, Long.MAX_VALUE))
            }
        } catch (error: FrameKitException) {
            Log.w("FrameKit", "preview plan skipped: ${error.code}")
            null
        }
    }?.also { lastPlan[0] = it } ?: lastPlan[0] ?: return

    // 화면 확대는 편집 결과에 영향이 없다. 도구를 바꾸면(자르기 화면과 결과 화면은 배치가 달라) 처음 크기로 돌아온다.
    val zoomState = remember { CanvasZoomState() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.activeTool) { zoomState.reset() }
    // 스티커·텍스트를 잡고 있는 동안에는 두 손가락 제스처를 오버레이 변형에 양보한다.
    val overlayGesture = remember { BooleanArray(1) }
    // 그리기·가리기·자르기는 한 손가락이 편집 동작이라, 확대 중 한 손가락 이동은 그 밖의 화면에서만 쓴다.
    val singleFingerPan = state.activeTool !in setOf(ImageTool.DRAW, ImageTool.PRIVACY, ImageTool.CROP, ImageTool.ROTATE, ImageTool.DOCUMENT)
    // 문서 모서리를 끄는 동안의 모서리 번호(돋보기를 그리는 데 쓴다).
    var draggingCorner by remember { mutableStateOf<Int?>(null) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        // 돋보기는 확대되지 않은 화면 위에 그리므로, 안쪽 캔버스와 같은 크기의 화면 배치를 여기서도 구한다.
        val loupeViewport = ViewportTransform(
            contentSize = Size2D(plan.outputSize.width.toDouble(), plan.outputSize.height.toDouble()),
            viewportWidth = constraints.maxWidth.toDouble().coerceAtLeast(1.0),
            viewportHeight = constraints.maxHeight.toDouble().coerceAtLeast(1.0),
            padding = with(density) { 28.dp.toPx().toDouble() },
        )
        ZoomableCanvas(
            state = zoomState,
            enabled = !state.showingOriginal,
            modifier = Modifier.fillMaxSize().background(colors.canvasBackground),
            singleFingerPan = singleFingerPan,
            isChildGestureActive = { overlayGesture[0] },
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val padding = with(density) { (if (toolMode || documentMode) 28.dp else 16.dp).toPx().toDouble() }
                val viewportWidthPx = constraints.maxWidth.toDouble().coerceAtLeast(1.0)
                val viewportHeightPx = constraints.maxHeight.toDouble().coerceAtLeast(1.0)
                val contentSize = Size2D(plan.outputSize.width.toDouble(), plan.outputSize.height.toDouble())
                // 틀은 결과 화면에서만 보인다. 자르기·회전·문서 보정·원본 보기에서는 사진만 보인다.
                val photoCanvas = project.canvas?.takeIf { !toolMode && !documentMode && !state.showingOriginal }
                val canvasLayout = photoCanvas?.let { PhotoCanvasLayout.of(contentSize, it) }
                val canvasViewport = canvasLayout?.let { ViewportTransform(it.canvasSize, viewportWidthPx, viewportHeightPx, padding) }
                val viewport = if (canvasLayout == null || canvasViewport == null) {
                    ViewportTransform(contentSize, viewportWidthPx, viewportHeightPx, padding)
                } else {
                    // 사진은 바탕 가운데에 있으므로, 바탕과 같은 배율이 되도록 여백을 잡으면 사진 영역에 그대로 맞는다.
                    val scale = canvasViewport.fittedSize.width / canvasLayout.canvasSize.width
                    val inset = maxOf((viewportWidthPx - scale * contentSize.width) / 2.0, (viewportHeightPx - scale * contentSize.height) / 2.0)
                    ViewportTransform(contentSize, viewportWidthPx, viewportHeightPx, inset)
                }
                val outputToViewport = viewport.contentToViewport *
                    Affine2D.scale(1.0 / plan.outputSize.width, 1.0 / plan.outputSize.height)
                val cropFrame = viewport.toViewport(project.geometry.crop)
                val viewportWidth = constraints.maxWidth
                val viewportHeight = constraints.maxHeight
                LaunchedEffect(viewportWidth, viewportHeight) { actions.onViewportSize(viewportWidth, viewportHeight) }
                val overlayRenderer = remember { OverlayRenderer() }
                val watermarkRenderer = remember { WatermarkRenderer() }
                val showOverlays = !toolMode && !state.showingOriginal
                val shapeMode = state.activeTool == ImageTool.DRAW && state.brush.shapes
                val selected = state.selectedOverlayId?.let { id -> project.overlays.firstOrNull { it.id == id } }
                    ?.takeIf { overlay ->
                        showOverlays && when (state.activeTool) {
                            ImageTool.TEXT, ImageTool.PRIVACY -> false
                            // 그리기 도구에서는 도형 모드일 때 고른 도형만 손잡이를 보인다.
                            ImageTool.DRAW -> shapeMode && overlay is ImageOverlay.Shape
                            else -> true
                        }
                    }
                val minSelectionHalf = with(density) { 28.dp.toPx().toDouble() } / zoomState.zoom
                val selectionCorners = selected?.let { overlay ->
                    val corners = overlayRenderer.corners(overlay, plan.outputSize).map { outputToViewport.map(it) }
                    // 가는 선은 틀이 납작해 손잡이가 한쪽 끝에 겹치므로, 틀을 선과 수직으로 벌려 손잡이를 나눠 둔다.
                    if (overlay is ImageOverlay.Shape && overlay.kind.isLine) widenedCorners(corners, minSelectionHalf) else corners
                }
                val currentProject by rememberUpdatedState(project)
                val currentSelection by rememberUpdatedState(selected?.id)
                // 확대 중에는 레이어 안 좌표 1px이 화면에서 zoom px이라, 손잡이 크기·여백을 그만큼 줄여 화면 크기를 유지한다.
                val zoom = zoomState.zoom.toDouble()
                // 스티커를 가장자리로 옮겨도 삭제·복제 손잡이를 누를 수 있도록 손잡이만 화면에 보이는 영역 안쪽으로 당긴다.
                val handleMargin = with(density) { 20.dp.toPx().toDouble() } / zoom
                // 캔버스 위쪽 가운데에는 실행 취소·다시 실행 버튼이 떠 있어, 손잡이가 그 아래로 숨지 않게 위쪽 한계를 더 둔다.
                val handleTop = with(density) { 84.dp.toPx().toDouble() } / zoom
                val centerX = constraints.maxWidth / 2.0
                val centerY = constraints.maxHeight / 2.0
                // 화면에 보이는 영역을 확대 전 좌표로 바꾼 것: l = c + (s - c - pan) / zoom.
                val visibleLeft = centerX + (0 - centerX - zoomState.pan.x) / zoom
                val visibleTop = centerY + (0 - centerY - zoomState.pan.y) / zoom
                val visibleRight = centerX + (constraints.maxWidth - centerX - zoomState.pan.x) / zoom
                val visibleBottom = centerY + (constraints.maxHeight - centerY - zoomState.pan.y) / zoom
                // 0: 삭제, 1: 복제, 2: 한 손가락 크기·회전 손잡이.
                val selectionHandles = selectionCorners?.take(3)?.map { corner ->
                    PointN(
                        corner.x.coerceIn(visibleLeft + handleMargin, (visibleRight - handleMargin).coerceAtLeast(visibleLeft + handleMargin)),
                        corner.y.coerceIn(visibleTop + handleTop, (visibleBottom - handleMargin).coerceAtLeast(visibleTop + handleTop)),
                    )
                }
                val currentCorners by rememberUpdatedState(selectionHandles)
                val selectionCenter = selectionCorners?.let { c -> PointN(c.sumOf { it.x } / c.size, c.sumOf { it.y } / c.size) }
                val currentCenter by rememberUpdatedState(selectionCenter)
                val currentOutputToViewport by rememberUpdatedState(outputToViewport)
                val currentOutputSize by rememberUpdatedState(plan.outputSize)
                val currentShapeMode by rememberUpdatedState(shapeMode)
                // 도형은 크기 손잡이로 가로·세로를 따로 바꾼다(다른 오버레이는 크기·회전).
                val currentResizable by rememberUpdatedState(selected is ImageOverlay.Shape)
                val contentRect = viewport.toViewport(RectN.Full)
                val currentViewport by rememberUpdatedState(viewport)
                val currentFrame by rememberUpdatedState(cropFrame)
                val currentDocumentQuad by rememberUpdatedState(state.documentQuad.takeIf { documentMode })
                val touchRadius = with(density) { 24.dp.toPx().toDouble() } / zoom
                val currentTouchRadius by rememberUpdatedState(touchRadius)
                // 자르기·회전 중에는 손을 뗄 때마다 남은 영역이 화면을 채우도록 부드럽게 확대해 맞춘다.
                val fitPadding = padding.toFloat()
                val areaSize = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
                LaunchedEffect(toolMode, project.geometry.crop, project.geometry.quarterTurns, state.draggingCrop, areaSize) {
                    if (!toolMode || state.draggingCrop) return@LaunchedEffect
                    val target = Rect(cropFrame.left.toFloat(), cropFrame.top.toFloat(), cropFrame.right.toFloat(), cropFrame.bottom.toFloat())
                    val (fitZoom, fitPan) = zoomState.fitTarget(target, areaSize, fitPadding)
                    zoomState.animateTo(fitZoom, fitPan)
                }
                val overlayActions = overlayAccessibilityActions(
                    selected = selected,
                    overlays = project.overlays.takeIf { showOverlays && state.activeTool != ImageTool.TEXT && state.activeTool != ImageTool.PRIVACY }.orEmpty(),
                    canEditText = state.activeTool == null,
                    actions = actions,
                )
                val cropDescription = stringResource(UiR.string.framekit_crop_area)
                val originalDescription = stringResource(UiR.string.framekit_show_original)

                val gestures = when (state.activeTool) {
                    ImageTool.CROP -> Modifier
                        .excludeCropHandleGestures(cropFrame, touchRadius.toFloat())
                        .semantics { contentDescription = cropDescription }
                        .pointerInput(Unit) {
                            var total = Offset.Zero
                            var active = false
                            detectDragGestures(
                                onDragStart = { position ->
                                    val handle = CropFrameHitTest.find(currentFrame, position.x.toDouble(), position.y.toDouble(), currentTouchRadius)
                                    active = handle != null
                                    total = Offset.Zero
                                    if (handle != null) actions.beginCropDrag(handle)
                                },
                                onDrag = { change, amount ->
                                    if (!active) return@detectDragGestures
                                    change.consume()
                                    total += amount
                                    val fitted = currentViewport.fittedSize
                                    actions.dragCrop(total.x / fitted.width, total.y / fitted.height)
                                },
                                onDragEnd = { if (active) actions.endCropDrag() },
                                onDragCancel = { if (active) actions.endCropDrag() },
                            )
                        }
                    ImageTool.DOCUMENT -> Modifier
                        .excludeCornerGestures(state.documentQuad?.corners?.map(viewport::toViewport).orEmpty(), (touchRadius * DOCUMENT_REACH).toFloat())
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val quad = currentDocumentQuad ?: return@awaitEachGesture
                                // 모서리는 손가락보다 작아 보여서 넉넉한 반경 안에서 가장 가까운 모서리를 잡는다.
                                val reach = currentTouchRadius * DOCUMENT_REACH
                                val corner = quad.corners
                                    .mapIndexed { index, point -> index to currentViewport.toViewport(point) }
                                    .map { (index, p) -> index to hypot(p.x - down.position.x, p.y - down.position.y) }
                                    .filter { it.second <= reach }
                                    .minByOrNull { it.second }?.first ?: return@awaitEachGesture
                                down.consume()
                                // 손가락이 모서리를 가리지 않도록, 처음 닿은 위치와 모서리의 차이를 유지하며 옮긴다.
                                val anchor = currentViewport.toViewport(quad.corners[corner])
                                val offset = Offset((anchor.x - down.position.x).toFloat(), (anchor.y - down.position.y).toFloat())
                                draggingCorner = corner
                                do {
                                    val event = awaitPointerEvent()
                                    if (event.changes.count { it.pressed } >= 2) break
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    val target = change.position + offset
                                    val point = currentViewport.toContentUnbounded(target.x.toDouble(), target.y.toDouble())
                                    actions.moveDocumentCorner(corner, point.x, point.y)
                                    change.consume()
                                } while (change.pressed)
                                draggingCorner = null
                            }
                        }
                    ImageTool.ROTATE, ImageTool.TEXT, ImageTool.CANVAS -> Modifier
                    ImageTool.DRAW, ImageTool.PRIVACY -> Modifier.pointerInput(Unit) {
                        val minDistance = 2.dp.toPx().toDouble()
                        val snap = 6.dp.toPx().toDouble()
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            if (currentShapeMode) {
                                // 도형 모드: 손잡이나 도형을 잡으면 그 도형을 고쳐 쓰고, 빈 곳을 끌면 새 도형을 그린다.
                                val selectedId = currentSelection
                                val handles = currentCorners
                                if (selectedId != null && handles != null &&
                                    handleSelectionTouch(down, selectedId, handles, currentCenter, currentTouchRadius, currentResizable, currentViewport.fittedSize, actions, overlayGesture)
                                ) {
                                    return@awaitEachGesture
                                }
                                val output = currentOutputToViewport.inverted().map(down.position.x.toDouble(), down.position.y.toDouble())
                                val shapes = currentProject.overlays.filterIsInstance<ImageOverlay.Shape>()
                                val hit = overlayRenderer.hitTest(shapes, output.x, output.y, currentOutputSize, slopPx = currentTouchRadius / 2)
                                val fitted = currentViewport.fittedSize
                                if (hit != null) {
                                    actions.selectOverlay(hit)
                                    dragOverlay(down, hit, fitted.width, fitted.height, snap, actions, overlayGesture)
                                    return@awaitEachGesture
                                }
                                val start = currentViewport.toContent(down.position.x.toDouble(), down.position.y.toDouble())
                                if (start == null) {
                                    actions.selectOverlay(null)
                                    return@awaitEachGesture
                                }
                                down.consume()
                                actions.beginShape(start.x, start.y)
                                var drawing = true
                                do {
                                    val event = awaitPointerEvent()
                                    if (event.changes.count { it.pressed } >= 2) {
                                        if (drawing) {
                                            actions.cancelStroke()
                                            drawing = false
                                        }
                                        continue
                                    }
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (drawing) {
                                        val point = currentViewport.toContentUnbounded(change.position.x.toDouble(), change.position.y.toDouble())
                                        actions.dragShape(point.x, point.y, fitted.width / fitted.height)
                                    }
                                    change.consume()
                                } while (event.changes.any { it.pressed })
                                if (drawing) actions.finishShape()
                                return@awaitEachGesture
                            }
                            // 사진 바깥(letterbox)에서 시작한 획은 만들지 않는다.
                            val start = currentViewport.toContent(down.position.x.toDouble(), down.position.y.toDouble())
                            down.consume()
                            var stroking = start != null
                            if (start != null) actions.beginStroke(start.x, start.y, down.pressure.coerceIn(0f, 1f).toDouble())
                            val fitted = currentViewport.fittedSize
                            do {
                                val event = awaitPointerEvent()
                                // 두 번째 손가락이 닿으면 바깥 틀이 확대·이동을 맡는다. 그리던 획은 남기지 않는다.
                                if (event.changes.count { it.pressed } >= 2) {
                                    if (stroking) {
                                        actions.cancelStroke()
                                        stroking = false
                                    }
                                    continue
                                }
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (stroking) {
                                    val point = currentViewport.toContentUnbounded(change.position.x.toDouble(), change.position.y.toDouble())
                                    actions.extendStroke(
                                        point.x.coerceIn(0.0, 1.0),
                                        point.y.coerceIn(0.0, 1.0),
                                        change.pressure.coerceIn(0f, 1f).toDouble(),
                                        minDistance / fitted.width,
                                        minDistance / fitted.height,
                                    )
                                }
                                change.consume()
                            } while (event.changes.any { it.pressed })
                            if (stroking) actions.finishStroke()
                        }
                    }
                    else -> Modifier
                        .semantics { contentDescription = originalDescription }
                        .pointerInput(Unit) {
                            val handleRadius = currentTouchRadius
                            val snap = 6.dp.toPx().toDouble()
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val position = down.position
                                val corners = currentCorners
                                val selectedId = currentSelection
                                if (selectedId != null && corners != null &&
                                    handleSelectionTouch(down, selectedId, corners, currentCenter, handleRadius, currentResizable, currentViewport.fittedSize, actions, overlayGesture)
                                ) {
                                    return@awaitEachGesture
                                }
                                val output = currentOutputToViewport.inverted().map(position.x.toDouble(), position.y.toDouble())
                                val hit = overlayRenderer.hitTest(currentProject.overlays, output.x, output.y, currentOutputSize, slopPx = handleRadius / 2)
                                if (hit == null) {
                                    actions.selectOverlay(null)
                                    if (awaitLongPressOrCancellation(down.id) != null) {
                                        actions.showOriginal(true)
                                        waitForUpOrCancellation()
                                        actions.showOriginal(false)
                                        return@awaitEachGesture
                                    }
                                    // 짧게 탭했으면 곧바로 이어지는 두 번째 탭을 기다려 그 지점을 확대하거나 원래 크기로 돌린다.
                                    val tapped = currentEvent.changes.firstOrNull { it.id == down.id }?.let { !it.pressed && !it.isConsumed } == true
                                    if (!tapped) return@awaitEachGesture
                                    val second = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) { awaitFirstDown(requireUnconsumed = false) }
                                    if (second != null && (second.position - position).getDistance() < viewConfiguration.touchSlop * 3) {
                                        val (targetZoom, targetPan) = zoomState.doubleTapTarget(second.position, Size(size.width.toFloat(), size.height.toFloat()))
                                        scope.launch { zoomState.animateTo(targetZoom, targetPan) }
                                        waitForUpOrCancellation()
                                    } else if (second == null && selectedId == null) {
                                        // 선택된 것을 푸는 탭이 아니라 빈 곳을 한 번 누른 것이면 조작부를 숨기거나 보인다.
                                        actions.toggleChrome()
                                    }
                                    return@awaitEachGesture
                                }
                                val wasSelected = hit == selectedId
                                val fitted = currentViewport.fittedSize
                                val moved = dragOverlay(down, hit, fitted.width, fitted.height, snap, actions, overlayGesture)
                                val overlay = currentProject.overlays.firstOrNull { it.id == hit }
                                if (!moved && wasSelected && overlay is ImageOverlay.Text) actions.editText(hit)
                            }
                        }
                }

                Canvas(
                    Modifier
                        .fillMaxSize()
                        .then(gestures)
                        .then(if (overlayActions.isNotEmpty()) Modifier.semantics { customActions = overlayActions } else Modifier),
                ) {
                    if (photoCanvas != null && canvasViewport != null) {
                        drawIntoCanvas { canvas ->
                            val area = canvasViewport.toViewport(RectN.Full)
                            PhotoCanvasRenderer.drawBackground(
                                canvas.nativeCanvas,
                                RectF(area.left.toFloat(), area.top.toFloat(), area.right.toFloat(), area.bottom.toFloat()),
                                photoCanvas.background,
                                canvasBackdrop,
                            )
                        }
                    }
                    drawIntoCanvas { canvas ->
                        if (effectedBitmap != null && !effectedBitmap.isRecycled) {
                            val target = RectF(contentRect.left.toFloat(), contentRect.top.toFloat(), contentRect.right.toFloat(), contentRect.bottom.toFloat())
                            canvas.nativeCanvas.drawBitmap(effectedBitmap, null, target, PREVIEW_PAINT)
                        } else {
                            CanvasGeometryRenderer.draw(canvas.nativeCanvas, state.preview, plan, outputToViewport, cutoutMask.takeIf { project.cutout != null })
                        }
                    }
                    if (showOverlays && (project.overlays.isNotEmpty() || project.drawing.isNotEmpty())) {
                        drawIntoCanvas { canvas ->
                            canvas.nativeCanvas.withMatrix(outputToViewport.toAndroidMatrix()) {
                                overlayRenderer.draw(this, plan.outputSize, project.overlays, project.drawing)
                            }
                        }
                    }
                    if (showOverlays && project.watermark != null) {
                        // 틀이 있으면 저장할 때처럼 바탕 전체 기준으로 그린다.
                        val markSize = canvasLayout?.let { PixelSize(maxOf(1, Math.round(it.canvasSize.width).toInt()), maxOf(1, Math.round(it.canvasSize.height).toInt())) } ?: plan.outputSize
                        val markToViewport = canvasViewport?.let { it.contentToViewport * Affine2D.scale(1.0 / markSize.width, 1.0 / markSize.height) } ?: outputToViewport
                        drawIntoCanvas { canvas ->
                            canvas.nativeCanvas.withMatrix(markToViewport.toAndroidMatrix()) {
                                // 반복·대각선 무늬가 사진 밖 화면으로 번지지 않게 출력 영역으로 자른다.
                                clipRect(0f, 0f, markSize.width.toFloat(), markSize.height.toFloat())
                                watermarkRenderer.draw(this, markSize, project.watermark)
                            }
                        }
                    }
                        if (selectionCorners != null && selectionHandles != null) drawSelection(selectionCorners, selectionHandles, colors.accent, zoomState.zoom)
                    val documentQuad = state.documentQuad
                    if (documentMode && documentQuad != null) {
                        drawDocumentQuad(documentQuad, viewport, colors.accent, zoomState.zoom, draggingCorner)
                    }
                    if (toolMode) {
                        drawCropFrame(
                            frame = cropFrame,
                            accent = colors.accent,
                            showGrid = state.draggingCrop || state.activeTool == ImageTool.ROTATE,
                            showHandles = state.activeTool == ImageTool.CROP,
                            zoom = zoomState.zoom,
                        )
                        if (circleGuide && state.activeTool == ImageTool.CROP) drawCircleGuide(cropFrame, zoomState.zoom)
                    }
                }

                if (state.showingOriginal && !state.displayed.geometry.isIdentity) {
                    Text(
                        stringResource(UiR.string.framekit_original_badge),
                        color = colors.foreground,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(16.dp)
                            .background(colors.surface.copy(alpha = 0.8f), MaterialTheme.shapes.small)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
        val loupeQuad = state.documentQuad
        val loupeCorner = draggingCorner
        if (documentMode && loupeQuad != null && loupeCorner != null) {
            Canvas(Modifier.fillMaxSize()) {
                drawLoupe(state.preview.bitmap, loupeQuad.corners[loupeCorner], loupeViewport, zoomState.zoom, zoomState.pan, colors.accent)
            }
        }
        // 자르기·회전에서는 자동 맞춤이 배율을 정하고, 버튼이 왼쪽 아래 핸들을 가리므로 숨긴다.
        if (!toolMode) ZoomResetButton(zoomState, Modifier.align(Alignment.BottomStart))
    }
}

private val PREVIEW_PAINT = Paint(Paint.FILTER_BITMAP_FLAG)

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

/**
 * 손으로 끌지 않고도 오버레이를 다룰 수 있게 TalkBack 사용자 지정 동작을 만든다. 고른 것이 없으면 다음 항목 고르기만 둔다.
 *
 * @param overlays 지금 화면에서 고를 수 있는 오버레이. 비어 있으면 동작을 두지 않는다.
 * @param canEditText 도구가 닫혀 있어 텍스트를 고치러 들어갈 수 있으면 `true`.
 */
@Composable
private fun overlayAccessibilityActions(
    selected: ImageOverlay?,
    overlays: List<ImageOverlay>,
    canEditText: Boolean,
    actions: ImageCanvasActions,
): List<CustomAccessibilityAction> {
    if (overlays.isEmpty()) return emptyList()
    val selectNext = stringResource(R.string.framekit_overlay_select_next)
    val next = CustomAccessibilityAction(selectNext) {
        val index = overlays.indexOfFirst { it.id == selected?.id }
        actions.selectOverlay(overlays[(index + 1) % overlays.size].id)
        true
    }
    if (selected == null) return listOf(next)
    val id = selected.id
    val index = overlays.indexOfFirst { it.id == id }
    fun action(label: String, run: () -> Unit) = CustomAccessibilityAction(label) {
        run()
        true
    }
    return buildList {
        add(next)
        if (selected is ImageOverlay.Text && canEditText) add(action(stringResource(R.string.framekit_overlay_edit_text)) { actions.editText(id) })
        add(action(stringResource(UiR.string.framekit_overlay_delete)) { actions.deleteOverlay(id) })
        add(action(stringResource(UiR.string.framekit_overlay_duplicate)) { actions.duplicateOverlay(id) })
        if (index < overlays.lastIndex) add(action(stringResource(R.string.framekit_overlay_bring_forward)) { actions.reorderOverlay(id, 1) })
        if (index > 0) add(action(stringResource(R.string.framekit_overlay_send_backward)) { actions.reorderOverlay(id, -1) })
        add(action(stringResource(R.string.framekit_overlay_move_left)) { actions.nudgeOverlay(id, -NUDGE_STEP, 0.0) })
        add(action(stringResource(R.string.framekit_overlay_move_right)) { actions.nudgeOverlay(id, NUDGE_STEP, 0.0) })
        add(action(stringResource(R.string.framekit_overlay_move_up)) { actions.nudgeOverlay(id, 0.0, -NUDGE_STEP) })
        add(action(stringResource(R.string.framekit_overlay_move_down)) { actions.nudgeOverlay(id, 0.0, NUDGE_STEP) })
        add(action(stringResource(R.string.framekit_overlay_larger)) { actions.scaleOverlay(id, SCALE_STEP) })
        add(action(stringResource(R.string.framekit_overlay_smaller)) { actions.scaleOverlay(id, 1 / SCALE_STEP) })
    }
}

// 사용자 지정 동작 한 번에 옮기는 거리(정규화 단위)와 바꾸는 배율.
private const val NUDGE_STEP = 0.02
private const val SCALE_STEP = 1.1

// 문서 모서리를 잡는 반경(손잡이 반경의 배수). 모서리가 손가락보다 작아 보여 넉넉히 잡는다.
private const val DOCUMENT_REACH = 1.8

/** 문서 모서리 근처에서 시스템 뒤로 가기 몸짓이 먼저 잡히지 않게 한다. [points]는 이 레이아웃 좌표다. */
private fun Modifier.excludeCornerGestures(points: List<PointN>, radius: Float): Modifier = points.fold(this) { modifier, point ->
    val x = point.x.toFloat()
    val y = point.y.toFloat()
    modifier.systemGestureExclusion { Rect(x - radius, y - radius, x + radius, y + radius) }
}

/**
 * 고른 오버레이의 손잡이를 눌렀으면 처리하고 `true`를 돌려준다. [handles]는 0: 삭제, 1: 복제, 2: 크기 손잡이다.
 *
 * @param resizable `true`면 크기 손잡이가 가로·세로를 따로 바꾸고(도형), 아니면 한 손가락으로 크기와 회전을 함께 바꾼다.
 * @param fitted 화면에 맞춘 캔버스 크기(px). 이동량을 정규화 값으로 바꾸는 데 쓴다.
 */
private suspend fun AwaitPointerEventScope.handleSelectionTouch(
    down: PointerInputChange,
    selectedId: String,
    handles: List<PointN>,
    center: PointN?,
    radius: Double,
    resizable: Boolean,
    fitted: Size2D,
    actions: ImageCanvasActions,
    overlayGesture: BooleanArray,
): Boolean {
    val position = down.position
    when {
        near(handles[2], position, radius) && resizable -> {
            down.consume()
            overlayGesture[0] = true
            actions.beginShapeResize(selectedId)
            do {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                val moved = change.position - position
                actions.resizeShape(moved.x / fitted.width, moved.y / fitted.height, fitted.width / fitted.height)
                change.consume()
            } while (change.pressed)
            actions.finishOverlayGesture()
            overlayGesture[0] = false
            return true
        }
        near(handles[0], position, radius) -> {
            down.consume()
            if (waitForUpOrCancellation() != null) actions.deleteOverlay(selectedId)
            return true
        }
        near(handles[1], position, radius) -> {
            down.consume()
            if (waitForUpOrCancellation() != null) actions.duplicateOverlay(selectedId)
            return true
        }
        near(handles[2], position, radius) && center != null -> {
            // 중심에서 손가락까지의 거리·각도 변화로 크기와 회전을 바꾼다. 한 손으로도 조절할 수 있다.
            val pivot = Offset(center.x.toFloat(), center.y.toFloat())
            val start = position - pivot
            if (start.getDistance() < 1f) return true
            down.consume()
            overlayGesture[0] = true
            actions.beginOverlayGesture(selectedId)
            do {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                val now = change.position - pivot
                val zoom = now.getDistance() / start.getDistance()
                val rotation = Math.toDegrees(atan2(now.y.toDouble(), now.x.toDouble()) - atan2(start.y.toDouble(), start.x.toDouble()))
                actions.updateOverlayGesture(0.0, 0.0, zoom.toDouble(), rotation, 0.0, 0.0)
                change.consume()
            } while (change.pressed)
            actions.finishOverlayGesture()
            overlayGesture[0] = false
            return true
        }
    }
    return false
}

/**
 * [id] 오버레이를 잡아 한 손가락으로 옮기거나 두 손가락으로 확대·회전한다. 손가락이 움직였으면 `true`.
 *
 * @param fittedWidth 화면에 맞춘 캔버스 너비(px). 이동량을 정규화 값으로 바꾸는 데 쓴다.
 * @param snapPx 가운데 맞춤이 걸리는 거리(px).
 */
private suspend fun AwaitPointerEventScope.dragOverlay(
    down: PointerInputChange,
    id: String,
    fittedWidth: Double,
    fittedHeight: Double,
    snapPx: Double,
    actions: ImageCanvasActions,
    overlayGesture: BooleanArray,
): Boolean {
    overlayGesture[0] = true
    actions.beginOverlayGesture(id)
    var pan = Offset.Zero
    var zoom = 1f
    var rotation = 0f
    var moved = false
    val slop = viewConfiguration.touchSlop
    do {
        val event = awaitPointerEvent()
        pan += event.calculatePan()
        zoom *= event.calculateZoom()
        rotation += event.calculateRotation()
        if (!moved && (pan.getDistance() > slop || abs(zoom - 1f) > 0.02f || abs(rotation) > 2f)) moved = true
        if (moved) {
            actions.updateOverlayGesture(
                pan.x / fittedWidth,
                pan.y / fittedHeight,
                zoom.toDouble(),
                rotation.toDouble(),
                snapPx / fittedWidth,
                snapPx / fittedHeight,
            )
            event.changes.forEach { if (it.positionChanged()) it.consume() }
        }
    } while (event.changes.any { it.pressed })
    actions.finishOverlayGesture()
    overlayGesture[0] = false
    return moved
}

/** 왼쪽 위부터 시계 방향인 [corners]의 틀을 짧은 쪽 반폭이 [minHalf] 이상이 되도록 벌린다. */
private fun widenedCorners(corners: List<PointN>, minHalf: Double): List<PointN> {
    val (tl, tr, br, bl) = corners
    val leftMid = PointN((tl.x + bl.x) / 2, (tl.y + bl.y) / 2)
    val rightMid = PointN((tr.x + br.x) / 2, (tr.y + br.y) / 2)
    val half = hypot(bl.x - tl.x, bl.y - tl.y) / 2
    if (half >= minHalf) return corners
    // 선 방향에 수직인 단위 벡터. 틀 높이가 0이어도 선 방향에서 구할 수 있다.
    val length = hypot(rightMid.x - leftMid.x, rightMid.y - leftMid.y).takeIf { it > 0 } ?: return corners
    val nx = -(rightMid.y - leftMid.y) / length * minHalf
    val ny = (rightMid.x - leftMid.x) / length * minHalf
    return listOf(
        PointN(leftMid.x - nx, leftMid.y - ny),
        PointN(rightMid.x - nx, rightMid.y - ny),
        PointN(rightMid.x + nx, rightMid.y + ny),
        PointN(leftMid.x + nx, leftMid.y + ny),
    )
}

private fun near(point: PointN, position: Offset, radius: Double): Boolean {
    val dx = point.x - position.x
    val dy = point.y - position.y
    return dx * dx + dy * dy <= radius * radius
}

// 선택 상자와 모서리 버튼: 왼쪽 위는 삭제(×), 오른쪽 위는 복제(+).
private fun DrawScope.drawSelection(corners: List<PointN>, handles: List<PointN>, accent: Color, zoom: Float) {
    // 확대된 레이어 안에 그리므로 화면에서 같은 크기로 보이게 줄인다.
    val unit = 1f / zoom.coerceAtLeast(1f)
    val path = Path().apply {
        moveTo(corners[0].x.toFloat(), corners[0].y.toFloat())
        corners.drop(1).forEach { lineTo(it.x.toFloat(), it.y.toFloat()) }
        close()
    }
    drawPath(path, Color.Black.copy(alpha = 0.4f), style = Stroke(3.dp.toPx() * unit))
    drawPath(path, Color.White, style = Stroke(1.dp.toPx() * unit))
    val radius = 12.dp.toPx() * unit
    val mark = 5.dp.toPx() * unit
    val stroke = 2.dp.toPx() * unit
    handles.forEachIndexed { index, corner ->
        val center = Offset(corner.x.toFloat(), corner.y.toFloat())
        drawCircle(if (index == 0) Color(0xFFFF3B30) else accent, radius, center)
        if (index == 0) {
            drawLine(Color.White, center - Offset(mark, mark), center + Offset(mark, mark), stroke)
            drawLine(Color.White, center - Offset(mark, -mark), center + Offset(mark, -mark), stroke)
        } else if (index == 1) {
            drawLine(Color.White, center - Offset(mark, 0f), center + Offset(mark, 0f), stroke)
            drawLine(Color.White, center - Offset(0f, mark), center + Offset(0f, mark), stroke)
        } else {
            // 크기 손잡이.
            drawLine(Color.White, center - Offset(mark, mark), center + Offset(mark, mark), stroke)
            drawLine(Color.White, center + Offset(mark, mark), center + Offset(0f, mark), stroke)
            drawLine(Color.White, center + Offset(mark, mark), center + Offset(mark, 0f), stroke)
        }
    }
}

// 문서 바깥을 어둡게, 네 변과 모서리 손잡이를 그린다. 끌고 있는 모서리는 크게 보여 준다.
private fun DrawScope.drawDocumentQuad(quad: DocumentQuad, viewport: ViewportTransform, accent: Color, zoom: Float, dragging: Int?) {
    val unit = 1f / zoom.coerceAtLeast(1f)
    val points = quad.corners.map { viewport.toViewport(it) }.map { Offset(it.x.toFloat(), it.y.toFloat()) }
    val outline = Path().apply {
        moveTo(points[0].x, points[0].y)
        points.drop(1).forEach { lineTo(it.x, it.y) }
        close()
    }
    val outside = Path().apply {
        fillType = PathFillType.EvenOdd
        addRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size))
        addPath(outline)
    }
    drawPath(outside, Color.Black.copy(alpha = 0.5f))
    drawPath(outline, accent.copy(alpha = 0.12f))
    drawPath(outline, accent, style = Stroke(2.dp.toPx() * unit))
    points.forEachIndexed { index, point ->
        val radius = (if (index == dragging) 13.dp else 10.dp).toPx() * unit
        drawCircle(Color.Black.copy(alpha = 0.35f), radius + 2.dp.toPx() * unit, point)
        drawCircle(Color.White, radius, point)
        drawCircle(accent, radius, point, style = Stroke(3.dp.toPx() * unit))
    }
}

/**
 * 끌고 있는 모서리 주변을 확대해 보여 주는 돋보기. 손가락에 가려 보이지 않는 종이 끝을 정확히 맞추게 한다.
 * 모서리가 화면 왼쪽 위에 있으면 오른쪽 위에, 아니면 왼쪽 위에 둔다.
 *
 * 확대되지 않은 화면 위에 그린다. [zoom]·[pan]은 캔버스 확대 상태로, 모서리의 화면 위치와 배율을 구하는 데 쓴다.
 */
private fun DrawScope.drawLoupe(bitmap: Bitmap, corner: PointN, viewport: ViewportTransform, zoom: Float, pan: Offset, accent: Color) {
    if (bitmap.isRecycled) return
    val radius = 56.dp.toPx()
    val margin = 16.dp.toPx()
    val inLayer = viewport.toViewport(corner)
    // 확대된 레이어 좌표 → 화면 좌표: s = c + (l - c) × zoom + pan.
    val atX = size.width / 2 + (inLayer.x.toFloat() - size.width / 2) * zoom + pan.x
    val atY = size.height / 2 + (inLayer.y.toFloat() - size.height / 2) * zoom + pan.y
    val onLeftTop = atX < size.width / 2 && atY < radius * 2 + margin * 2
    val center = Offset(if (onLeftTop) size.width - margin - radius else margin + radius, margin + radius)
    val magnification = 3f
    // 콘텐츠 정규화 좌표 → bitmap 픽셀 → 돋보기 화면 좌표. 화면에 보이는 크기의 3배로 보이되 원본 픽셀이 너무 커지지 않게 한다.
    val content = viewport.toViewport(RectN.Full)
    val pxPerSource = ((content.width / bitmap.width).toFloat() * zoom.coerceAtLeast(1f) * magnification).coerceAtMost(MAX_LOUPE_PX_PER_SOURCE)
    val bx = (corner.x * bitmap.width).toFloat()
    val by = (corner.y * bitmap.height).toFloat()
    drawCircle(Color.Black, radius, center)
    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        val checkpoint = native.save()
        native.clipPath(android.graphics.Path().apply { addCircle(center.x, center.y, radius, android.graphics.Path.Direction.CW) })
        val matrix = android.graphics.Matrix().apply {
            setTranslate(-bx, -by)
            postScale(pxPerSource, pxPerSource)
            postTranslate(center.x, center.y)
        }
        native.drawBitmap(bitmap, matrix, LOUPE_PAINT)
        native.restoreToCount(checkpoint)
    }
    val cross = 10.dp.toPx()
    drawLine(accent, center - Offset(cross, 0f), center + Offset(cross, 0f), 2.dp.toPx())
    drawLine(accent, center - Offset(0f, cross), center + Offset(0f, cross), 2.dp.toPx())
    drawCircle(Color.White, radius, center, style = Stroke(3.dp.toPx()))
}

private val LOUPE_PAINT = Paint(Paint.FILTER_BITMAP_FLAG)

// 돋보기에서 원본 한 픽셀이 차지할 수 있는 최대 화면 픽셀.
private const val MAX_LOUPE_PX_PER_SOURCE = 12f
