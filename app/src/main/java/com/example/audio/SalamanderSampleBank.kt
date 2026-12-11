package com.example.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

sealed class SampleLoadState {
    data object Idle : SampleLoadState()
    data class Loading(val loadedCount: Int, val totalCount: Int, val currentLabel: String) : SampleLoadState()
    data class Ready(val loadedCount: Int, val totalCount: Int, val libraryName: String) : SampleLoadState()
    data class Error(val loadedCount: Int, val totalCount: Int, val message: String) : SampleLoadState()
}

class SampleZone(
    val rootMidi: Int,
    val noteName: String,
    val samples: FloatArray,
    val sampleRate: Int
)

data class ZoneMatch(
    val zone: SampleZone,
    val pitchRatio: Float
)

/**
 * Asynchronous multisample manager for the CC-BY 3.0 Salamander Concert Grand Piano (Yamaha C5).
 * Downloads & caches 30 minor-third multisamples across A0..C8 into app-private storage,
 * decodes them via Android MediaExtractor + MediaCodec into 44.1 kHz float PCM buffers,
 * trims MP3 encoder delay for 0ms attack response, and balances per-zone loudness.
 */
class SalamanderSampleBank(
    private val appContext: Context? = null
) {
    companion object {
        private const val TAG = "SalamanderSampleBank"
        const val TARGET_SAMPLE_RATE = 44100
        private const val MAX_ZONE_SECONDS = 7.5f

        private val MIRROR_BASES = listOf(
            "https://tonejs.github.io/audio/salamander/",
            "https://cdn.jsdelivr.net/gh/Tonejs/audio@master/salamander/",
            "https://gleitz.github.io/midi-js-soundfonts/MusyngKite/acoustic_grand_piano-mp3/"
        )

        // Prioritize center octaves first so the primary playing range is ready within ~250ms
        val SALAMANDER_ZONES: List<Pair<Int, String>> = listOf(
            60 to "C4", 57 to "A3", 63 to "Ds4", 66 to "Fs4",
            69 to "A4", 72 to "C5", 54 to "Fs3", 51 to "Ds3",
            48 to "C3", 75 to "Ds5", 78 to "Fs5", 81 to "A5",
            84 to "C6", 45 to "A2", 42 to "Fs2", 39 to "Ds2",
            36 to "C2", 87 to "Ds6", 90 to "Fs6", 93 to "A6",
            96 to "C7", 33 to "A1", 30 to "Fs1", 27 to "Ds1",
            24 to "C1", 21 to "A0", 99 to "Ds7", 102 to "Fs7",
            105 to "A7", 108 to "C8"
        )
    }

    private val zones = ConcurrentHashMap<Int, SampleZone>()
    private val _loadState = MutableStateFlow<SampleLoadState>(SampleLoadState.Idle)
    val loadState: StateFlow<SampleLoadState> = _loadState.asStateFlow()

    private var loadJob: Job? = null

    val loadedZoneCount: Int get() = zones.size
    val totalZoneCount: Int get() = SALAMANDER_ZONES.size

    fun startLoadingAsync(scope: CoroutineScope) {
        val ctx = appContext ?: return
        if (loadJob?.isActive == true) return
        if (zones.size == SALAMANDER_ZONES.size) {
            _loadState.value = SampleLoadState.Ready(zones.size, SALAMANDER_ZONES.size, "Salamander Concert Grand")
            return
        }

        loadJob = scope.launch(Dispatchers.IO) {
            val cacheDir = File(ctx.filesDir, "salamander_grand_v1").apply { mkdirs() }
            val total = SALAMANDER_ZONES.size
            val completed = AtomicInteger(zones.size)
            val failed = AtomicInteger(0)

            _loadState.value = SampleLoadState.Loading(completed.get(), total, "Initializing sample cache...")

            // Limit concurrency to 4 workers to keep CPU & network smooth
            val dispatcher = Dispatchers.IO.limitedParallelism(4)
            val jobs = SALAMANDER_ZONES.map { (midi, name) ->
                async(dispatcher) {
                    if (zones.containsKey(midi)) return@async
                    val localFile = File(cacheDir, "$name.mp3")
                    val downloaded = if (localFile.exists() && localFile.length() > 2048L) {
                        true
                    } else {
                        downloadZoneWithFallback(name, localFile)
                    }
                    if (!downloaded) {
                        failed.incrementAndGet()
                        return@async
                    }

                    val decoded = decodeMp3To44100Float(localFile)
                    if (decoded == null || decoded.size < 2048) {
                        runCatching { localFile.delete() }
                        failed.incrementAndGet()
                        return@async
                    }

                    zones[midi] = SampleZone(
                        rootMidi = midi,
                        noteName = name,
                        samples = decoded,
                        sampleRate = TARGET_SAMPLE_RATE
                    )
                    val doneCount = completed.incrementAndGet()
                    _loadState.value = SampleLoadState.Loading(doneCount, total, name)
                }
            }
            jobs.awaitAll()

            val loadedNow = zones.size
            if (loadedNow == 0) {
                _loadState.value = SampleLoadState.Error(
                    loadedCount = 0,
                    totalCount = total,
                    message = "Unable to download Concert Grand samples (offline or blocked). Using acoustic fallback; tap Retry when online."
                )
            } else if (loadedNow < total / 2) {
                _loadState.value = SampleLoadState.Error(
                    loadedCount = loadedNow,
                    totalCount = total,
                    message = "Loaded $loadedNow/$total Concert Grand zones. Tap Retry to complete library."
                )
            } else {
                _loadState.value = SampleLoadState.Ready(
                    loadedCount = loadedNow,
                    totalCount = total,
                    libraryName = "Salamander Concert Grand ($loadedNow/$total)"
                )
            }
        }
    }

    fun retryLoading(scope: CoroutineScope) {
        loadJob?.cancel()
        loadJob = null
        startLoadingAsync(scope)
    }

    /**
     * Finds the nearest loaded multisample zone for the requested MIDI pitch and computes the
     * fractional playback ratio. Returns null if no samples are loaded yet.
     */
    fun resolveZone(midi: Int): ZoneMatch? {
        if (zones.isEmpty()) return null
        var bestZone: SampleZone? = null
        var bestDist = Int.MAX_VALUE
        for (z in zones.values) {
            val d = abs(z.rootMidi - midi)
            if (d < bestDist) {
                bestDist = d
                bestZone = z
                if (d == 0) break
            }
        }
        val chosen = bestZone ?: return null
        val ratio = 2.0.pow((midi - chosen.rootMidi) / 12.0).toFloat()
        return ZoneMatch(chosen, ratio)
    }

    /**
     * Exposed for unit testing custom pre-populated sample banks.
     */
    internal fun registerTestZone(rootMidi: Int, name: String, pcm: FloatArray) {
        zones[rootMidi] = SampleZone(rootMidi, name, pcm, TARGET_SAMPLE_RATE)
        _loadState.value = SampleLoadState.Ready(zones.size, SALAMANDER_ZONES.size, "Test Grand")
    }

    private fun downloadZoneWithFallback(noteName: String, dest: File): Boolean {
        val tmp = File(dest.parentFile, "$noteName.tmp")
        val altFlatName = noteName
            .replace("Ds", "Eb")
            .replace("Fs", "Gb")
        for (base in MIRROR_BASES) {
            val fileSlug = if (base.contains("MusyngKite")) altFlatName else noteName
            val ok = runCatching {
                val conn = (URL("$base$fileSlug.mp3").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 12000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "PianoStudio-Android/1.0")
                }
                try {
                    if (conn.responseCode !in 200..299) return@runCatching false
                    conn.inputStream.use { input ->
                        FileOutputStream(tmp).use { output ->
                            input.copyTo(output, bufferSize = 16384)
                        }
                    }
                    if (tmp.length() > 2048L) {
                        if (dest.exists()) dest.delete()
                        tmp.renameTo(dest)
                    } else {
                        false
                    }
                } finally {
                    conn.disconnect()
                }
            }.getOrDefault(false)
            if (ok) return true
        }
        runCatching { tmp.delete() }
        return false
    }

    private fun decodeMp3To44100Float(file: File): FloatArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            var trackIndex = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    trackFormat = fmt
                    break
                }
            }
            if (trackIndex < 0 || trackFormat == null) return null
            extractor.selectTrack(trackIndex)

            val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: return null
            var srcRate = trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcChannels = trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(trackFormat, null, null, 0)
            codec.start()

            val maxInputFrames = (srcRate * MAX_ZONE_SECONDS).toInt().coerceAtLeast(44100)
            val monoChunks = ArrayList<FloatArray>(32)
            var totalMonoFrames = 0

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone && totalMonoFrames < maxInputFrames) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val readSize = extractor.readSampleData(inBuf, 0)
                            if (readSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, readSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFmt = codec.outputFormat
                        if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val shortCount = shortBuf.remaining()
                            val ch = srcChannels.coerceAtLeast(1)
                            val frames = shortCount / ch
                            val chunk = FloatArray(frames)
                            val tmpShorts = ShortArray(shortCount)
                            shortBuf.get(tmpShorts)

                            for (f in 0 until frames) {
                                var sum = 0f
                                val base = f * ch
                                for (c in 0 until ch) {
                                    sum += tmpShorts[base + c] / 32768.0f
                                }
                                chunk[f] = sum / ch
                            }
                            monoChunks.add(chunk)
                            totalMonoFrames += frames
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            if (totalMonoFrames == 0) return null
            val rawMono = FloatArray(totalMonoFrames)
            var offset = 0
            for (c in monoChunks) {
                System.arraycopy(c, 0, rawMono, offset, c.size)
                offset += c.size
            }

            // Resample to 44100 Hz if needed
            val resampled = if (srcRate == TARGET_SAMPLE_RATE || srcRate <= 0) {
                rawMono
            } else {
                val outLen = ((rawMono.size.toLong() * TARGET_SAMPLE_RATE) / srcRate).toInt().coerceAtLeast(1)
                val ratio = srcRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
                FloatArray(outLen) { i ->
                    val pos = i * ratio
                    val idx0 = pos.toInt().coerceIn(0, rawMono.lastIndex)
                    val idx1 = min(idx0 + 1, rawMono.lastIndex)
                    val frac = (pos - idx0).toFloat()
                    rawMono[idx0] + (rawMono[idx1] - rawMono[idx0]) * frac
                }
            }

            // Trim leading MP3 encoder silence padding (~25ms) without clipping hammer thud
            var startTrim = 0
            val scanLimit = min(resampled.size - 1, 2400)
            while (startTrim < scanLimit && abs(resampled[startTrim]) < 0.0008f) {
                startTrim++
            }
            val cleanLen = (resampled.size - startTrim).coerceAtLeast(1)
            val trimmed = FloatArray(cleanLen)
            System.arraycopy(resampled, startTrim, trimmed, 0, cleanLen)

            // Preserve natural octave dynamic balance while keeping headroom
            var peak = 0f
            for (s in trimmed) {
                val a = abs(s)
                if (a > peak) peak = a
            }
            val normGain = if (peak > 0.01f) (0.78f / peak).coerceIn(0.65f, 1.8f) else 1.0f
            val fadeInSamples = min(36, trimmed.size)
            val fadeOutSamples = min(1800, trimmed.size / 4)

            for (i in trimmed.indices) {
                var s = trimmed[i] * normGain
                if (i < fadeInSamples) {
                    s *= (i + 1).toFloat() / fadeInSamples
                }
                val fromEnd = trimmed.size - 1 - i
                if (fromEnd < fadeOutSamples) {
                    s *= (fromEnd.toFloat() / fadeOutSamples)
                }
                trimmed[i] = s
            }
            return trimmed
        } catch (t: Throwable) {
            Log.w(TAG, "Decode failed for ${file.name}: ${t.message}")
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }
}
