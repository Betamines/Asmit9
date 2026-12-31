package com.example.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CrimsonLive
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.EmeraldSafe
import com.example.ui.theme.NavyBorder
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class PatternVisualState {
    NORMAL,
    SUCCESS,
    ERROR
}

/**
 * Animated custom 3x3 pattern lock Canvas with purple-to-blue gradient paths,
 * glowing active nodes, haptic feedback, and error shake animation.
 * Strictly zero hidden patterns or secret bypasses.
 */
@Composable
fun PatternLockView(
    visualState: PatternVisualState = PatternVisualState.NORMAL,
    enabled: Boolean = true,
    errorTrigger: Int = 0,
    onPatternComplete: (List<Int>) -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val selectedNodes = remember { mutableStateListOf<Int>() }
    var currentFinger by remember { mutableStateOf<Offset?>(null) }
    var nodeCenters by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var hitRadius by remember { mutableStateOf(48f) }

    val shakeOffset = remember { Animatable(0f) }

    LaunchedEffect(errorTrigger) {
        if (errorTrigger > 0) {
            selectedNodes.clear()
            currentFinger = null
            for (delta in listOf(18f, -18f, 12f, -12f, 6f, -6f, 0f)) {
                shakeOffset.animateTo(delta, tween(42))
            }
        }
    }

    LaunchedEffect(visualState) {
        if (visualState == PatternVisualState.SUCCESS) {
            kotlinx.coroutines.delay(240)
            selectedNodes.clear()
            currentFinger = null
        }
    }

    val lineColors = when (visualState) {
        PatternVisualState.ERROR -> listOf(CrimsonLive, Color(0xFFF97316))
        PatternVisualState.SUCCESS -> listOf(EmeraldSafe, CyberCyan)
        PatternVisualState.NORMAL -> listOf(ElectricPurple, ElectricBlue, CyberCyan)
    }

    Canvas(
        modifier = modifier
            .widthIn(max = 310.dp)
            .fillMaxWidth()
            .aspectRatio(1f)
            .offset { IntOffset(shakeOffset.value.roundToInt(), 0) }
            .semantics { contentDescription = "3 by 3 security pattern lock grid" }
            .testTag("pattern_lock_canvas")
            .pointerInput(enabled, nodeCenters) {
                if (!enabled || nodeCenters.isEmpty()) return@pointerInput
                detectDragGestures(
                    onDragStart = { start ->
                        selectedNodes.clear()
                        currentFinger = start
                        val hit = findNodeAt(start, nodeCenters, hitRadius)
                        if (hit != null) {
                            selectedNodes.add(hit)
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val pos = change.position
                        currentFinger = pos
                        val hit = findNodeAt(pos, nodeCenters, hitRadius)
                        if (hit != null && hit !in selectedNodes) {
                            // Auto-connect skipped midpoint node (standard Android 3x3 behavior)
                            selectedNodes.lastOrNull()?.let { prev ->
                                findMidpointNode(prev, hit)?.let { mid ->
                                    if (mid !in selectedNodes) selectedNodes.add(mid)
                                }
                            }
                            selectedNodes.add(hit)
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                    },
                    onDragEnd = {
                        currentFinger = null
                        if (selectedNodes.isNotEmpty()) {
                            val result = selectedNodes.toList()
                            onPatternComplete(result)
                            if (visualState != PatternVisualState.SUCCESS) {
                                selectedNodes.clear()
                            }
                        }
                    },
                    onDragCancel = {
                        currentFinger = null
                        selectedNodes.clear()
                    }
                )
            }
    ) {
        val spacing = size.minDimension / 3f
        val centers = buildList {
            for (row in 0 until 3) {
                for (col in 0 until 3) {
                    add(Offset(spacing * (col + 0.5f), spacing * (row + 0.5f)))
                }
            }
        }
        nodeCenters = centers
        hitRadius = spacing * 0.42f

        val outerRadius = spacing * 0.25f
        val innerRadius = spacing * 0.085f
        val lineBrush = Brush.linearGradient(colors = lineColors)

        // Draw connecting gradient trail
        if (selectedNodes.size >= 2) {
            for (i in 0 until selectedNodes.lastIndex) {
                val p1 = centers[selectedNodes[i]]
                val p2 = centers[selectedNodes[i + 1]]
                drawLine(
                    brush = lineBrush,
                    start = p1,
                    end = p2,
                    strokeWidth = 10f,
                    cap = StrokeCap.Round
                )
            }
        }

        // Draw elastic trailing line to active touch point
        val finger = currentFinger
        if (selectedNodes.isNotEmpty() && finger != null) {
            drawLine(
                brush = lineBrush,
                start = centers[selectedNodes.last()],
                end = finger,
                strokeWidth = 7f,
                cap = StrokeCap.Round,
                alpha = 0.72f
            )
        }

        // Draw 9 glowing nodes
        centers.forEachIndexed { index, center ->
            val isSelected = index in selectedNodes
            val accentColor = when {
                !isSelected -> NavyBorder
                visualState == PatternVisualState.ERROR -> CrimsonLive
                visualState == PatternVisualState.SUCCESS -> EmeraldSafe
                index % 3 == 0 -> ElectricPurple
                index % 3 == 1 -> ElectricBlue
                else -> CyberCyan
            }

            if (isSelected) {
                drawCircle(
                    color = accentColor.copy(alpha = 0.18f),
                    radius = outerRadius * 1.18f,
                    center = center
                )
            } else {
                drawCircle(
                    color = Color(0xFF0E1528),
                    radius = outerRadius * 0.78f,
                    center = center
                )
            }

            drawCircle(
                color = accentColor,
                radius = if (isSelected) outerRadius * 0.92f else outerRadius * 0.78f,
                center = center,
                style = Stroke(width = if (isSelected) 3.5f else 2f)
            )

            drawCircle(
                color = if (isSelected) Color.White else Color(0xFF475569),
                radius = if (isSelected) innerRadius * 1.25f else innerRadius,
                center = center
            )
        }
    }
}

private fun findNodeAt(pos: Offset, centers: List<Offset>, radius: Float): Int? {
    centers.forEachIndexed { index, center ->
        if (hypot(pos.x - center.x, pos.y - center.y) <= radius) {
            return index
        }
    }
    return null
}

private fun findMidpointNode(a: Int, b: Int): Int? {
    val ar = a / 3
    val ac = a % 3
    val br = b / 3
    val bc = b % 3
    val dr = br - ar
    val dc = bc - ac
    if (dr % 2 == 0 && dc % 2 == 0 && (dr != 0 || dc != 0)) {
        val mr = ar + dr / 2
        val mc = ac + dc / 2
        return mr * 3 + mc
    }
    return null
}
