package com.moneymanager.screens.android

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import com.moneymanager.core.strategy.SourceFile
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.pages.frame.Appearance
import com.moneymanager.pages.sources.ReportRef
import com.moneymanager.pages.wizard.StartPages
import com.moneymanager.screens.parts.Loading
import com.moneymanager.screens.parts.LocalFingers
import com.moneymanager.screens.parts.LocalSystemBack
import com.moneymanager.screens.shell.AppContent
import com.moneymanager.screens.shell.Plain
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val scope: CoroutineScope = MainScope()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val phone = running ?: Phone(applicationContext).also { running = it }
        phone.consent.attach(this)
        // One that is made again is given the same intent, whose files were taken the first time.
        if (savedInstanceState == null) take(phone, intent)
        setContent {
            val app = phone.app
            SystemBars(app.appearance)
            CompositionLocalProvider(
                LocalSystemBack provides { enabled, back -> BackHandler(enabled, back) },
                LocalFingers provides true,
            ) {
                Plain(app) {
                    // Behind the bars of the system is the page's own ground, and nothing of the page.
                    Box(Modifier.safeDrawingPadding()) {
                        val start by produceState<StartPages?>(null) { value = phone.start.await() }
                        val started = start
                        if (started == null) {
                            Loading(what = "Opening")
                        } else {
                            AppContent(app, started) { session, show ->
                                LaunchedEffect(session) {
                                    for (files in phone.shared) {
                                        session.add(files)
                                        show(ReportRef)
                                    }
                                }
                                Modifier
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        running?.let { take(it, intent) }
    }

    override fun onDestroy() {
        running?.consent?.detach()
        scope.cancel()
        super.onDestroy()
    }

    /** The clock and battery are drawn dark or light to go with the app's own look, which need not be the system's. */
    @Composable
    private fun SystemBars(appearance: Appearance) {
        val dark =
            when (appearance) {
                Appearance.SYSTEM -> isSystemInDarkTheme()
                Appearance.LIGHT -> false
                Appearance.DARK -> true
            }
        LaunchedEffect(dark) {
            val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
            enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        }
    }

    private fun take(
        phone: Phone,
        intent: Intent,
    ) {
        val uris = sharedBy(intent)
        if (uris.isEmpty()) return
        scope.launch {
            val files = withContext(ioDispatcher) { uris.mapNotNull(::read) }
            // Nothing would otherwise happen, and a person would think that it had been added.
            if (files.size < uris.size) Toast.makeText(this@MainActivity, "A shared file couldn't be read", Toast.LENGTH_LONG).show()
            if (files.isNotEmpty()) phone.shared.send(files)
        }
    }

    private fun sharedBy(intent: Intent): List<Uri> =
        when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }

    // One that can't be read never stops the others. Only what another app hands over is read, never a file of ours.
    private fun read(uri: Uri): SourceFile? =
        runCatchingCancellable {
            if (uri.scheme != "content") return@runCatchingCancellable null
            val name =
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            contentResolver.openInputStream(uri)?.use { SourceFile(name ?: "shared file", it.readBytes()) }
        }.getOrNull()

    private companion object {
        var running: Phone? = null
    }
}
