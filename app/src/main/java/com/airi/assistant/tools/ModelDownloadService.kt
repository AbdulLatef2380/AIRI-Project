package com.airi.assistant.tools

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log

/** Compatibility tombstone: production transfers are owned by ModelDownloadWorker/WorkManager. */
@Deprecated("Use ModelDownloadWorker.enqueue/cancel and observe WorkManager work")
class ModelDownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.w("AIRI_MODEL_DOWNLOAD", "Ignoring obsolete service request; use WorkManager")
        stopSelfResult(startId)
        return START_NOT_STICKY
    }

    companion object {
        const val EXTRA_DOWNLOAD_URL = "download_url"
        const val EXTRA_FILENAME = "download_filename"
        const val EXTRA_EXPECTED_SIZE_BYTES = "download_expected_size_bytes"
        const val ACTION_DOWNLOAD_COMPLETE = "com.airi.assistant.ACTION_DOWNLOAD_COMPLETE"
        const val ACTION_CANCEL_DOWNLOAD = "com.airi.assistant.ACTION_CANCEL_DOWNLOAD"
        const val EXTRA_RESULT_FILENAME = "result_filename"
        const val EXTRA_RESULT_PATH = "result_path"
    }
}
