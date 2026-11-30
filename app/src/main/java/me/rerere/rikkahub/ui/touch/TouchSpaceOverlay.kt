package me.rerere.rikkahub.ui.touch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.ai.ui.UIMessagePart
import kotlin.math.hypot

/** 触摸效果的两种画法 */
enum class TouchEffect { SKIN, RIPPLE }

/**
 * 触感空间的全局状态：攒着的那批触摸译文、实时发送开关。
 * 发送时由 ChatPage 把它拼到用户消息的最前面。
 */
object TouchSpace {
    var pending by mutableStateOf<String?>(null)
    var liveMode by mutableStateOf(false)

    fun append(text: String?) {
        pending = if (pending.isNullOrBlank()) text else pending + "\n" + text
    }

    fun take(): String? {
        val value = pending
        pending = null
        return value
    }

    fun strokesOf(text: String?): Int =
        text?.let { Regex("strokes=\"(\\d+)\"").find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: 0

    /** 把攒下的触摸排在这条消息的文字前面，合成同一个文本块 */
    fun withPendingTouch(parts: List<UIMessagePart>): List<UIMessagePart> {
        val touch = take() ?: return parts
        val index = parts.indexOfFirst { it is UIMessagePart.Text }
        if (index < 0) return parts + UIMessagePart.Text(touch)
        return parts.toMutableList().also { list ->
            val text = list[index] as UIMessagePart.Text
            list[index] = text.copy(text = if (text.text.isBlank()) touch else touch + "\n\n" + text.text)
        }
    }
}

private class Finger(val stroke: TouchStroke) {
    var pos by mutableStateOf(Offset.Zero)
    var target = 0f
    var depth by mutableStateOf(0f)
    var dv = 0f
    var warm by mutableStateOf(0f)
}

private class Ripple(val center: Offset, val startNanos: Long)

@Composable
fun TouchSpaceOverlay(
    replying: Boolean,
    onFlush: (text: String, immediate: Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val replyingNow by rememberUpdatedState(replying)

    var effect by remember { mutableStateOf(TouchEffect.SKIN) }
    var map by remember { mutableStateOf(TouchMap.BODY) }
    var live by remember { mutableStateOf(TouchSpace.liveMode) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var hint by remember { mutableStateOf("用手指摸屏幕") }
    var autoJob by remember { mutableStateOf<Job?>(null) }

    val strokes = remember { mutableStateListOf<TouchStroke>() }
    val fingers = remember { mutableStateMapOf<Long, Finger>() }
    val ripples = remember { mutableStateListOf<Ripple>() }

    fun flushNow(immediate: Boolean) {
        autoJob?.cancel()
        autoJob = null
        if (strokes.isEmpty()) {
            if (!immediate) onDismiss()
            return
        }
        val w = size.width.toFloat().coerceAtLeast(1f)
        val h = size.height.toFloat().coerceAtLeast(1f)
        val text = TouchTranslate.describe(strokes.toList(), w, h, map)
        strokes.clear()
        TouchSpace.liveMode = live
        onFlush(text, immediate)
        if (immediate) hint = "发出去了，接着摸" else onDismiss()
    }

    val bg = MaterialTheme.colorScheme.background
    val primary = MaterialTheme.colorScheme.primary
    val onBg = MaterialTheme.colorScheme.onBackground

    BackHandler { flushNow(false) }

    Box(modifier = modifier.fillMaxSize().onSizeChanged { size = it }) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val now = System.nanoTime() / 1_000_000_000f
                            event.changes.forEach { change ->
                                val id = change.id.value
                                if (change.pressed) {
                                    val finger = fingers[id]
                                    if (finger == null) {
                                        autoJob?.cancel()
                                        autoJob = null
                                        val stroke = TouchStroke().apply {
                                            start = now
                                            end = now
                                            ended = false
                                        }
                                        stroke.samples += TouchSample(
                                            change.position.x, change.position.y, now, change.pressure
                                        )
                                        strokes += stroke
                                        fingers[id] = Finger(stroke).also {
                                            it.pos = change.position
                                            it.target = 0.55f + 0.45f * change.pressure
                                        }
                                        ripples += Ripple(change.position, System.nanoTime())
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        hint = "正在摸…（已 ${strokes.size} 笔）"
                                    } else {
                                        finger.pos = change.position
                                        finger.target = 0.55f + 0.45f * change.pressure
                                        val last = finger.stroke.samples.lastOrNull()
                                        if (last == null || hypot(
                                                change.position.x - last.x,
                                                change.position.y - last.y
                                            ) >= 1.5f
                                        ) {
                                            finger.stroke.samples += TouchSample(
                                                change.position.x, change.position.y, now, change.pressure
                                            )
                                        }
                                        finger.stroke.end = now
                                    }
                                    change.consume()
                                } else if (fingers.containsKey(id)) {
                                    fingers.remove(id)?.let {
                                        it.stroke.end = now
                                        it.stroke.ended = true
                                        it.target = 0f
                                    }
                                }
                            }
                            if (fingers.isEmpty() && strokes.isNotEmpty() && autoJob == null) {
                                hint = "停手了 · ${strokes.size} 笔"
                                if (live) {
                                    autoJob = scope.launch {
                                        delay(2000)
                                        flushNow(immediate = !replyingNow)
                                    }
                                }
                            }
                        }
                    }
                }
        ) {
            drawRect(color = bg.copy(alpha = 0.95f))
            if (effect == TouchEffect.SKIN) {
                fingers.values.forEach { finger ->
                    val center = finger.pos
                    val depth = finger.depth.coerceIn(0f, 1.4f)
                    if (depth <= 0.01f) return@forEach
                    val radius = 58.dp.toPx() * (0.85f + 0.55f * depth)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.20f * depth), Color.Transparent),
                            center = center,
                            radius = radius,
                        ),
                        radius = radius,
                        center = center,
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color.White.copy(alpha = 0.10f * depth), Color.Transparent),
                            center = Offset(center.x, center.y + radius * 0.45f),
                            radius = radius * 0.9f,
                        ),
                        radius = radius * 0.9f,
                        center = Offset(center.x, center.y + radius * 0.45f),
                    )
                    if (finger.warm > 0.01f) {
                        drawCircle(
                            color = primary.copy(alpha = 0.05f * finger.warm * depth),
                            radius = radius * 0.75f,
                            center = center,
                        )
                    }
                }
            } else {
                val nowNanos = System.nanoTime()
                ripples.forEach { ripple ->
                    val age = (nowNanos - ripple.startNanos) / 1_000_000_000f
                    if (age > 1.5f) return@forEach
                    val radius = 20.dp.toPx() + age * 150.dp.toPx()
                    val alpha = (1f - age / 1.5f).coerceIn(0f, 1f)
                    drawCircle(
                        color = primary.copy(alpha = 0.35f * alpha),
                        radius = radius,
                        center = ripple.center,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 20.dp, top = 16.dp),
        ) {
            Text(
                text = "触感空间",
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                color = onBg,
            )
            Text(
                text = if (live) "停手两秒自动发出去" else "摸完点「完成」，触摸攒进输入框",
                fontSize = 12.sp,
                color = onBg.copy(alpha = 0.6f),
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = hint,
                fontSize = 12.sp,
                color = onBg.copy(alpha = 0.55f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TouchChip(
                    text = if (effect == TouchEffect.SKIN) "皮肤" else "水纹",
                    onClick = {
                        effect = if (effect == TouchEffect.SKIN) TouchEffect.RIPPLE else TouchEffect.SKIN
                    },
                )
                TouchChip(
                    text = when (map) {
                        TouchMap.SCREEN -> "屏幕"
                        TouchMap.BODY -> "上半身"
                        TouchMap.LOWER -> "下半身"
                    },
                    onClick = {
                        map = when (map) {
                            TouchMap.SCREEN -> TouchMap.BODY
                            TouchMap.BODY -> TouchMap.LOWER
                            TouchMap.LOWER -> TouchMap.SCREEN
                        }
                    },
                )
                TouchChip(
                    text = if (live) "实时" else "攒着",
                    active = live,
                    onClick = { live = !live },
                )
            }
            Surface(
                onClick = { flushNow(immediate = live && !replying) },
                shape = RoundedCornerShape(14.dp),
                color = primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(modifier = Modifier.padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (live && !replying) "发出去" else "完成",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    )
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                last = now
                fingers.values.forEach { finger ->
                    finger.dv += (220f * (finger.target - finger.depth) - 15f * finger.dv) * dt
                    finger.depth += finger.dv * dt
                    finger.warm += ((if (finger.target > 0f) 1f else 0f) - finger.warm) *
                        (dt * 2.5f).coerceIn(0f, 1f)
                }
                if (ripples.isNotEmpty()) {
                    val nowNanos = System.nanoTime()
                    ripples.removeAll { (nowNanos - it.startNanos) / 1_000_000_000f > 1.5f }
                }
            }
        }
    }
}

@Composable
private fun TouchChip(text: String, active: Boolean = false, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (active) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
        modifier = Modifier.size(width = 84.dp, height = 36.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(text = text, fontSize = 12.sp)
        }
    }
}
