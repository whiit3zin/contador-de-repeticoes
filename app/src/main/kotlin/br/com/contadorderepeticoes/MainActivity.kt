package br.com.contadorderepeticoes

import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent

class MainActivity : ComponentActivity() {
    private lateinit var session: Session
    private lateinit var sensors: WatchSensors
    private var active = false
    private var listening = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        session = Session(LocalSettings(this), ::syncSensors, ::vibrateCompletion)
        sensors = WatchSensors(this, session::receive)
        setContent { WatchApp(session) }
    }

    override fun onResume() {
        super.onResume()
        active = true
        syncSensors()
    }

    override fun onPause() {
        active = false
        syncSensors()
        super.onPause()
    }

    private fun syncSensors() {
        if (active && session.screen.usesSensors) {
            if (!listening) {
                listening = sensors.start()
                session.sensorStatus(listening)
            }
            if (listening) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            if (listening) {
                listening = false
                sensors.stop()
                session.pauseSensors()
            }
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrateCompletion() {
        val vibrator = if (Build.VERSION.SDK_INT >= 31) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            getSystemService(Vibrator::class.java)
        }
        vibrator?.takeIf { it.hasVibrator() }?.vibrate(
            VibrationEffect.createWaveform(longArrayOf(0, 85, 115, 85, 115, 120), -1),
        )
    }
}
