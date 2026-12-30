package me.rerere.rikkahub.ui.components.ai

import android.annotation.SuppressLint
import android.util.Log
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CancellationException
import me.rerere.asr.recordWav
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Mic01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.ui.toast.ToastType
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.uuid.Uuid

@SuppressLint("MissingPermission") // Only shown after RECORD_AUDIO is granted.
@Composable
internal fun RecordingDialog(
    onRecorded: (File) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val finish = remember { AtomicBoolean() }
    var seconds by remember { mutableIntStateOf(-1) }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { onDismiss() }
    LaunchedEffect(Unit) {
        val temp = File(context.cacheDir, "${Uuid.random()}.wav")
        try {
            recordWav(temp, shouldFinish = finish::get) { seconds = it }
            onRecorded(temp)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("RecordingDialog", "Failed to record audio", e)
            toaster.show(context.getString(R.string.chat_input_recording_failed), type = ToastType.Error)
        } finally {
            temp.delete()
        }
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(HugeIcons.Mic01, contentDescription = stringResource(R.string.chat_input_record_audio)) },
        title = {
            val elapsed = seconds.coerceAtLeast(0)
            Text("%02d:%02d".format(elapsed / 60, elapsed % 60), style = MaterialTheme.typography.displaySmall)
        },
        confirmButton = {
            Button(onClick = { finish.set(true) }, enabled = seconds >= 0) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
