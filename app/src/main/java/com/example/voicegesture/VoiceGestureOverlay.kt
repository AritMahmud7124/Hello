package com.example.voicegesture

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun VoiceGestureOverlay(
  status: VoiceGestureStatus,
  modifier: Modifier = Modifier,
  onTogglePause: (() -> Unit)? = null
) {
  if (!status.isEnabled) return

  var showActionPill by remember { mutableStateOf(false) }
  LaunchedEffect(status.lastActionSeq) {
    if (status.lastActionSeq > 0L && status.lastCommand.isNotBlank()) {
      showActionPill = true
      delay(1800L)
      showActionPill = false
    }
  }

  val targetDotColor = when {
    status.isPaused -> Color(0xFFF59E0B)
    status.holdProgress > 0.05f -> Color(0xFFF472B6)
    status.isCameraScanEnabled && status.hasCameraPermission -> Color(0xFF22C55E)
    else -> Color(0xFF38BDF8)
  }
  val dotColor by animateColorAsState(targetDotColor, tween(180), label = "vg_dot_color")

  val targetRingColor = when {
    status.isPaused -> Color(0xFFF59E0B).copy(alpha = 0.65f)
    status.holdProgress > 0.05f -> Color(0xFFF472B6)
    status.isCameraScanEnabled && status.isGestureDetected -> Color(0xFF22C55E)
    status.isListening -> Color(0xFF38BDF8)
    else -> Color.White.copy(alpha = 0.24f)
  }
  val ringColor by animateColorAsState(targetRingColor, tween(180), label = "vg_ring_color")

  val animatedHold by animateFloatAsState(
    targetValue = if (status.isPaused) 0f else status.holdProgress.coerceIn(0f, 1f),
    animationSpec = tween(110),
    label = "vg_hold_progress"
  )
  val animatedRms by animateFloatAsState(
    targetValue = if (status.isListening && !status.isPaused) status.voiceRms.coerceIn(0f, 1f) else 0f,
    animationSpec = tween(90),
    label = "vg_voice_rms"
  )

  val description = when {
    status.isPaused -> "Voice and gesture control paused. Tap to resume."
    status.isCameraScanEnabled -> "Voice and gesture control active. Tap to pause."
    else -> "Voice control active. Tap to pause."
  }

  val pillText = when {
    status.isPaused -> "Paused"
    animatedHold > 0.08f && status.gestureCue.isNotBlank() -> status.gestureCue
    showActionPill && status.lastCommand.isNotBlank() -> {
      if (status.statusToastKind == "gesture") "✋ ${status.lastCommand}" else "🎙️ ${status.lastCommand}"
    }
    else -> ""
  }

  val interactionSource = remember { MutableInteractionSource() }
  Box(
    modifier = modifier
      .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
      .then(
        if (onTogglePause != null) {
          Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onTogglePause
          )
        } else Modifier
      )
      .semantics { contentDescription = description }
      .testTag("voice_gesture_hud"),
    contentAlignment = Alignment.TopEnd
  ) {
    Surface(
      shape = RoundedCornerShape(999.dp),
      color = Color(0xB80E1420),
      border = BorderStroke(
        width = if (status.isListening || status.isGestureDetected || animatedHold > 0.05f) 1.4.dp else 1.dp,
        color = ringColor
      ),
      shadowElevation = 4.dp,
      modifier = Modifier.animateContentSize(animationSpec = tween(180))
    ) {
      Row(
        modifier = Modifier.padding(
          horizontal = if (pillText.isNotEmpty()) 9.dp else 5.dp,
          vertical = 5.dp
        ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        Box(modifier = Modifier.size(14.dp), contentAlignment = Alignment.Center) {
          Canvas(modifier = Modifier.size(14.dp)) {
            if (animatedHold > 0.02f) {
              drawArc(
                color = Color(0xFFF472B6),
                startAngle = -90f,
                sweepAngle = 360f * animatedHold,
                useCenter = false,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
              )
            } else if (animatedRms > 0.05f) {
              drawCircle(
                color = Color(0xFF38BDF8).copy(alpha = 0.25f + 0.45f * animatedRms),
                radius = (size.minDimension * 0.34f) + (size.minDimension * 0.16f * animatedRms)
              )
            }
          }
          Box(
            modifier = Modifier
              .size(7.dp)
              .clip(CircleShape)
              .background(dotColor)
          )
        }

        AnimatedVisibility(
          visible = pillText.isNotEmpty(),
          enter = fadeIn(tween(150)) + expandHorizontally(tween(150)),
          exit = fadeOut(tween(150)) + shrinkHorizontally(tween(150))
        ) {
          Text(
            text = pillText,
            color = Color(0xFFF8FAFC),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 2.dp)
          )
        }
      }
    }
  }
}
