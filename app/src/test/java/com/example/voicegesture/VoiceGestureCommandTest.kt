package com.example.voicegesture

import com.example.ui.navigation.HelloRoutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceGestureCommandTest {

  @Test
  fun parseVoiceCommand_navigatesPrimaryAndSecondaryRoutes() {
    assertEquals(
      VoiceGestureAction.Navigate(HelloRoutes.HOME, "Home"),
      VoiceGestureEngine.parseVoiceCommand("open home")
    )
    assertEquals(
      VoiceGestureAction.Navigate(HelloRoutes.HOME, "Home"),
      VoiceGestureEngine.parseVoiceCommand("go home")
    )
    assertEquals(
      VoiceGestureAction.Navigate(HelloRoutes.REELS, "Reels"),
      VoiceGestureEngine.parseVoiceCommand("go to reels")
    )
    assertEquals(
      VoiceGestureAction.Navigate(HelloRoutes.MARKETPLACE, "Marketplace"),
      VoiceGestureEngine.parseVoiceCommand("marketplace")
    )
    assertEquals(
      VoiceGestureAction.Navigate(HelloRoutes.GROUPS, "Groups"),
      VoiceGestureEngine.parseVoiceCommand("open group")
    )
    assertEquals(
      VoiceGestureAction.Navigate(HelloRoutes.MESSENGER, "Messenger"),
      VoiceGestureEngine.parseVoiceCommand("open chat")
    )
    assertEquals(
      VoiceGestureAction.Navigate(HelloRoutes.PROFILE, "Profile"),
      VoiceGestureEngine.parseVoiceCommand("my profile")
    )
    assertEquals(
      VoiceGestureAction.Navigate(HelloRoutes.SETTINGS, "Settings"),
      VoiceGestureEngine.parseVoiceCommand("settings")
    )
  }

  @Test
  fun parseVoiceCommand_mediaScrollBackLikeAndDisable() {
    assertEquals(VoiceGestureAction.MediaNext, VoiceGestureEngine.parseVoiceCommand("next reel"))
    assertEquals(VoiceGestureAction.MediaPrevious, VoiceGestureEngine.parseVoiceCommand("previous"))
    assertEquals(VoiceGestureAction.MediaPlayPause, VoiceGestureEngine.parseVoiceCommand("pause"))
    assertEquals(VoiceGestureAction.Back, VoiceGestureEngine.parseVoiceCommand("go back"))
    assertEquals(VoiceGestureAction.Like, VoiceGestureEngine.parseVoiceCommand("like"))
    assertEquals(VoiceGestureAction.Disable, VoiceGestureEngine.parseVoiceCommand("turn off voice"))
    assertEquals(VoiceGestureAction.CameraOff, VoiceGestureEngine.parseVoiceCommand("camera off"))
    assertEquals(VoiceGestureAction.CameraOff, VoiceGestureEngine.parseVoiceCommand("turn off camera"))
    assertEquals(VoiceGestureAction.CameraOn, VoiceGestureEngine.parseVoiceCommand("camera on"))
    assertEquals(VoiceGestureAction.CameraOn, VoiceGestureEngine.parseVoiceCommand("start camera"))

    val down = VoiceGestureEngine.parseVoiceCommand("scroll down") as VoiceGestureAction.Scroll
    assertEquals(1, down.direction)
    assertTrue(!down.toTop)

    val shortDown = VoiceGestureEngine.parseVoiceCommand("down") as VoiceGestureAction.Scroll
    assertEquals(1, shortDown.direction)
    assertTrue(!shortDown.toTop)

    val shortUp = VoiceGestureEngine.parseVoiceCommand("up") as VoiceGestureAction.Scroll
    assertEquals(-1, shortUp.direction)
    assertTrue(!shortUp.toTop)

    val top = VoiceGestureEngine.parseVoiceCommand("scroll to top") as VoiceGestureAction.Scroll
    assertEquals(-1, top.direction)
    assertTrue(top.toTop)

    val shortTop = VoiceGestureEngine.parseVoiceCommand("top") as VoiceGestureAction.Scroll
    assertEquals(-1, shortTop.direction)
    assertTrue(shortTop.toTop)
  }

  @Test
  fun parseVoiceCommand_handlesNaturalFillersAndDisambiguation() {
    assertEquals(
      VoiceGestureAction.Navigate(HelloRoutes.PROFILE, "Profile"),
      VoiceGestureEngine.parseVoiceCommand("please open my profile page")
    )
    assertEquals(
      VoiceGestureAction.Navigate(HelloRoutes.SECRET_LOVE, "Secret Love"),
      VoiceGestureEngine.parseVoiceCommand("hey hello take me to secret love")
    )
    assertEquals(
      VoiceGestureAction.MediaNext,
      VoiceGestureEngine.parseVoiceCommand("swipe left")
    )
  }

  @Test
  fun evaluateSwipeTrajectory_detectsSmoothSwipesAndRejectsJitter() {
    val swipeLeft = listOf(
      MotionSample(0.68f, 0.50f, 100L),
      MotionSample(0.56f, 0.49f, 160L),
      MotionSample(0.42f, 0.50f, 220L)
    )
    assertEquals(
      VoiceGestureAction.MediaNext,
      VoiceGestureEngine.evaluateSwipeTrajectory(swipeLeft, 240L)
    )

    val swipeRight = listOf(
      MotionSample(0.30f, 0.52f, 100L),
      MotionSample(0.44f, 0.51f, 160L),
      MotionSample(0.60f, 0.52f, 220L)
    )
    assertEquals(
      VoiceGestureAction.MediaPrevious,
      VoiceGestureEngine.evaluateSwipeTrajectory(swipeRight, 240L)
    )

    val verticalUp = listOf(
      MotionSample(0.50f, 0.72f, 100L),
      MotionSample(0.50f, 0.58f, 160L),
      MotionSample(0.51f, 0.44f, 220L)
    )
    assertEquals(
      VoiceGestureAction.MediaNext,
      VoiceGestureEngine.evaluateSwipeTrajectory(verticalUp, 240L)
    )

    val jittery = listOf(
      MotionSample(0.50f, 0.50f, 100L),
      MotionSample(0.25f, 0.50f, 150L),
      MotionSample(0.75f, 0.50f, 200L),
      MotionSample(0.32f, 0.50f, 250L)
    )
    assertNull(VoiceGestureEngine.evaluateSwipeTrajectory(jittery, 260L))
  }

  @Test
  fun parseVoiceCommand_ignoreCallVariationsAndSafetyGuards() {
    assertEquals(VoiceGestureAction.IgnoreCall, VoiceGestureEngine.parseVoiceCommand("ignore"))
    assertEquals(VoiceGestureAction.IgnoreCall, VoiceGestureEngine.parseVoiceCommand("ignore call"))
    assertEquals(VoiceGestureAction.IgnoreCall, VoiceGestureEngine.parseVoiceCommand("ignore this call"))
    assertEquals(VoiceGestureAction.IgnoreCall, VoiceGestureEngine.parseVoiceCommand("please ignore"))
    assertEquals(VoiceGestureAction.IgnoreCall, VoiceGestureEngine.parseVoiceCommand("ignor"))
    assertEquals(VoiceGestureAction.IgnoreCall, VoiceGestureEngine.parseVoiceCommand("dismiss call"))
    assertEquals(VoiceGestureAction.IgnoreCall, VoiceGestureEngine.parseVoiceCommand("silence call"))

    // Acoustic TTS echo containing "pick up" / "is calling" must never trigger IgnoreCall
    assertNull(
      VoiceGestureEngine.parseVoiceCommand(
        "Hello Boss, Sarah is calling. Please pick up or ignore this call."
      )
    )

    // Long casual background speech without "call" must not trigger IgnoreCall
    assertNull(
      VoiceGestureEngine.parseVoiceCommand(
        "you should probably ignore those background noises until tomorrow"
      )
    )
  }

  @Test
  fun parseVoiceCommand_ignoresEmptyOrUnmatchedSpeech() {
    assertNull(VoiceGestureEngine.parseVoiceCommand(""))
    assertNull(VoiceGestureEngine.parseVoiceCommand("   "))
    assertNull(VoiceGestureEngine.parseVoiceCommand("completely unrelated sentence"))
  }
}
