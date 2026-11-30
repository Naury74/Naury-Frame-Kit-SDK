package com.naury.framekit.ui.canvas

import androidx.annotation.RestrictTo
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.naury.framekit.core.overlay.OverlayTransform
import com.naury.kinetica.ui.KTransform
import com.naury.kinetica.ui.KTransformBox
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 오버레이 하나를 옮기고 키우고 돌리는 상자. 오버레이는 캔버스가 렌더러로 그리고, 이 상자는 틀·손잡이·손가락·TalkBack 동작만 맡는다.
 * 부모를 채우도록 두며 좌표는 부모 px다(확대 캔버스 안이면 내용 좌표).
 *
 * 제스처 하나는 [OverlayBoxCallbacks.onGestureStart]로 시작해 [OverlayBoxCallbacks.onGesture]로 시작 이후 변화량을 받고
 * [OverlayBoxCallbacks.onGestureEnd]로 끝난다. 키보드·TalkBack 한 걸음도 제스처 하나다.
 *
 * @param transform 지금 오버레이 변환.
 * @param size 회전 전 오버레이 크기(부모 px, 지금 배율 포함).
 * @param area 정규화 캔버스 0..1이 놓이는 사각형(부모 px).
 * @param label TalkBack이 읽는 이름.
 * @param minThickness 틀의 가로·세로 최소 길이(부모 px). 가는 선도 잡을 수 있게 한다.
 * @param freeResize null이 아니면 균일 크기 손잡이 대신 끝 쪽 아래에 가로·세로를 따로 바꾸는 손잡이를 둔다.
 * @param zoom 화면 px 대 부모 px 비율. [freeResize] 손잡이를 화면 크기로 지키는 데 쓴다.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
@Composable
public fun OverlayTransformBox(
    transform: OverlayTransform,
    size: Size,
    area: Rect,
    label: String,
    selected: Boolean,
    callbacks: OverlayBoxCallbacks,
    color: Color,
    modifier: Modifier = Modifier,
    minThickness: Float = 0f,
    freeResize: OverlayFreeResize? = null,
    zoom: Float = 1f,
) {
    val holder = remember { OverlayBoxHolder() }
    val latest by rememberUpdatedState(callbacks)
    val model = OverlayBoxMapping.toBox(transform, area)
    val shown = holder.raw ?: model
    val density = LocalDensity.current
    val scale = transform.scale.toFloat().coerceAtLeast(MIN_SCALE)
    val baseWidth = max(size.width, minThickness) / scale
    val baseHeight = max(size.height, minThickness) / scale
    val currentSelected by rememberUpdatedState(selected)
    // 상자가 사라지는 동안 제스처가 열려 있으면 닫아 초안이 남지 않게 한다.
    DisposableEffect(Unit) {
        onDispose {
            if (holder.start != null) {
                holder.start = null
                latest.onGestureEnd()
            }
        }
    }
    // 캔버스는 글자 방향과 상관없는 그림 공간이라, 손잡이 자리를 방향마다 뒤집지 않는다.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier.fillMaxSize().onPlaced { holder.parent = it }) {
            KTransformBox(
                transform = shown,
                onTransform = { next ->
                    val start = holder.start ?: shown.also {
                        holder.start = it
                        latest.onGestureStart()
                    }
                    holder.touchChanged = true
                    holder.raw = OverlayBoxMapping.clampToArea(next, area)
                    val d = OverlayBoxMapping.delta(start, next, area)
                    latest.onGesture(d.panX, d.panY, d.zoom, d.rotation)
                },
                contentDescription = label,
                modifier = Modifier.fillMaxSize(),
                selected = selected,
                onSelect = { latest.onSelect() },
                onTransformFinished = {
                    if (holder.start != null) {
                        holder.start = null
                        holder.raw = null
                        latest.onGestureEnd()
                    }
                },
                onDelete = callbacks.onDelete?.let { { latest.onDelete?.invoke() } },
                onDuplicate = callbacks.onDuplicate?.let { { latest.onDuplicate?.invoke() } },
                resizeHandles = freeResize == null,
                minScale = OverlayTransform.MIN_SCALE.toFloat(),
                maxScale = OverlayTransform.MAX_SCALE.toFloat(),
                color = color,
            ) {
                with(density) {
                    Box(
                        Modifier
                            .size(baseWidth.toDp(), baseHeight.toDp())
                            .pointerInput(Unit) {
                                // 몸체가 손가락을 소비하기 전에 보고, 옮기거나 키우지 않고 뗀 한 번 누름만 알린다.
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val wasSelected = currentSelected
                                    holder.touchChanged = false
                                    var fingers = 1
                                    do {
                                        val event = awaitPointerEvent()
                                        fingers = max(fingers, event.changes.count { it.pressed })
                                    } while (event.changes.any { it.pressed })
                                    val held = (currentEvent.changes.firstOrNull()?.uptimeMillis ?: down.uptimeMillis) - down.uptimeMillis
                                    if (fingers == 1 && !holder.touchChanged && held < viewConfiguration.longPressTimeoutMillis) {
                                        latest.onTap?.invoke(wasSelected)
                                    }
                                }
                            },
                    )
                }
            }
            if (freeResize != null && selected) FreeResizeHandle(shown, baseWidth, baseHeight, holder, freeResize, color, zoom)
        }
    }
}

/** [OverlayTransformBox]가 부르는 일. 이동 변화량은 정규화 캔버스 단위, 회전은 도(시계 방향)다. */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public class OverlayBoxCallbacks(
    public val onSelect: () -> Unit,
    public val onGestureStart: () -> Unit,
    public val onGesture: (panX: Double, panY: Double, zoom: Double, rotation: Double) -> Unit,
    public val onGestureEnd: () -> Unit,
    /** 몸체를 한 번 눌렀다 뗐다. 값은 누르기 전에 이미 골라져 있었는지다. */
    public val onTap: ((wasSelected: Boolean) -> Unit)? = null,
    public val onDelete: (() -> Unit)? = null,
    public val onDuplicate: (() -> Unit)? = null,
)

/** 가로·세로를 따로 바꾸는 크기 손잡이. [onDrag]는 누른 곳에서 손가락이 옮긴 거리(부모 px)다. */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public class OverlayFreeResize(
    public val onStart: () -> Unit,
    public val onDrag: (dx: Float, dy: Float) -> Unit,
    public val onEnd: () -> Unit,
)

private class OverlayBoxHolder {
    /** 제스처를 시작할 때의 상자 값. 제스처 밖이면 null이다. */
    var start: KTransform? = null

    /** 제스처 중 상자가 그리는 값. 붙이기·제한을 상자에 되돌리지 않아야 손가락과 어긋나지 않는다. */
    var raw by mutableStateOf<KTransform?>(null)
    var touchChanged = false
    var parent: LayoutCoordinates? = null
}

/** 틀의 끝 쪽 아래 모서리에 놓는 손잡이. 손가락 위치는 부모 좌표로 바꿔 손잡이가 따라 움직여도 어긋나지 않는다. */
@Composable
private fun FreeResizeHandle(
    shown: KTransform,
    baseWidth: Float,
    baseHeight: Float,
    holder: OverlayBoxHolder,
    resize: OverlayFreeResize,
    color: Color,
    zoom: Float,
) {
    val latest by rememberUpdatedState(resize)
    val density = LocalDensity.current
    val unit = 1f / zoom.coerceAtLeast(MIN_ZOOM)
    val touch = with(density) { HANDLE_TOUCH.toPx() } * unit
    val radians = Math.toRadians(shown.rotation.toDouble())
    val hw = baseWidth * shown.scale / 2f
    val hh = baseHeight * shown.scale / 2f
    val corner = Offset(
        shown.offset.x + (hw * cos(radians) - hh * sin(radians)).toFloat(),
        shown.offset.y + (hw * sin(radians) + hh * cos(radians)).toFloat(),
    )
    var own by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier
            .offset { IntOffset((corner.x - touch / 2f).roundToInt(), (corner.y - touch / 2f).roundToInt()) }
            .size(with(density) { touch.toDp() })
            .onPlaced { own = it }
            // 틀 몸체의 TalkBack 동작으로 같은 크기 바꾸기를 하므로 손잡이는 따로 드러내지 않는다.
            .clearAndSetSemantics { }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val from = toParent(holder.parent, own, down.position) ?: return@awaitEachGesture
                    pressed = true
                    latest.onStart()
                    try {
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            toParent(holder.parent, own, change.position)?.let { latest.onDrag(it.x - from.x, it.y - from.y) }
                            change.consume()
                        } while (change.pressed)
                    } finally {
                        pressed = false
                        latest.onEnd()
                    }
                }
            }
            .drawBehind {
                val r = (if (pressed) KNOB_ACTIVE else KNOB).toPx() * unit
                drawCircle(Color.Black.copy(alpha = SHADOW_ALPHA), r + 1.dp.toPx() * unit, center + Offset(0f, 1.dp.toPx() * unit))
                drawCircle(Color.White, r, center)
                if (pressed) drawCircle(color, r, center, style = Stroke(2.dp.toPx() * unit))
                val arm = ARM.toPx() * unit
                val stroke = 1.8.dp.toPx() * unit
                val tip = center + Offset(arm, arm)
                drawLine(INK, center - Offset(arm, arm), tip, stroke, StrokeCap.Round)
                drawLine(INK, tip, tip - Offset(arm, 0f), stroke, StrokeCap.Round)
                drawLine(INK, tip, tip - Offset(0f, arm), stroke, StrokeCap.Round)
            },
    )
}

private fun toParent(parent: LayoutCoordinates?, own: LayoutCoordinates?, local: Offset): Offset? {
    if (parent == null || own == null || !parent.isAttached || !own.isAttached) return null
    return parent.localPositionOf(own, local)
}

private const val MIN_SCALE = 0.01f
private const val MIN_ZOOM = 0.01f
private const val SHADOW_ALPHA = 0.22f
private val INK = Color(0xFF1F1F24)
private val HANDLE_TOUCH = 48.dp
private val KNOB = 13.dp
private val KNOB_ACTIVE = 15.dp
private val ARM = 5.dp
