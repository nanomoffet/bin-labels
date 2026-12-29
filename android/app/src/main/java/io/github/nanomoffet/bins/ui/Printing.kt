package io.github.nanomoffet.bins.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.HttpAuthHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.nanomoffet.bins.app

/** Label layouts the server can render (same keys as the web app's /labels?size=). */
val LABEL_SIZES = listOf(
    "4x6" to "4×6 in sticker (1 per page)",
    "small" to "Small (1.5 in), cut from a letter sheet",
    "medium" to "Medium (2 in), cut from a letter sheet",
    "large" to "Large (3 in), cut from a letter sheet",
)

@Composable
fun LabelSizeDialog(count: Int, onDismiss: () -> Unit, onPrint: (String) -> Unit) {
    var size by rememberSaveable { mutableStateOf("4x6") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == 1) "Print label" else "Print $count labels") },
        text = {
            Column {
                LABEL_SIZES.forEach { (key, label) ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = size == key, role = Role.RadioButton) { size = key }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = size == key, onClick = null)
                        Text(label, Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPrint(size) }) { Text("Print") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Prints labels through Android's print system (any printer it knows, or Save
 * as PDF). The server renders the labels, so bins must have synced first:
 * syncs, then refuses with a message if any bin still isn't on the server.
 * `context` must be an Activity: the print dialog needs one.
 */
suspend fun printLabels(context: Context, codes: List<String>, size: String) {
    val repo = context.app.repo
    if (repo.getBins(codes).any { it.number == null }) repo.sync()
    val bins = repo.getBins(codes)
    if (bins.isEmpty()) return
    if (bins.any { it.number == null }) {
        toast(context, "Some of these bins haven't reached the server yet. Connect to it, sync, and try again.")
        return
    }
    val base = context.app.settings.server.value.base
    val url = Uri.parse("$base/labels").buildUpon().apply {
        bins.forEach { appendQueryParameter("bin", it.code) }
        appendQueryParameter("size", size)
    }.build().toString()
    val job = if (bins.size == 1) "Bin label #${bins[0].number}" else "${bins.size} bin labels"
    printUrl(context, url, job, if (size == "4x6") PrintAttributes.MediaSize.NA_INDEX_4X6 else PrintAttributes.MediaSize.NA_LETTER)
}

// The print framework needs the WebView alive until it has finished; keep one.
@SuppressLint("StaticFieldLeak")
private var printView: WebView? = null

@SuppressLint("SetJavaScriptEnabled")
private fun printUrl(context: Context, url: String, jobName: String, media: PrintAttributes.MediaSize) {
    val server = context.app.settings.server.value
    toast(context, "Preparing labels…")
    val view = WebView(context)
    view.settings.javaScriptEnabled = false
    view.webViewClient = object : WebViewClient() {
        private var triedLogin = false
        private var done = false

        override fun onReceivedHttpAuthRequest(v: WebView, handler: HttpAuthHandler, host: String, realm: String) {
            if (server.user.isNotEmpty() && !triedLogin) { triedLogin = true; handler.proceed(server.user, server.password) }
            else { done = true; handler.cancel(); toast(context, "The server refused the login. Check it in Settings.") }
        }

        override fun onReceivedError(v: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame && !done) { done = true; toast(context, "Couldn't load labels: ${error.description}") }
        }

        override fun onPageFinished(v: WebView, loadedUrl: String) {
            // Only the real labels page (not an error or login page), and only once.
            if (done || v.title != "Print labels") return
            done = true
            val pm = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
            val attrs = PrintAttributes.Builder()
                .setMediaSize(media)
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME)
                .build()
            pm.print(jobName, v.createPrintDocumentAdapter(jobName), attrs)
        }
    }
    printView = view
    view.loadUrl(url)
}
