package com.karaoke.mic

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.karaoke.mic.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var audioManager: AudioManager
    private var isMicActive = false

    private external fun nativeStartAudio(): Boolean
    private external fun nativeStopAudio()
    private external fun nativeSetVolume(gain: Float)
    private external fun nativeSetEchoMix(mix: Float)
    private external fun nativeSetEchoDelayMs(delayMs: Float)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true
        if (micGranted) {
            toggleAudioStream()
        } else {
            Toast.makeText(this, "Izin mikrofon diperlukan untuk karaoke", Toast.LENGTH_SHORT).show()
        }
        updateOutputStatusLabel()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        System.loadLibrary("karaokemic")

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager

        setupControls()
        updateOutputStatusLabel()
    }

    private fun setupControls() {
        binding.btnToggleMic.setOnClickListener {
            if (!isMicActive) {
                ensurePermissionsAndStart()
            } else {
                toggleAudioStream()
            }
        }

        binding.btnRouteBluetooth.setOnClickListener {
            routeToBluetoothIfAvailable()
            updateOutputStatusLabel()
        }

        binding.btnRouteDefault.setOnClickListener {
            clearCustomCommunicationDevice()
            updateOutputStatusLabel()
        }

        binding.seekVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val gain = progress / 100f
                binding.tvVolumeLabel.text = "Volume Mic: $progress%"
                nativeSetVolume(gain)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.seekEchoMix.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val mix = progress / 100f
                binding.tvEchoMixLabel.text = "Level Echo: $progress%"
                nativeSetEchoMix(mix)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.seekEchoDelay.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val delayMs = progress.coerceAtLeast(30).toFloat()
                binding.tvEchoDelayLabel.text = "Jeda Echo (Delay): ${delayMs.toInt()} ms"
                nativeSetEchoDelayMs(delayMs)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        nativeSetVolume(binding.seekVolume.progress / 100f)
        nativeSetEchoMix(binding.seekEchoMix.progress / 100f)
        nativeSetEchoDelayMs(binding.seekEchoDelay.progress.coerceAtLeast(30).toFloat())
    }

    private fun ensurePermissionsAndStart() {
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            needed.add(Manifest.permission.BLUETOOTH_CONNECT)
        }

        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isEmpty()) {
            toggleAudioStream()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun toggleAudioStream() {
        if (!isMicActive) {
            val started = nativeStartAudio()
            if (started) {
                isMicActive = true
                binding.btnToggleMic.text = "Hentikan Karaoke Mic"
                Toast.makeText(this, "Karaoke Mic aktif", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Gagal memulai stream audio", Toast.LENGTH_SHORT).show()
            }
        } else {
            nativeStopAudio()
            isMicActive = false
            binding.btnToggleMic.text = "Mulai Karaoke Mic"
        }
    }

    private fun routeToBluetoothIfAvailable() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED
            ) {
                Toast.makeText(this, "Berikan izin Bluetooth terlebih dahulu", Toast.LENGTH_SHORT).show()
                return
            }

            val btDevice = audioManager.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
            }

            if (btDevice != null) {
                val success = audioManager.setCommunicationDevice(btDevice)
                Toast.makeText(
                    this,
                    if (success) "Dialihkan ke ${btDevice.productName}" else "Gagal mengalihkan Bluetooth",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(this, "Tidak ada perangkat audio Bluetooth terhubung", Toast.LENGTH_SHORT).show()
            }
        } else {
            @Suppress("DEPRECATION")
            audioManager.isBluetoothScoOn = true
            @Suppress("DEPRECATION")
            audioManager.startBluetoothSco()
        }
    }

    private fun clearCustomCommunicationDevice() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            audioManager.stopBluetoothSco()
            @Suppress("DEPRECATION")
            audioManager.isBluetoothScoOn = false
        }
        Toast.makeText(this, "Dikembalikan ke rute audio default", Toast.LENGTH_SHORT).show()
    }

    private fun updateOutputStatusLabel() {
        val hasBtPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val activeName = if (hasBtPermission) {
            devices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            }?.productName?.toString()
        } else {
            "Perangkat Audio (Izin BT belum diberikan)"
        }

        binding.tvOutputStatus.text = "Output aktif: ${activeName ?: "Speaker / Sistem"}"
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isMicActive) {
            nativeStopAudio()
            isMicActive = false
        }
    }
}
