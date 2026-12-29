package chat.simplex.common.views.call

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager

/** Only phones that have both a front and a back camera can flip. Reading this does not open a camera. */
@Suppress("DEPRECATION")
fun keylineCanFlipCamera(context: Context): Boolean {
  var front = false
  var back = false
  var sawCamera2 = false
  try {
    val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    if (manager != null) {
      for (id in manager.cameraIdList) {
        sawCamera2 = true
        val facing = try {
          manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
        } catch (_: Exception) {
          null
        }
        if (facing == CameraCharacteristics.LENS_FACING_FRONT) front = true
        if (facing == CameraCharacteristics.LENS_FACING_BACK) back = true
      }
    }
  } catch (_: Exception) {
    // Fall back below if Camera2 could not list the cameras.
  }
  if (!sawCamera2) {
    try {
      for (i in 0 until android.hardware.Camera.getNumberOfCameras()) {
        val info = android.hardware.Camera.CameraInfo()
        android.hardware.Camera.getCameraInfo(i, info)
        if (info.facing == android.hardware.Camera.CameraInfo.CAMERA_FACING_FRONT) front = true
        if (info.facing == android.hardware.Camera.CameraInfo.CAMERA_FACING_BACK) back = true
      }
    } catch (_: Exception) {
      return false
    }
  }
  return front && back
}

fun keylineShowFlipCamera(call: Call, canFlip: Boolean): Boolean =
  canFlip && call.localMediaSources.camera && call.callState != CallState.Ended

fun keylineFlipCamera(call: Call, commands: MutableList<WCallCommand>) {
  if (!call.localMediaSources.camera || call.callState == CallState.Ended) return
  val pending = commands.lastOrNull { it is WCallCommand.Camera } as? WCallCommand.Camera
  val current = pending?.camera ?: call.localCamera
  commands.add(WCallCommand.Camera(current.flipped))
}
