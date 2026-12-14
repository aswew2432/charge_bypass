package com.chargeseparation.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.onSizeChanged
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

private const val THUMB_RADIUS_DP = 7f
private const val TRACK_THICKNESS_DP = 3f

/**
 * Minimal slider drawn as a plain VERTICAL line with a small round thumb
 * (instead of the thick Material slider track).
 *
 * Drag the thumb up or down (or tap anywhere on the line) to set the value.
 * With [upIncreases] true (default) the top end of the line holds the range
 * maximum (up = bigger); with false the line mirrors a screen edge: the top
 * end holds the range minimum (thumb down = value further down).
 */
@Composable
fun VerticalLineSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    upIncreases: Boolean = true
) {
    var heightPx by remember { mutableStateOf(0f) }
    val latestValue by rememberUpdatedState(value)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestOnFinished by rememberUpdatedState(onValueChangeFinished)

    val span = valueRange.endInclusive - valueRange.start
    val fraction =
        if (span <= 0f) 0f else ((value - valueRange.start) / span).coerceIn(0f, 1f)
    // Thumb position measured from the TOP of the travel range (0 = top).
    val thumbFromTop = if (upIncreases) 1f - fraction else fraction

    val trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
    val thumbColor = MaterialTheme.colorScheme.primary

    /** Maps a thumb-from-top position (0..1) back to a value in [valueRange]. */
    fun valueFromThumbFromTop(f: Float): Float {
        val frac = if (upIncreases) 1f - f else f
        return (valueRange.start + frac * span).coerceIn(
            valueRange.start,
            valueRange.endInclusive
        )
    }

    Box(
        modifier = modifier
            .width(48.dp)
            .height(120.dp)
            .onSizeChanged { heightPx = it.height.toFloat() }
            .pointerInput(valueRange, upIncreases) {
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        val thumbRadiusPx = THUMB_RADIUS_DP.dp.toPx()
                        val travel = (heightPx - 2f * thumbRadiusPx).coerceAtLeast(1f)
                        val f = ((offset.y - thumbRadiusPx) / travel).coerceIn(0f, 1f)
                        latestOnValueChange(valueFromThumbFromTop(f))
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        val thumbRadiusPx = THUMB_RADIUS_DP.dp.toPx()
                        val travel = (heightPx - 2f * thumbRadiusPx).coerceAtLeast(1f)
                        val delta = dragAmount / travel * span
                        val newValue =
                            if (upIncreases) latestValue - delta else latestValue + delta
                        latestOnValueChange(
                            newValue.coerceIn(valueRange.start, valueRange.endInclusive)
                        )
                    },
                    onDragEnd = { latestOnFinished() },
                    onDragCancel = { latestOnFinished() }
                )
            }
            .pointerInput(valueRange, upIncreases) {
                detectTapGestures(
                    onTap = { offset ->
                        val thumbRadiusPx = THUMB_RADIUS_DP.dp.toPx()
                        val travel = (heightPx - 2f * thumbRadiusPx).coerceAtLeast(1f)
                        val f = ((offset.y - thumbRadiusPx) / travel).coerceIn(0f, 1f)
                        latestOnValueChange(valueFromThumbFromTop(f))
                        latestOnFinished()
                    }
                )
            }
    ) {
        Canvas(Modifier.matchParentSize()) {
            val thumbRadiusPx = THUMB_RADIUS_DP.dp.toPx()
            val trackWidthPx = TRACK_THICKNESS_DP.dp.toPx()
            val cx = size.width / 2f
            val top = thumbRadiusPx
            val bottom = size.height - thumbRadiusPx
            val thumbY = top + thumbFromTop * (bottom - top)
            // Full line (inactive part).
            drawLine(
                color = trackColor,
                start = Offset(cx, top),
                end = Offset(cx, bottom),
                strokeWidth = trackWidthPx,
                cap = StrokeCap.Round
            )
            // Active segment from the value-start end of the line to the thumb.
            val activeStart = if (upIncreases) Offset(cx, bottom) else Offset(cx, top)
            drawLine(
                color = thumbColor,
                start = activeStart,
                end = Offset(cx, thumbY),
                strokeWidth = trackWidthPx,
                cap = StrokeCap.Round
            )
            // Thumb.
            drawCircle(
                color = thumbColor,
                radius = thumbRadiusPx,
                center = Offset(cx, thumbY)
            )
        }
    }
}
