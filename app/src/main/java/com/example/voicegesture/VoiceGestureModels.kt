package com.example.voicegesture

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.SharedFlow

val LocalVoiceGestureEvents = staticCompositionLocalOf<SharedFlow<VoiceGestureAction>?> { null }

@Composable
fun VoiceGestureScrollEffect(
  listState: LazyListState,
  onSelectTopItem: (() -> Unit)? = null
) {
  val events = LocalVoiceGestureEvents.current ?: return
  LaunchedEffect(events, listState) {
    events.collect { action ->
      when (action) {
        is VoiceGestureAction.Scroll -> {
          if (action.toTop) {
            listState.animateScrollToItem(0)
          } else {
            val total = listState.layoutInfo.totalItemsCount.coerceAtLeast(1)
            val target = (listState.firstVisibleItemIndex + action.direction * 2).coerceIn(0, total - 1)
            listState.animateScrollToItem(target)
          }
        }
        is VoiceGestureAction.MediaNext -> {
          val total = listState.layoutInfo.totalItemsCount.coerceAtLeast(1)
          val target = (listState.firstVisibleItemIndex + 2).coerceIn(0, total - 1)
          listState.animateScrollToItem(target)
        }
        is VoiceGestureAction.MediaPrevious -> {
          val target = (listState.firstVisibleItemIndex - 2).coerceAtLeast(0)
          listState.animateScrollToItem(target)
        }
        is VoiceGestureAction.Select,
        is VoiceGestureAction.Like -> {
          onSelectTopItem?.invoke()
        }
        else -> Unit
      }
    }
  }
}

sealed interface VoiceGestureAction {
  data class Navigate(val route: String, val label: String) : VoiceGestureAction
  data class Scroll(val direction: Int, val toTop: Boolean = false) : VoiceGestureAction
  data object Back : VoiceGestureAction
  data object MediaNext : VoiceGestureAction
  data object MediaPrevious : VoiceGestureAction
  data object MediaPlayPause : VoiceGestureAction
  data object GesturePalm : VoiceGestureAction
  data object Like : VoiceGestureAction
  data object Select : VoiceGestureAction
  data object CameraOn : VoiceGestureAction
  data object CameraOff : VoiceGestureAction
  data object IgnoreCall : VoiceGestureAction
  data object Disable : VoiceGestureAction
}

data class VoiceGestureStatus(
  val isEnabled: Boolean = false,
  val isPaused: Boolean = false,
  val isCameraScanEnabled: Boolean = true,
  val isListening: Boolean = false,
  val isGestureDetected: Boolean = false,
  val voiceState: String = "Off",
  val gestureState: String = "Off",
  val lastCommand: String = "",
  val statusToast: String = "",
  val statusToastKind: String = "info",
  val statusToastSeq: Long = 0L,
  val voiceRms: Float = 0f,
  val holdProgress: Float = 0f,
  val gestureCue: String = "",
  val lastActionSeq: Long = 0L,
  val hasMicPermission: Boolean = false,
  val hasCameraPermission: Boolean = false
)
