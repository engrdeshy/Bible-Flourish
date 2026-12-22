package me.xizzhu.android.joshua.backup

import android.accounts.Account
import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

internal object GoogleAccess {
    fun request(email: String) = AuthorizationRequest.builder()
        .setAccount(Account(email, "com.google"))
        .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.appdata")))
        .build()

    fun token(context: Context, email: String): String {
        val auth = Tasks.await(Identity.getAuthorizationClient(context).authorize(request(email)),
            45, TimeUnit.SECONDS)
        check(!auth.hasResolution())
        return checkNotNull(auth.accessToken)
    }
}

// Drive manages the recovery key in a separate app-private object. This lets a
// new authorized installation decrypt the backup without a device-specific PIN.
internal class AccountDrive(private val token: String) {
    private val keyName = "flourish-key-v1"
    private val dataName = "flourish-sync-v1"
    private val api = "https://www.googleapis.com"
    private data class Response(val text: String, val etag: String?)

    private fun call(path: String, method: String = "GET", body: String? = null,
                     type: String = "application/octet-stream", etag: String? = null): Response {
        val connection = URL(api + path).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 20000
            connection.readTimeout = 45000
            connection.requestMethod = method
            connection.setRequestProperty("Authorization", "Bearer $token")
            if (etag != null) connection.setRequestProperty("If-Match", etag)
            if (body != null) {
                val bytes = body.toByteArray()
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", type)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            check(connection.responseCode in 200..299) { "Drive HTTP " + connection.responseCode }
            val value = connection.inputStream.bufferedReader().use { reader ->
                val out = StringBuilder()
                val buffer = CharArray(8192)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    require(out.length + count <= 32 * 1024 * 1024)
                    out.append(buffer, 0, count)
                }
                out.toString()
            }
            return Response(value, connection.getHeaderField("ETag"))
        } finally {
            connection.disconnect()
        }
    }

    private fun find(name: String): String? {
        val query = URLEncoder.encode("name = '$name' and trashed = false", "UTF-8")
        val response = JSONObject(call("/drive/v3/files?spaces=appDataFolder&q=$query&fields=nextPageToken,files(id)").text)
        val files = response.getJSONArray("files")
        check(!response.has("nextPageToken") && files.length() <= 1)
        return files.optJSONObject(0)?.getString("id")
    }

    private fun create(name: String, value: String): String {
        val boundary = UUID.randomUUID().toString()
        val metadata = JSONObject().put("name", name).put("parents", JSONArray().put("appDataFolder"))
        val body = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metadata\r\n" +
            "--$boundary\r\nContent-Type: application/octet-stream\r\n\r\n$value\r\n--$boundary--\r\n"
        val id = JSONObject(call("/upload/drive/v3/files?uploadType=multipart&fields=id",
            "POST", body, "multipart/related; boundary=$boundary").text).getString("id")
        check(find(name) == id)
        return id
    }

    private fun read(id: String) = call("/drive/v3/files/$id?alt=media")

    suspend fun exchange(allowCreate: Boolean, merge: suspend (String?) -> String) {
        val id = find(dataName)
        check(id != null || allowCreate)
        val keyId = find(keyName) ?: run {
            check(id == null)
            create(keyName, BackupCipher.encode(BackupCipher.randomBytes(32)))
        }
        val key = BackupCipher.aes(BackupCipher.decode(read(keyId).text))
        val old = id?.let { read(it) }
        val plain = old?.let { BackupCipher.open(it.text, key, "drive").toString(Charsets.UTF_8) }
        val next = merge(plain)
        if (next == plain) return
        val encrypted = BackupCipher.seal(next.toByteArray(), key, "drive")
        require(encrypted.length <= 32 * 1024 * 1024)
        val target = if (id == null) {
            check(find(dataName) == null)
            create(dataName, encrypted)
        } else {
            check(read(id).text == old?.text)
            call("/upload/drive/v3/files/$id?uploadType=media", "PATCH", encrypted, etag = old?.etag)
            id
        }
        check(read(target).text == encrypted)
    }
}
