package com.example

import android.app.Application
import androidx.lifecycle.ProcessLifecycleOwner
import com.example.account.SurgeSyncScheduler
import com.example.util.AppForegroundTracker
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlin.concurrent.thread

/**
 * PdfBox-Android needs its resource loader initialized once, before the first
 * PDF is opened, or PDF parsing throws. It copies font/resource assets out of
 * the APK the first time it runs, which is not instant \u2014 running it
 * synchronously on the main thread here would add to every cold start even
 * though most sessions never open a PDF at all. Doing it on a background
 * thread means it's ready well before a user could realistically pick a file
 * to analyze, without costing any startup time.
 */
class SurgeApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        com.example.voice.TtsDiag.init(applicationContext)
        // Startup release/compatibility marker: which model release and which
        // phoneme stage this build is verified against, next to the uncaught
        // crash capture below so a crash log is always self-describing.
        com.example.voice.TtsDiag.append(
            "Surge.AI TTS startup: model=${com.example.voice.KokoroTtsEngine.KOKORO_RELEASE} | " +
                "g2p=${com.example.voice.KokoroTtsEngine.G2P_LABEL}"
        )
        installCrashCapture()
        thread(name = "pdfbox-init", priority = Thread.MIN_PRIORITY) {
            PDFBoxResourceLoader.init(applicationContext)
        }
        // Whole-process foreground/background tracking, used to decide
        // whether a finished response should trigger a system notification.
        ProcessLifecycleOwner.get().lifecycle.addObserver(AppForegroundTracker)
        // Constraint-aware background cloud sync. No-op unless the Supabase
        // URL + anon key are configured, so local-first installs create no
        // background work. Runs on the OS's schedule (network + battery aware),
        // separate from the in-process AI generation work.
        SurgeSyncScheduler.schedule(this)
    }

    /** Keep an uncaught crash's details in tts_diag.log so an on-device TTS
     *  crash can be traced to the last [KOKORO] stage, then delegate to the
     *  previous handler so the app still behaves identically (never swallow). */
    private fun installCrashCapture() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            com.example.voice.TtsDiag.append("UNCAUGHT on ${thread.name}", throwable)
            previous?.uncaughtException(thread, throwable)
        }
    }
}
