package com.example.calls

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat

sealed interface SystemCallOutcome {
  data object Dismissed : SystemCallOutcome
  data object Silenced : SystemCallOutcome
  data object NoActiveCellularCall : SystemCallOutcome
  data object PermissionUnavailable : SystemCallOutcome
}

/**
 * Safely interacts with Android system/cellular calls strictly within platform & permission boundaries.
 * Never requests or assumes undeclared privileged permissions and never throws SecurityException.
 */
object SystemCallHandler {
  fun dismissOrSilenceCellularCallSafely(
    context: Context,
    allowEndCall: Boolean = false
  ): SystemCallOutcome {
    val appCtx = context.applicationContext ?: return SystemCallOutcome.PermissionUnavailable
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
      return SystemCallOutcome.PermissionUnavailable
    }
    val hasPhoneState = ContextCompat.checkSelfPermission(
      appCtx,
      Manifest.permission.READ_PHONE_STATE
    ) == PackageManager.PERMISSION_GRANTED
    val hasAnswerCalls = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      ContextCompat.checkSelfPermission(
        appCtx,
        Manifest.permission.ANSWER_PHONE_CALLS
      ) == PackageManager.PERMISSION_GRANTED
    } else {
      false
    }

    if (!hasPhoneState && !hasAnswerCalls) {
      return SystemCallOutcome.PermissionUnavailable
    }

    val telecom = runCatching {
      appCtx.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
    }.getOrNull() ?: return SystemCallOutcome.NoActiveCellularCall

    return runCatching {
      @Suppress("MissingPermission")
      val inCall = if (hasPhoneState) telecom.isInCall else false
      if (!inCall) {
        SystemCallOutcome.NoActiveCellularCall
      } else if (allowEndCall && hasAnswerCalls && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        @Suppress("DEPRECATION", "MissingPermission")
        if (telecom.endCall()) SystemCallOutcome.Dismissed else SystemCallOutcome.Silenced
      } else {
        @Suppress("MissingPermission")
        telecom.silenceRinger()
        SystemCallOutcome.Silenced
      }
    }.getOrElse {
      SystemCallOutcome.PermissionUnavailable
    }
  }
}
