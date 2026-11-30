package com.naury.framekit.ui.image.editor

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.withMatrix
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.core.canvas.PhotoCanvasLayout
import com.naury.framekit.core.effect.Adjustments
import com.naury.framekit.core.effect.FilterSelection
import com.naury.framekit.core.geometry.Affine2D
import com.naury.framekit.core.geometry.GeometryEdit
import com.naury.framekit.core.geometry.RectN
import com.naury.framekit.core.geometry.Size2D
import com.naury.framekit.core.geometry.ViewportTransform
import com.naury.framekit.core.model.PixelSize
import com.naury.framekit.core.overlay.ImageOverlay
import com.naury.framekit.image.overlay.OverlayRenderer
import com.naury.framekit.image.overlay.WatermarkRenderer
import com.naury.framekit.image.render.CanvasGeometryRenderer
import com.naury.framekit.image.render.ImageRenderPlan
import com.naury.framekit.image.render.ImageRenderPlanFactory
import com.naury.framekit.image.render.PhotoCanvasRenderer
import com.naury.framekit.image.render.PreviewMode
import com.naury.framekit.image.render.toAndroidMatrix
import com.naury.framekit.ui.canvas.CanvasZoom
import com.naury.framekit.ui.canvas.CropFrameHitTest
import com.naury.framekit.ui.canvas.EditStart
import com.naury.framekit.ui.canvas.OverlayBoxCallbacks
import com.naury.framekit.ui.canvas.OverlayFreeResize
import com.naury.framekit.ui.canvas.OverlayTransformBox
import com.naury.framekit.ui.canvas.ZoomResetButton
import com.naury.framekit.ui.canvas.awaitEditStart
import com.naury.framekit.ui.canvas.drawCropFrame
import com.naury.framekit.ui.canvas.excludeCropHandleGestures
import com.naury.framekit.ui.design.FrameKitTheme
import com.naury.framekit.ui.image.R
import com.naury.framekit.ui.image.contract.ImageTool
import com.naury.framekit.ui.image.tool.label
import com.naury.kinetica.ui.KZoomCanvas
import com.naury.kinetica.ui.kCustomActions
import com.naury.kinetica.ui.rememberKZoomCanvasState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.naury.framekit.ui.R as UiR

/**
 * 공용 렌더러로 프로젝트를 그리고 캔버스 제스처를 처리한다.
 *
 * 도구 밖에서는 편집 결과를 보여주고, 길게 누르면 원본을 보여준다. 기하 도구가 열려 있는 동안에는
 * 회전된 이미지 전체 위에 자르기 프레임을 표시한다. 틀이 있으면 결과 화면에서 바탕을 먼저 그리고 그 안에 사진을 놓는다.
 * 텍스트·스티커·도형은 렌더러가 그리고, 그 위에 놓인 변환 상자가 고르기·옮기기·크기·회전을 받는다.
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
    val zoom = rememberKZoomCanvasState(maxScale = CanvasZoom.MAX_ZOOM)
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.activeTool) { zoom.snapTo(1f) }
    // 빈 곳을 한 번 누르면 고른 것을 풀거나 조작부를 숨기고, 두 번 누르면 확대한다. 그 밖의 도구는 한 손가락이 편집이다.
    val tapTool = state.activeTool !in NON_TAP_TOOLS
    val viewConfiguration = LocalViewConfiguration.current
    // 조작부 숨기기는 두 번 탭의 첫 탭이 아닌지 알 때까지 미룬다. 다음 손가락이 닿으면 취소한다.
    val pendingChrome = remember { arrayOfNulls<Job>(1) }
    val currentSelectedId by rememberUpdatedState(state.selectedOverlayId)
    BoxWithConstraints(modifier.fillMaxSize()) {
        val viewportWidth = constraints.maxWidth
        val viewportHeight = constraints.maxHeight
        LaunchedEffect(viewportWidth, viewportHeight) { actions.onViewportSize(viewportWidth, viewportHeight) }
        if (documentMode) {
            DocumentCornerEditor(
                bitmap = state.preview.bitmap,
                quad = state.documentQuad,
                enabled = !state.documentBusy,
                padding = TOOL_PADDING,
                onMoveCorner = actions::moveDocumentCorner,
                modifier = Modifier.background(colors.canvasBackground),
            )
            return@BoxWithConstraints
        }
        KZoomCanvas(
            state = zoom,
            modifier = Modifier.fillMaxSize().background(colors.canvasBackground),
            enabled = !state.showingOriginal,
            doubleTapScale = if (tapTool) CanvasZoom.DOUBLE_TAP_ZOOM else null,
            // 텍스트 도구의 한 손가락은 요소를 다루므로, 확대해도 화면 이동은 두 손가락으로만 한다.
            singleFingerPan = state.activeTool != ImageTool.TEXT,
            onTap = if (tapTool) {
                { _: Offset ->
                    val hadSelection = currentSelectedId != null
                    actions.selectOverlay(null)
                    // 고른 것을 푸는 탭이 아니라 빈 곳을 한 번 누른 것이면 조작부를 숨기거나 보인다.
                    if (!hadSelection) {
                        val before = zoom.scale
                        pendingChrome[0]?.cancel()
                        pendingChrome[0] = scope.launch {
                            delay(viewConfiguration.doubleTapTimeoutMillis)
                            if (zoom.scale == before) actions.toggleChrome()
                        }
                    }
                }
            } else {
                null
            },
            overlay = {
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
                // 자르기·회전에서는 자동 맞춤이 배율을 정하고, 버튼이 왼쪽 아래 핸들을 가리므로 숨긴다.
                if (!toolMode) ZoomResetButton(zoom.scale, { scope.launch { zoom.animateToFit() } }, Modifier.align(Alignment.BottomStart))
            },
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val padding = with(density) { (if (toolMode) TOOL_PADDING else RESULT_PADDING).toPx().toDouble() }
                val viewportWidthPx = constraints.maxWidth.toDouble().coerceAtLeast(1.0)
                val viewportHeightPx = constraints.maxHeight.toDouble().coerceAtLeast(1.0)
                val contentSize = Size2D(plan.outputSize.width.toDouble(), plan.outputSize.height.toDouble())
                // 틀은 결과 화면에서만 보인다. 자르기·회전·문서 보정·원본 보기에서는 사진만 보인다.
                val photoCanvas = project.canvas?.takeIf { !toolMode && !state.showingOriginal }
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
                val overlayRenderer = remember { OverlayRenderer() }
                val watermarkRenderer = remember { WatermarkRenderer() }
                val showOverlays = !toolMode && !state.showingOriginal
                val shapeMode = state.activeTool == ImageTool.DRAW && state.brush.shapes
                // 손으로 고칠 수 있는 오버레이. 그리기 도구에서는 도형 모드일 때 도형만 고친다.
                val editable = when {
                    !showOverlays -> emptyList()
                    shapeMode -> project.overlays.filterIsInstance<ImageOverlay.Shape>()
                    tapTool -> project.overlays
                    else -> emptyList()
                }
                // 확대된 내용 층 안 1px은 화면에서 zoom px이라, 손가락 반경·선 굵기를 그만큼 줄여 화면 크기를 지킨다.
                val zoomFactor = zoom.canvasScale.coerceAtLeast(1f)
                val contentRect = viewport.toViewport(RectN.Full)
                val currentViewport by rememberUpdatedState(viewport)
                val currentFrame by rememberUpdatedState(cropFrame)
                val touchRadius = with(density) { 24.dp.toPx().toDouble() } / zoomFactor
                val currentTouchRadius by rememberUpdatedState(touchRadius)
                val currentShapeMode by rememberUpdatedState(shapeMode)
                // 자르기·회전 중에는 손을 뗄 때마다 남은 영역이 화면을 채우도록 부드럽게 확대해 맞춘다.
                val fitPadding = padding.toFloat()
                val areaSize = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
                LaunchedEffect(toolMode, project.geometry.crop, project.geometry.quarterTurns, state.draggingCrop, areaSize) {
                    if (!toolMode || state.draggingCrop) return@LaunchedEffect
                    val target = Rect(cropFrame.left.toFloat(), cropFrame.top.toFloat(), cropFrame.right.toFloat(), cropFrame.bottom.toFloat())
                    zoom.animateTo(CanvasZoom.fitScale(target, areaSize, fitPadding), target.center)
                }
                val overlayActions = overlayAccessibilityActions(
                    selected = editable.firstOrNull { it.id == state.selectedOverlayId },
                    overlays = editable,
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
                    ImageTool.ROTATE, ImageTool.TEXT, ImageTool.CANVAS -> Modifier
                    ImageTool.DRAW, ImageTool.PRIVACY -> Modifier.pointerInput(Unit) {
                        val minDistance = 2.dp.toPx().toDouble()
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            // 사진 바깥(letterbox)에서 시작한 획이나 도형은 만들지 않는다.
                            val start = currentViewport.toContent(down.position.x.toDouble(), down.position.y.toDouble())
                            if (start == null) {
                                if (currentShapeMode) actions.selectOverlay(null)
                                return@awaitEachGesture
                            }
                            val shape = currentShapeMode
                            // 두 번째 손가락이 먼저 닿으면 확대·이동이다. 움직이지 않고 떼면 점이나 아주 작은 도형으로 끝낸다.
                            when (val began = awaitEditStart(down)) {
                                EditStart.Yielded -> return@awaitEachGesture
                                is EditStart.Tapped -> {
                                    began.up.consume()
                                    if (shape) {
                                        actions.beginShape(start.x, start.y)
                                        actions.finishShape()
                                    } else {
                                        actions.beginStroke(start.x, start.y, down.pressure.coerceIn(0f, 1f).toDouble())
                                        actions.finishStroke()
                                    }
                                    return@awaitEachGesture
                                }
                                is EditStart.Moved -> Unit
                            }
                            val fitted = currentViewport.fittedSize
                            if (shape) actions.beginShape(start.x, start.y) else actions.beginStroke(start.x, start.y, down.pressure.coerceIn(0f, 1f).toDouble())
                            var drawing = true
                            var change = currentEvent.changes.first { it.id == down.id }
                            while (true) {
                                if (drawing) {
                                    val point = currentViewport.toContentUnbounded(change.position.x.toDouble(), change.position.y.toDouble())
                                    if (shape) {
                                        actions.dragShape(point.x, point.y, fitted.width / fitted.height)
                                    } else {
                                        actions.extendStroke(
                                            point.x.coerceIn(0.0, 1.0),
                                            point.y.coerceIn(0.0, 1.0),
                                            change.pressure.coerceIn(0f, 1f).toDouble(),
                                            minDistance / fitted.width,
                                            minDistance / fitted.height,
                                        )
                                    }
                                }
                                change.consume()
                                if (!change.pressed) break
                                val event = awaitPointerEvent()
                                // 그리는 중에 두 번째 손가락이 닿으면 그리던 것을 남기지 않는다.
                                if (drawing && event.changes.count { it.pressed } >= 2) {
                                    actions.cancelStroke()
                                    drawing = false
                                }
                                change = event.changes.firstOrNull { it.id == down.id } ?: break
                                event.changes.forEach { it.consume() }
                            }
                            if (drawing) {
                                if (shape) actions.finishShape() else actions.finishStroke()
                            }
                        }
                    }
                    else -> Modifier
                        .semantics { contentDescription = originalDescription }
                        .pointerInput(Unit) {
                            // 빈 곳을 길게 누르면 원본을 보여 준다. 짧은 탭과 두 번 탭은 확대 캔버스가 받는다.
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                pendingChrome[0]?.cancel()
                                if (awaitLongPressOrCancellation(down.id) == null) return@awaitEachGesture
                                actions.showOriginal(true)
                                try {
                                    waitForUpOrCancellation()?.consume()
                                } finally {
                                    actions.showOriginal(false)
                                }
                            }
                        }
                }

                Canvas(
                    Modifier
                        .fillMaxSize()
                        .then(gestures)
                        .kCustomActions(overlayActions),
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
                    if (toolMode) {
                        drawCropFrame(
                            frame = cropFrame,
                            accent = colors.accent,
                            showGrid = state.draggingCrop || state.activeTool == ImageTool.ROTATE,
                            showHandles = state.activeTool == ImageTool.CROP,
                            zoom = zoomFactor,
                        )
                        if (circleGuide && state.activeTool == ImageTool.CROP) drawCircleGuide(cropFrame, zoomFactor)
                    }
                }

                if (editable.isNotEmpty()) {
                    val fitted = viewport.fittedSize
                    // 출력 캔버스 px을 화면 px로 바꾸는 배율. 화면에 맞춘 캔버스는 비율을 지키므로 가로·세로가 같다.
                    val outputToScreen = (fitted.width / plan.outputSize.width).toFloat()
                    val area = Rect(contentRect.left.toFloat(), contentRect.top.toFloat(), contentRect.right.toFloat(), contentRect.bottom.toFloat())
                    val snap = with(density) { 6.dp.toPx().toDouble() }
                    // 가는 선도 손가락으로 잡을 수 있게 틀을 이만큼은 벌린다.
                    val minLine = with(density) { 56.dp.toPx() } / zoomFactor
                    val names = OverlayNames(
                        text = stringResource(UiR.string.framekit_tool_text),
                        sticker = stringResource(UiR.string.framekit_tool_sticker),
                    )
                    // 고른 것을 마지막에 두어 손잡이가 다른 항목 아래에 가리지 않게 한다.
                    editable.sortedBy { it.id == state.selectedOverlayId }.forEach { overlay ->
                        key(overlay.id) {
                            val id = overlay.id
                            val box = overlayRenderer.layout(overlay, plan.outputSize)
                            val shape = overlay as? ImageOverlay.Shape
                            OverlayTransformBox(
                                transform = overlay.transform,
                                size = Size(box.width * outputToScreen, box.height * outputToScreen),
                                area = area,
                                label = names.of(overlay),
                                selected = id == state.selectedOverlayId,
                                callbacks = OverlayBoxCallbacks(
                                    onSelect = { actions.selectOverlay(id) },
                                    onGestureStart = { actions.beginOverlayGesture(id) },
                                    onGesture = { panX, panY, scale, rotation ->
                                        actions.updateOverlayGesture(panX, panY, scale, rotation, snap / fitted.width, snap / fitted.height)
                                    },
                                    onGestureEnd = actions::finishOverlayGesture,
                                    onTap = if (tapTool && overlay is ImageOverlay.Text) {
                                        { wasSelected -> if (wasSelected) actions.editText(id) }
                                    } else {
                                        null
                                    },
                                    onDelete = { actions.deleteOverlay(id) },
                                    onDuplicate = { actions.duplicateOverlay(id) },
                                ),
                                color = colors.accent,
                                minThickness = if (shape?.kind?.isLine == true) minLine else 0f,
                                // 도형은 반대쪽 모서리를 둔 채 가로·세로를 따로 바꾼다.
                                freeResize = shape?.let {
                                    OverlayFreeResize(
                                        onStart = { actions.beginShapeResize(id) },
                                        onDrag = { dx, dy -> actions.resizeShape(dx / fitted.width, dy / fitted.height, fitted.width / fitted.height) },
                                        onEnd = actions::finishOverlayGesture,
                                    )
                                },
                                zoom = zoomFactor,
                            )
                        }
                    }
                }
            }
        }
    }
}

private val PREVIEW_PAINT = Paint(Paint.FILTER_BITMAP_FLAG)

// 한 손가락이 편집이거나 캔버스를 쓰지 않는 도구. 나머지 도구에서는 빈 곳 탭으로 선택을 풀고 두 번 탭으로 확대한다.
private val NON_TAP_TOOLS = setOf(ImageTool.CROP, ImageTool.ROTATE, ImageTool.DOCUMENT, ImageTool.TEXT, ImageTool.CANVAS, ImageTool.DRAW, ImageTool.PRIVACY)

// 자르기·회전·문서 보정은 가장자리 손잡이를 잡을 자리를 더 둔다.
private val TOOL_PADDING = 28.dp
private val RESULT_PADDING = 16.dp

/** TalkBack이 읽는 오버레이 이름. 텍스트는 글자를 그대로 읽는다. */
private class OverlayNames(val text: String, val sticker: String) {
    @Composable
    fun of(overlay: ImageOverlay): String = when (overlay) {
        is ImageOverlay.Text -> overlay.text.ifBlank { text }
        is ImageOverlay.Sticker -> sticker
        is ImageOverlay.Shape -> stringResource(overlay.kind.label())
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

/**
 * 변환 상자의 TalkBack 동작(옮기기·크기·회전·복제·지우기)에 없는 캔버스 동작. 고른 것이 없으면 다음 항목 고르기만 둔다.
 * 도형은 크기 손잡이 대신 가로·세로를 따로 바꾸므로 크게·작게도 여기에 둔다.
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
        if (index < overlays.lastIndex) add(action(stringResource(R.string.framekit_overlay_bring_forward)) { actions.reorderOverlay(id, 1) })
        if (index > 0) add(action(stringResource(R.string.framekit_overlay_send_backward)) { actions.reorderOverlay(id, -1) })
        if (selected is ImageOverlay.Shape) {
            add(action(stringResource(R.string.framekit_overlay_larger)) { actions.scaleOverlay(id, SCALE_STEP) })
            add(action(stringResource(R.string.framekit_overlay_smaller)) { actions.scaleOverlay(id, 1 / SCALE_STEP) })
        }
    }
}

// 사용자 지정 동작 한 번에 바꾸는 배율.
private const val SCALE_STEP = 1.1
