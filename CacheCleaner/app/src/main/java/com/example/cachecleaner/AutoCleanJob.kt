package com.example.cachecleaner

import android.app.job.JobParameters
import android.app.job.JobService

/** Se ejecuta solo cada 12 h (aunque la app esté cerrada) y limpia caché y basura. */
class AutoCleanJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            try { Cleaner.autoClean(applicationContext) } catch (e: Throwable) { }
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true
}
