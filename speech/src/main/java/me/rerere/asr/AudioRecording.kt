package me.rerere.asr

import android.Manifest
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.annotation.RequiresPermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile

private const val SAMPLE_RATE = 16_000
private const val BYTES_PER_SECOND = SAMPLE_RATE * 2
private const val MAX_BYTES = 20 * 60 * BYTES_PER_SECOND

/** Write mono PCM directly to disk and finalize the WAV header on confirmation. */
@RequiresPermission(Manifest.permission.RECORD_AUDIO)
suspend fun recordWav(
    target: File,
    shouldFinish: () -> Boolean,
    onProgress: (seconds: Int) -> Unit,
) = withContext(Dispatchers.IO) {
    val channel = AudioFormat.CHANNEL_IN_MONO
    val format = AudioFormat.ENCODING_PCM_16BIT
    val minSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, channel, format)
    require(minSize > 0)
    val buffer = ByteArray(BYTES_PER_SECOND / 10)
    val recorder = AudioRecord(
        MediaRecorder.AudioSource.MIC, SAMPLE_RATE, channel, format, maxOf(minSize, buffer.size * 2)
    )
    try {
        RandomAccessFile(target, "rw").use { out ->
            out.setLength(0)
            out.seek(44)
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            var bytes = 0
            while (!shouldFinish() && bytes < MAX_BYTES) {
                ensureActive()
                val count = recorder.read(buffer, 0, minOf(buffer.size, MAX_BYTES - bytes))
                check(count > 0) { "AudioRecord.read failed ($count)" }
                out.write(buffer, 0, count)
                bytes += count
                onProgress(bytes / BYTES_PER_SECOND)
            }
            check(bytes > 0)
            out.seek(0)
            out.write(wavHeader(bytes, SAMPLE_RATE))
        }
    } finally {
        recorder.release()
    }
}
