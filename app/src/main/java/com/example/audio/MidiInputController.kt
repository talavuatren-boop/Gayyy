package com.example.audio

import android.content.Context
import android.content.pm.PackageManager
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Hardware USB & Bluetooth MIDI keyboard controller using Android's MidiManager (API 24+).
 * Decodes multi-event MIDI packets & running status in real time:
 * - 0x90 / 0x80 Note-On & Note-Off with full 1..127 velocity
 * - 0xB0 CC64 Sustain Pedal (Damper)
 * - 0xE0 14-bit Pitch Bend (+/- 2 semitones)
 */
class MidiInputController(
    private val context: Context,
    private val playbackEngine: PlaybackEngine
) {
    companion object {
        private const val TAG = "MidiInputController"
    }

    private val _connectedDevices = MutableStateFlow<List<String>>(emptyList())
    val connectedDevices: StateFlow<List<String>> = _connectedDevices.asStateFlow()

    private val midiManager: MidiManager? by lazy {
        val hasMidi = runCatching {
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_MIDI)
        }.getOrDefault(false)
        if (!hasMidi) null else context.getSystemService(Context.MIDI_SERVICE) as? MidiManager
    }

    private val openDevices = ConcurrentHashMap<Int, MidiDevice>()
    private val openPorts = ConcurrentHashMap<Int, MutableList<MidiOutputPort>>()
    private val deviceNames = ConcurrentHashMap<Int, String>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var started = false

    private val receiver = object : MidiReceiver() {
        private var runningStatus = 0

        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            if (offset < 0 || count <= 0 || offset >= msg.size) return
            var i = offset
            val end = (offset + count).coerceAtMost(msg.size)
            while (i < end) {
                val b = msg[i].toInt() and 0xFF
                if (b >= 0xF8) {
                    // System Real-Time messages can appear anywhere; skip 1 byte without altering runningStatus
                    i++
                    continue
                }
                if (b >= 0x80) {
                    if (b < 0xF0) {
                        runningStatus = b
                        i++
                    } else {
                        // System Common / SysEx
                        runningStatus = 0
                        if (b == 0xF0) {
                            while (i < end && (msg[i].toInt() and 0xFF) != 0xF7) i++
                            if (i < end) i++
                        } else if (b == 0xF1 || b == 0xF3) {
                            i += 2
                        } else if (b == 0xF2) {
                            i += 3
                        } else {
                            i++
                        }
                        continue
                    }
                } else if (runningStatus == 0) {
                    i++
                    continue
                }

                val status = runningStatus
                val eventType = status and 0xF0
                when (eventType) {
                    0x80, 0x90, 0xA0, 0xB0, 0xE0 -> {
                        if (i + 1 >= end) break
                        val d1 = msg[i].toInt() and 0x7F
                        val d2 = msg[i + 1].toInt() and 0x7F
                        i += 2
                        handleThreeByteMidiEvent(eventType, d1, d2)
                    }
                    0xC0, 0xD0 -> {
                        if (i >= end) break
                        i += 1
                    }
                    else -> i++
                }
            }
        }
    }

    private fun handleThreeByteMidiEvent(eventType: Int, d1: Int, d2: Int) {
        when (eventType) {
            0x90 -> {
                if (d2 > 0) {
                    playbackEngine.triggerMidiNoteOn(d1, d2)
                } else {
                    playbackEngine.triggerMidiNoteOff(d1)
                }
            }
            0x80 -> {
                playbackEngine.triggerMidiNoteOff(d1)
            }
            0xB0 -> {
                when (d1) {
                    64 -> playbackEngine.setSustainPedal(d2 >= 64)   // CC64 Damper / Sustain
                    66 -> playbackEngine.setSostenutoPedal(d2 >= 64) // CC66 Sostenuto
                    67 -> playbackEngine.setSoftPedal(d2 >= 64)      // CC67 Soft / Una Corda
                    123, 120 -> playbackEngine.releaseAllExternalMidiNotes()
                }
            }
            0xE0 -> {
                val bend14 = ((d2 shl 7) or d1) - 8192
                val semitones = (bend14 / 8192.0f) * 2.0f
                playbackEngine.setPitchBend(semitones)
            }
        }
    }

    private val deviceCallback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(device: MidiDeviceInfo) {
            openDeviceIfOutput(device)
        }

        override fun onDeviceRemoved(device: MidiDeviceInfo) {
            closeDevice(device.id)
        }
    }

    fun start() {
        if (started) return
        val mgr = midiManager ?: return
        started = true
        runCatching {
            @Suppress("DEPRECATION")
            mgr.registerDeviceCallback(deviceCallback, mainHandler)

            val existing = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                mgr.getDevicesForTransport(MidiManager.TRANSPORT_MIDI_BYTE_STREAM)
            } else {
                @Suppress("DEPRECATION")
                mgr.devices.toList()
            }
            existing.forEach { openDeviceIfOutput(it) }
        }.onFailure {
            Log.w(TAG, "MIDI manager initialization skipped: ${it.message}")
        }
    }

    private fun openDeviceIfOutput(info: MidiDeviceInfo) {
        if (info.outputPortCount <= 0) return
        if (openDevices.containsKey(info.id)) return
        val mgr = midiManager ?: return
        val label = info.properties.getString(MidiDeviceInfo.PROPERTY_NAME)
            ?: info.properties.getString(MidiDeviceInfo.PROPERTY_PRODUCT)
            ?: "MIDI Keyboard #${info.id}"

        runCatching {
            mgr.openDevice(info, { device ->
                if (device == null) return@openDevice
                openDevices[info.id] = device
                deviceNames[info.id] = label
                val ports = mutableListOf<MidiOutputPort>()
                for (portInfo in info.ports) {
                    if (portInfo.type == MidiDeviceInfo.PortInfo.TYPE_OUTPUT) {
                        val outPort = device.openOutputPort(portInfo.portNumber)
                        if (outPort != null) {
                            outPort.connect(receiver)
                            ports.add(outPort)
                        }
                    }
                }
                openPorts[info.id] = ports
                refreshDeviceList()
            }, mainHandler)
        }
    }

    private fun closeDevice(deviceId: Int) {
        openPorts.remove(deviceId)?.forEach { port ->
            runCatching { port.disconnect(receiver) }
            runCatching { port.close() }
        }
        openDevices.remove(deviceId)?.let { dev ->
            runCatching { dev.close() }
        }
        deviceNames.remove(deviceId)
        refreshDeviceList()
    }

    private fun refreshDeviceList() {
        _connectedDevices.value = deviceNames.values.toList()
    }

    fun stop() {
        val mgr = midiManager
        if (started && mgr != null) {
            runCatching {
                @Suppress("DEPRECATION")
                mgr.unregisterDeviceCallback(deviceCallback)
            }
        }
        started = false
        val ids = openDevices.keys.toList()
        ids.forEach { closeDevice(it) }
    }
}
