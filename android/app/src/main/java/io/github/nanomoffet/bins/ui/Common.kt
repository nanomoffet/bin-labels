package io.github.nanomoffet.bins.ui

import android.content.Context
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import io.github.nanomoffet.bins.data.Repository
import kotlinx.coroutines.launch

/** Sync button for top bars: spinner while syncing, tap to sync now. */
@Composable
fun SyncAction(repo: Repository) {
    val status by repo.syncStatus.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    if (status.running) {
        CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
    } else {
        IconButton(onClick = { scope.launch { repo.sync() } }) { Icon(Icons.Default.Sync, "Sync now") }
    }
}

/** Explains when changes are only on this phone. Shows nothing when all is synced. */
@Composable
fun SyncBanner(repo: Repository) {
    val status by repo.syncStatus.collectAsStateWithLifecycle()
    val pending by repo.pendingCount.collectAsStateWithLifecycle(0)
    val (icon, text) = when {
        status.error != null -> Icons.Default.CloudOff to buildString {
            append("Not synced")
            if (pending > 0) append(" · $pending change${if (pending == 1) "" else "s"} saved on this phone")
            append("\n${status.error}")
        }
        pending > 0 && !status.running -> Icons.Default.CloudUpload to "$pending change${if (pending == 1) "" else "s"} waiting to sync"
        status.lastRejected > 0 -> Icons.Default.CloudOff to
            "${status.lastRejected} change${if (status.lastRejected == 1) " was" else "s were"} skipped because the bin or item was deleted elsewhere"
        else -> return
    }
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null)
            Text(text, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun rememberQr(text: String, sizePx: Int = 512): ImageBitmap = remember(text) {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, mapOf(EncodeHintType.MARGIN to 1))
    val px = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) 0xFF000000.toInt() else -1 }
    Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** Opens Google's built-in QR scanner (no camera permission needed). */
fun scanLabel(context: Context, onCode: (String) -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { barcode ->
            val code = Repository.codeFromUrl(barcode.rawValue)
            if (code != null) onCode(code) else toast(context, "That QR code isn't a bin label")
        }
        .addOnFailureListener { toast(context, "Scanner unavailable: ${it.message}") }
}

fun toast(context: Context, msg: String) = Toast.makeText(context, msg, Toast.LENGTH_LONG).show()

@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(32.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

fun binTitle(number: Int?, name: String) = if (number != null) "#$number $name" else name
