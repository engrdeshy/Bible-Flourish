package me.xizzhu.android.joshua.backup

import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.xizzhu.android.joshua.core.BackupManager
import org.json.JSONObject

@Singleton
class DriveSync @Inject constructor(private val app: Application, private val manager: BackupManager) {
    private val prefs = app.getSharedPreferences("document-sync", Context.MODE_PRIVATE)
    private val resolver = app.contentResolver
    private val scheduler = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
    private val mutex = Mutex()
    private val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    private val jobId = 2209
    val enabled get() = prefs.contains("uri")
    val recovery get() = File(app.noBackupFilesDir, "before-sync.json")
    val status: String get() {
        if (!enabled) return "Off · Choose a private file in Google Drive"
        val last = prefs.getLong("success", 0)
        val time = if (last == 0L) "Pending" else DateFormat.getDateTimeInstance().format(Date(last))
        return (if (prefs.getBoolean("failed", false)) "Retry needed" else "On") + " · Last sync: " + time
    }

    private fun read(uri: Uri): String = checkNotNull(resolver.openInputStream(uri)).bufferedReader().use {
        val buffer = CharArray(8192)
        val result = StringBuilder()
        while (true) {
            val count = it.read(buffer)
            if (count < 0) break
            require(result.length + count <= 16 * 1024 * 1024)
            result.append(buffer, 0, count)
        }
        result.toString()
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        mutex.withLock {
            scheduler.cancel(jobId)
            val old = prefs.getString("uri", null)
            prefs.edit().clear().commit()
            if (old != null) runCatching { resolver.releasePersistableUriPermission(Uri.parse(old), access) }
        }
    }

    suspend fun recover() = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(!enabled)
            AtomicFile(recovery).openRead().use { manager.restore(it) }
        }
    }

    suspend fun connect(uri: Uri, create: Boolean) = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(!enabled && uri.scheme == "content")
            resolver.takePersistableUriPermission(uri, access)
            try {
                check(resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission && it.isWritePermission })
                val job = JobInfo.Builder(jobId, ComponentName(app, SyncService::class.java))
                    .setPeriodic(60 * 60 * 1000L).setPersisted(true)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build()
                check(scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS)
                transfer(uri, create, null)
            } catch (e: Exception) {
                scheduler.cancel(jobId)
                prefs.edit().clear().commit()
                runCatching { resolver.releasePersistableUriPermission(uri, access) }
                throw e
            }
        }
    }

    suspend fun runOnce() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val uri = prefs.getString("uri", null) ?: return@withLock
            try {
                transfer(Uri.parse(uri), false, prefs.getString("id", null))
            } catch (e: Exception) {
                prefs.edit().putBoolean("failed", true).apply()
                throw e
            }
        }
    }

    private suspend fun transfer(uri: Uri, create: Boolean, expected: String?) {
        val original = read(uri)
        val remote = if (create) {
            require(original.isBlank())
            null
        } else JSONObject(original).also {
            require(it.getInt("syncVersion") == 1 && it.getString("syncId").isNotBlank())
            require(expected == null || expected == it.getString("syncId"))
        }
        val id = remote?.getString("syncId") ?: UUID.randomUUID().toString()
        val baseline = JSONObject(prefs.getString("revisions", "{}")!!)
        currentCoroutineContext().ensureActive()
        val data = manager.synchronize(remote, baseline).put("syncId", id).put("syncVersion", 1)
        val next = data.toString()
        require(next.length <= 16 * 1024 * 1024)
        if (next != original) {
            currentCoroutineContext().ensureActive()
            // Document providers offer no compare-and-swap. Recheck before truncating.
            check(read(uri) == original)
            checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(next.toByteArray()) }
            check(read(uri) == next)
        }
        check(prefs.edit().putString("uri", uri.toString()).putString("id", id)
            .putString("revisions", RecordMerge.revisions(data).toString())
            .putLong("success", System.currentTimeMillis()).putBoolean("failed", false).commit())
    }
}

@AndroidEntryPoint
class SyncService : JobService() {
    @Inject lateinit var sync: DriveSync
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = CoroutineScope(Dispatchers.Main).launch {
            try {
                sync.runOnce()
                jobFinished(params, false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                jobFinished(params, true)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return true
    }
}
