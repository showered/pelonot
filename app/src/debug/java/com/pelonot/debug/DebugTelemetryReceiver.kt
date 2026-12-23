package com.pelonot.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.pelonot.data.sensor.PelotonSensorServiceSource
import com.pelonot.data.service.RaceDebug
import com.pelonot.data.sensor.SimulatedSensorSource

/**
 * Drives the simulated rider's misbehaviour from `adb`.
 *
 * The simulated source rides a smooth effort wave, never stops and never lies,
 * so three separate things could once only be seen on a real bike with a real
 * person on it — which `CLAUDE.md` rightly calls a perishable resource:
 *
 * ```bash
 * # The rider stops pedalling: auto-pause (19.1.2), the gap a stop leaves.
 * adb shell am broadcast -a com.pelonot.debug.COAST \
 *   -n com.pelonot/com.pelonot.debug.DebugTelemetryReceiver --ei seconds 40
 *
 * # The rider gets out of the saddle: the pedal-stroke ripple of 11.6.20.
 * adb shell am broadcast -a com.pelonot.debug.STAND \
 *   -n com.pelonot/com.pelonot.debug.DebugTelemetryReceiver --ei seconds 60
 *
 * # The board reports nonsense: the overlay corruption of 2.7.
 * adb shell am broadcast -a com.pelonot.debug.CORRUPT \
 *   -n com.pelonot/com.pelonot.debug.DebugTelemetryReceiver --ei seconds 40
 *
 * # The board goes quiet without failing: the dead source of 2.7.4.
 * adb shell am broadcast -a com.pelonot.debug.SILENCE \
 *   -n com.pelonot/com.pelonot.debug.DebugTelemetryReceiver --ei seconds 20
 *
 * # Every bind connects and delivers nothing: the leaked serial port of
 * # 2.7d, and what 2.7.7 gives up on. Needs ~65s to reach the giving up.
 * adb shell am broadcast -a com.pelonot.debug.DEAD_BOARD \
 *   -n com.pelonot/com.pelonot.debug.DebugTelemetryReceiver --ei seconds 120
 *
 * # The live leaderboard draws on a simulated ride (24.3.13a). This one is
 * # not a lie about the telemetry — see RaceDebug for why.
 * adb shell am broadcast -a com.pelonot.debug.RACE \
 *   -n com.pelonot/com.pelonot.debug.DebugTelemetryReceiver --ez on true
 * ```
 *
 * Debug source set only: this class does not exist in a release build, so the
 * exported receiver it needs cannot be reached in one.
 */
class DebugTelemetryReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val seconds = intent.getIntExtra(EXTRA_SECONDS, DEFAULT_SECONDS)
        when (intent.action) {
            ACTION_CORRUPT -> {
                SimulatedSensorSource.corruptFor(seconds)
                Log.i(TAG, "Simulated board reports corrupt telemetry for ${seconds}s")
            }

            ACTION_SILENCE -> {
                SimulatedSensorSource.silenceFor(seconds)
                Log.i(TAG, "Simulated board goes silent — without failing — for ${seconds}s")
            }

            // 2.7.7. Long enough to outlast the whole retry schedule is the
            // point: giving up is what is being watched, and that takes about
            // 65 seconds of failing binds.
            ACTION_DEAD_BOARD -> {
                SimulatedSensorSource.deadBoardFor(seconds)
                Log.w(TAG, "Every bind for ${seconds}s will connect and deliver nothing")
            }

            // 24.3.13a. Not a lie about the telemetry — see [RaceDebug]. What
            // is recorded is untouched; only the live comparison stops
            // refusing to draw itself on a simulated ride.
            ACTION_RACE -> {
                val on = intent.getBooleanExtra(EXTRA_ON, true)
                RaceDebug.ignoreMeasuredGate = on
                Log.i(
                    TAG,
                    if (on) {
                        "The race will run on modelled watts (the record still says modelled)"
                    } else {
                        "The race is back behind the measured-power gate"
                    }
                )
            }

            // 11.6.20. Not a lie about the telemetry, the same distinction
            // RaceDebug makes: this is what the board genuinely reports for a
            // standing rider, and it is only unreachable here because the
            // simulated rider never stands up.
            ACTION_STAND -> {
                SimulatedSensorSource.standFor(seconds)
                Log.i(TAG, "Simulated rider rides out of the saddle for ${seconds}s")
            }

            ACTION_TRACE -> {
                PelotonSensorServiceSource.traceFor(seconds)
                Log.i(TAG, "Tracing raw sensor events for ${seconds}s")
            }

            // 2.7.1b. Takes effect on the next bind, so end the ride and start
            // another — the registration is sent once, when the service binds.
            ACTION_REGISTER -> {
                val only = intent.getStringExtra(EXTRA_ONLY)
                if (only == "resistance") {
                    PelotonSensorServiceSource.registerResistanceOnly()
                } else {
                    PelotonSensorServiceSource.registerEverything()
                }
                Log.i(
                    TAG,
                    "Next bind registers: " +
                        PelotonSensorServiceSource.registerCommands.joinToString()
                )
            }

            ACTION_STRAP_BATTERY -> {
                val percent = intent.getIntExtra(EXTRA_PERCENT, -1).takeIf { it in 0..100 }
                com.pelonot.di.ServiceLocator.sensorRepository.setDebugStrapBatteryPercent(percent)
                Log.i(TAG, "Debug strap battery set to ${percent ?: "cleared"}")
            }

            else -> {
                SimulatedSensorSource.coastFor(seconds)
                Log.i(TAG, "Simulated rider stops pedalling for ${seconds}s")
            }
        }
    }

    private companion object {
        const val TAG = "DebugTelemetry"
        const val EXTRA_SECONDS = "seconds"
        const val DEFAULT_SECONDS = 30
        const val ACTION_CORRUPT = "com.pelonot.debug.CORRUPT"
        const val ACTION_SILENCE = "com.pelonot.debug.SILENCE"
        const val ACTION_DEAD_BOARD = "com.pelonot.debug.DEAD_BOARD"
        const val ACTION_STAND = "com.pelonot.debug.STAND"
        const val ACTION_TRACE = "com.pelonot.debug.TRACE"
        const val ACTION_RACE = "com.pelonot.debug.RACE"
        const val EXTRA_ON = "on"
        const val ACTION_REGISTER = "com.pelonot.debug.REGISTER"
        const val EXTRA_ONLY = "only"
        const val ACTION_STRAP_BATTERY = "com.pelonot.debug.STRAP_BATTERY"
        const val EXTRA_PERCENT = "percent"
    }
}
