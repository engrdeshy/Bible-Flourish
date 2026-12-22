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
import android.os.Build
import android.util.AtomicFile
import androidx.annotation.RequiresApi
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
    val enabled get() = prefs.contains("account") || prefs.contains("wrapped")
    val legacy get() = prefs.contains("uri") && !prefs.contains("wrapped")
    val recovery get() = File(app.noBackupFilesDir, "before-sync.json")
    val status: String get() {
        if (legacy) return "Old file sync paused · Set up encrypted sync"
        if (!enabled) return "Off · Connect your Google account"
        val last = prefs.getLong("success", 0)
        val time = if (last == 0L) "Pending" else DateFormat.getDateTimeInstance().format(Date(last))
        val label = prefs.getString("account", "Encrypted file")
        return (if (prefs.getBoolean("failed", false)) "Retry needed" else "On") + " · $label\nLast sync: $time"
    }

    private fun read(uri: Uri): String = checkNotNull(resolver.openInputStream(uri)).bufferedReader().use {
        val buffer = CharArray(8192)
        val result = StringBuilder()
        while (true) {
            val count = it.read(buffer)
            if (count < 0) break
            require(result.length + count <= 32 * 1024 * 1024)
            result.append(buffer, 0, count)
        }
        result.toString()
    }

    private fun clear() {
        scheduler.cancel(jobId)
        val old = prefs.getString("uri", null)
        prefs.edit().clear().commit()
        if (old != null) runCatching { resolver.releasePersistableUriPermission(Uri.parse(old), access) }
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) { mutex.withLock { clear() } }

    @RequiresApi(23)
    suspend fun recover() = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(!enabled)
            val snapshot = AtomicFile(recovery).readFully().toString(Charsets.UTF_8)
            val plain = if (snapshot.trimStart().startsWith("{")) snapshot.toByteArray()
                else BackupCipher.open(snapshot, BackupCipher.deviceKey(), "recovery")
            manager.restore(plain.inputStream())
        }
    }

    @RequiresApi(23)
    private suspend fun connect(operation: suspend () -> Unit) = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(!enabled)
            if (legacy) clear()
            try {
                val job = JobInfo.Builder(jobId, ComponentName(app, SyncService::class.java))
                    .setPeriodic(60 * 60 * 1000L).setPersisted(true)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build()
                check(scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS)
                operation()
            } catch (e: Exception) {
                clear()
                throw e
            }
        }
    }

    @RequiresApi(23)
    suspend fun account(email: String, token: String) = connect {
        transfer(email, token, true)
    }

    @RequiresApi(23)
    suspend fun document(uri: Uri, create: Boolean, password: CharArray) = connect {
        require(uri.scheme == "content")
        resolver.takePersistableUriPermission(uri, access)
        check(prefs.edit().putString("uri", uri.toString()).commit())
        check(resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission && it.isWritePermission })
        val salt = if (create) BackupCipher.randomBytes(16) else BackupCipher.saltOf(read(uri))
        val secret = BackupCipher.derive(password, salt).encoded
        try {
            val wrapped = BackupCipher.seal(secret, BackupCipher.deviceKey(), "file-key")
            documentTransfer(uri, create, salt, wrapped)
        } finally {
            secret.fill(0)
        }
    }

    suspend fun runOnce() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!enabled || Build.VERSION.SDK_INT < 23) {
                scheduler.cancel(jobId)
                return@withLock
            }
            try {
                val email = prefs.getString("account", null)
                if (email != null) transfer(email, GoogleAccess.token(app, email), false)
                else documentTransfer(Uri.parse(prefs.getString("uri", null)!!), false,
                    BackupCipher.decode(prefs.getString("salt", null)!!), prefs.getString("wrapped", null)!!)
            } catch (e: Exception) {
                prefs.edit().putBoolean("failed", true).apply()
                throw e
            }
        }
    }

    @RequiresApi(23)
    private suspend fun merge(original: String?): JSONObject {
        val remote = original?.let { JSONObject(it) }
        val expected = prefs.getString("id", null)
        if (remote != null) {
            require(remote.getInt("syncVersion") == 1 && remote.getString("syncId").isNotBlank())
            require(expected == null || expected == remote.getString("syncId"))
        } else check(expected == null)
        val id = remote?.getString("syncId") ?: UUID.randomUUID().toString()
        val baseline = JSONObject(prefs.getString("revisions", "{}")!!)
        currentCoroutineContext().ensureActive()
        val device = BackupCipher.deviceKey()
        return manager.synchronize(remote, baseline) {
            BackupCipher.seal(it, device, "recovery").toByteArray()
        }.put("syncId", id).put("syncVersion", 1)
    }

    private fun success(data: JSONObject) = prefs.edit().putString("id", data.getString("syncId"))
        .putString("revisions", RecordMerge.revisions(data).toString())
        .putLong("success", System.currentTimeMillis()).putBoolean("failed", false)

    @RequiresApi(23)
    private suspend fun transfer(email: String, token: String, initial: Boolean) {
        lateinit var data: JSONObject
        AccountDrive(token).exchange(initial) { original ->
            data = merge(original)
            data.toString()
        }
        check(success(data).putString("account", email).commit())
    }

    @RequiresApi(23)
    private suspend fun documentTransfer(uri: Uri, create: Boolean, salt: ByteArray, wrapped: String) {
        val key = BackupCipher.aes(BackupCipher.open(wrapped, BackupCipher.deviceKey(), "file-key"))
        val original = read(uri)
        val purpose = "backup:" + BackupCipher.encode(salt)
        val plain = if (create) {
            require(original.isBlank())
            null
        } else BackupCipher.open(original, key, purpose).toString(Charsets.UTF_8)
        val data = merge(plain)
        val next = data.toString()
        if (next != plain) {
            val encrypted = BackupCipher.seal(next.toByteArray(), key, purpose)
            require(encrypted.length <= 32 * 1024 * 1024)
            currentCoroutineContext().ensureActive()
            check(read(uri) == original)
            checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(encrypted.toByteArray()) }
            check(read(uri) == encrypted)
        }
        check(success(data).putString("salt", BackupCipher.encode(salt)).putString("wrapped", wrapped).commit())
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
