package pc.android

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Security alert (MVP): a distinct warning beep + a distinct vibration, together with the red banner. No speech.
 * The beep plays locally on the call audio stream; it is not sent to the other side.
 */
interface AlertSignal { fun fire() }

class DeviceAlertSignal(private val context: Context) : AlertSignal {
    override fun fire() {
        runCatching { ToneGenerator(AudioManager.STREAM_VOICE_CALL, 90).apply { startTone(ToneGenerator.TONE_CDMA_HIGH_SS_2, 900) } }
        runCatching {
            val v = if (Build.VERSION.SDK_INT >= 31) (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
                    else @Suppress("DEPRECATION") (context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
            v.vibrate(VibrationEffect.createWaveform(PATTERN, -1))
        }
    }
    companion object { val PATTERN = longArrayOf(0, 400, 150, 400, 150, 400) } // three long pulses: unlike ring or message buzz
}
