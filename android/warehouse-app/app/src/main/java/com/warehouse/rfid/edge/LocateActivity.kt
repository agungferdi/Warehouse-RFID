package com.warehouse.rfid.edge

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.rscja.deviceapi.RFIDWithUHFUART
import com.rscja.deviceapi.interfaces.IUHF
import com.rscja.deviceapi.interfaces.IUHFLocationCallback
import com.warehouse.rfid.edge.ui.screens.LocateScreen
import com.warehouse.rfid.edge.ui.screens.LocateScreenCallbacks
import com.warehouse.rfid.edge.ui.screens.LocateScreenState
import com.warehouse.rfid.edge.ui.theme.WarehouseAppTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LocateActivity : ComponentActivity() {

    companion object {
        private const val TAG = "LocateActivity"
        // Geiger-counter feel: far from the tag beeps rarely, right on top of it beeps almost
        // continuously. Interpolated linearly between these two bounds by proximityValue (0-100).
        private const val BEEP_INTERVAL_MAX_MS = 900L
        private const val BEEP_INTERVAL_MIN_MS = 90L

        // Word offset into the EPC memory bank where the EPC code itself begins (after the
        // CRC-16 and PC words) — see the comment in startSearch().
        private const val EPC_DATA_WORD_OFFSET = 2
    }

    private var mReader: RFIDWithUHFUART? = null
    private var locateTone: ToneGenerator? = null
    private var lastBeepAtMs = 0L
    private lateinit var targetEpc: String

    private var isReaderReady by mutableStateOf(false)
    private var isSearching by mutableStateOf(false)
    private var proximityValue by mutableStateOf(0)
    private var isValid by mutableStateOf(false)
    private var statusText by mutableStateOf("Preparing reader…")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        targetEpc = intent.getStringExtra(FindProductActivity.EXTRA_EPC) ?: ""
        val sku = intent.getStringExtra(FindProductActivity.EXTRA_SKU) ?: ""
        val productName = intent.getStringExtra(FindProductActivity.EXTRA_PRODUCT_NAME) ?: ""
        val location = intent.getStringExtra(FindProductActivity.EXTRA_LOCATION)

        val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        val maxAlarmVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        audioManager.setStreamVolume(AudioManager.STREAM_ALARM, maxAlarmVolume, 0)
        locateTone = ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME)

        setContent {
            WarehouseAppTheme {
                LocateScreen(
                    state = LocateScreenState(
                        sku = sku,
                        productName = productName,
                        knownLocation = location,
                        isSearching = isSearching,
                        proximityValue = proximityValue,
                        isValid = isValid,
                        statusText = statusText,
                    ),
                    callbacks = LocateScreenCallbacks(
                        onBack = { finish() },
                        onStartStop = { toggleSearch() },
                    ),
                )
            }
        }

        initRfid()
    }

    private fun initRfid() {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                mReader = RFIDWithUHFUART.getInstance()
                val ok = mReader?.init(this@LocateActivity) ?: false
                withContext(Dispatchers.Main) {
                    isReaderReady = ok
                    statusText = if (ok) "Tap Start to begin searching for this tag." else "RFID init failed."
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    statusText = "RFID init error."
                }
            }
        }
    }

    private fun toggleSearch() {
        if (isSearching) stopSearch() else startSearch()
    }

    private fun startSearch() {
        val reader = mReader ?: return
        if (!isReaderReady || targetEpc.isEmpty()) return
        // EPC Gen2 memory layout for the EPC bank: word 0 = CRC-16, word 1 = PC (Protocol
        // Control), and the EPC code itself only starts at word 2. ptr=0 — what we used before —
        // points at the CRC, not the EPC, so the firmware never actually matched our tag.
        Log.d(TAG, "startLocation epc=$targetEpc bank=${IUHF.Bank_EPC} ptr=$EPC_DATA_WORD_OFFSET")

        val started = reader.startLocation(
            this,
            targetEpc,
            IUHF.Bank_EPC,
            EPC_DATA_WORD_OFFSET,
            object : IUHFLocationCallback {
                override fun getLocationValue(value: Int, valid: Boolean) {
                    Log.d(TAG, "getLocationValue value=$value valid=$valid")
                    playLocateBeep(value, valid)
                    runOnUiThread {
                        proximityValue = value
                        isValid = valid
                        statusText = proximityStatus(value, valid)
                    }
                }
            },
        )
        Log.d(TAG, "startLocation returned $started")
        if (started) {
            isSearching = true
            statusText = "Searching… move around to get a reading."
        } else {
            statusText = "Failed to start locating — try again."
        }
    }

    /** Runs on the SDK's own locate callback thread — audio calls are safe off the UI thread. */
    private fun playLocateBeep(value: Int, valid: Boolean) {
        if (!valid || value <= 0) return
        val fraction = value.coerceIn(0, 100) / 100f
        val interval = (BEEP_INTERVAL_MAX_MS - (BEEP_INTERVAL_MAX_MS - BEEP_INTERVAL_MIN_MS) * fraction).toLong()
        val now = SystemClock.elapsedRealtime()
        if (now - lastBeepAtMs >= interval) {
            lastBeepAtMs = now
            locateTone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 80)
        }
    }

    private fun stopSearch() {
        mReader?.stopLocation()
        isSearching = false
        isValid = false
        proximityValue = 0
        statusText = "Stopped. Tap Start to search again."
    }

    private fun proximityStatus(value: Int, valid: Boolean): String = when {
        !valid -> "Searching… move around to get a reading."
        value < 20 -> "Cold — keep moving around."
        value < 50 -> "Warm — getting closer."
        value < 80 -> "Hot — you're close."
        else -> "Very close! You're almost on top of it."
    }

    override fun onDestroy() {
        super.onDestroy()
        val reader = mReader
        if (reader != null) {
            if (isSearching) reader.stopLocation()
            reader.free()
            mReader = null
        }
        locateTone?.release()
        locateTone = null
    }
}
