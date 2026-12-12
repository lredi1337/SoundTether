package com.soundtether.app.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.soundtether.app.R
import com.soundtether.app.net.ServerInfo

/** Подтверждение запуска трансляции по ссылке soundtether://…?start=… */
@Composable
fun LinkStartDialog(server: ServerInfo, mode: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val mic = mode == "mic"
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Ar.Card,
        title = { Text(stringResource(if (mic) R.string.link_mic_title else R.string.link_speaker_title)) },
        text = { Text(stringResource(if (mic) R.string.link_mic_text else R.string.link_speaker_text, server.key), color = Ar.Dim) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.link_start), color = Ar.RedHi) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = Ar.Dim) } },
    )
}
