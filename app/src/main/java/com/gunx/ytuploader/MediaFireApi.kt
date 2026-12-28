package com.gunx.ytuploader

import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * MediaFire Core API (v1.1) untuk upload file dari HP dan ambil link unduhan langsung.
 * Upload butuh akun MediaFire (email + password). App ID default 42511.
 * Permintaan ditandatangani (signature) sesuai dokumentasi MediaFire.
 */
object MediaFireApi {

    private const val BASE = "https://www.mediafire.com"
    private const val API = "/api/1.1/"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    class ApiException(message: String) : IOException(message)

    private class Session(val token: String, val time: String, var secretKey: Long)

    /** Upload [file] ke akun MediaFire. Hasil: link halaman file MediaFire. */
    fun upload(
        email: String,
        password: String,
        appId: String,
        file: File,
        fileName: String,
        onProgress: (Long, Long) -> Unit
    ): String {
        val session = login(email.trim(), password, appId.trim().ifEmpty { "42511" })
        val size = file.length()
        if (size <= 0L) throw ApiException("File kosong")
        val hash = sha256Range(file, 0, size)

        val check = call(
            "upload/check.php",
            session,
            mapOf(
                "filename" to fileName,
                "size" to size.toString(),
                "hash" to hash,
                "resumable" to "yes"
            )
        )
        val ru = check.optJSONObject("resumable_upload")
        val unitSize = ru?.optString("unit_size")?.toLongOrNull() ?: 0L
        val number = ru?.optString("number_of_units")?.toIntOrNull() ?: 0

        if (unitSize > 0L && number > 0) {
            var uploadKey = ""
            for (i in 0 until number) {
                val offset = i * unitSize
                val len = min(unitSize, size - offset)
                if (len <= 0L) break
                val unitHash = sha256Range(file, offset, len)
                val part = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("file", "chunk", rangeBody(file, offset, len))
                    .build()
                val res = call(
                    "upload/resumable.php",
                    session,
                    emptyMap(),
                    body = part,
                    headers = mapOf(
                        "x-filesize" to size.toString(),
                        "x-filehash" to hash,
                        "x-unit-hash" to unitHash,
                        "x-unit-id" to i.toString(),
                        "x-unit-size" to len.toString()
                    )
                )
                val key = res.optJSONObject("doupload")?.optString("key").orEmpty()
                if (key.isNotEmpty()) uploadKey = key
                onProgress(offset + len, size)
            }
            if (uploadKey.isEmpty()) throw ApiException("MediaFire tidak memberi upload key")
            return poll(session, uploadKey, fileName)
        }

        // File kecil yang tidak perlu dipecah.
        val res = call(
            "upload/simple.php",
            session,
            emptyMap(),
            body = file.asRequestBody("application/octet-stream".toMediaType()),
            headers = mapOf(
                "X-Filesize" to size.toString(),
                "X-Filehash" to hash,
                "X-Filename" to fileName
            )
        )
        val key = res.optJSONObject("doupload")?.optString("key").orEmpty()
        if (key.isEmpty()) throw ApiException("MediaFire tidak memberi upload key")
        return poll(session, key, fileName)
    }

    private fun login(email: String, password: String, appId: String): Session {
        if (email.isEmpty() || password.isEmpty()) {
            throw ApiException("Email dan password MediaFire wajib diisi")
        }
        val sig = sha1Hex(email + password + appId)
        val form = FormBody.Builder()
            .add("application_id", appId)
            .add("email", email)
            .add("password", password)
            .add("token_version", "2")
            .add("response_format", "json")
            .add("signature", sig)
            .build()
        val req = Request.Builder()
            .url(BASE + API + "user/get_session_token.php")
            .header("User-Agent", UA)
            .post(form)
            .build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw ApiException("MediaFire login gagal (HTTP ${resp.code})")
            val root = try {
                JSONObject(text).getJSONObject("response")
            } catch (e: Exception) {
                throw ApiException("Respons login MediaFire tidak valid: ${text.take(160)}")
            }
            if (root.optString("result") != "Success") {
                throw ApiException("MediaFire login gagal: ${root.optString("message", "email/password salah")}")
            }
            val token = root.optString("session_token")
            val time = root.optString("time")
            var secret = root.optString("secret_key").toLongOrNull() ?: 0L
            if (token.isEmpty() || time.isEmpty() || secret == 0L) {
                throw ApiException("MediaFire tidak memberi session token")
            }
            // Jika respons login meminta regenerasi kunci, lakukan sekarang.
            if (root.optString("new_key") == "yes") {
                secret = (secret * 16807L) % 2147483647L
            }
            return Session(token, time, secret)
        }
    }

    private fun poll(session: Session, key: String, fileName: String): String {
        repeat(120) {
            val res = call("upload/poll_upload.php", session, mapOf("key" to key))
            val d = res.optJSONObject("doupload")
                ?: throw ApiException("Respons poll MediaFire tidak valid")
            val result = d.optString("result")
            if (result.isNotEmpty() && result != "0") {
                throw ApiException("MediaFire gagal upload: ${d.optString("description", result)}")
            }
            val fe = d.optString("fileerror")
            if (fe.isNotEmpty() && fe != "0") {
                throw ApiException("MediaFire gagal upload (fileerror $fe)")
            }
            if (d.optString("status") == "99") {
                val qk = d.optString("quickkey")
                if (qk.isEmpty()) throw ApiException("MediaFire tidak memberi quickkey")
                val name = d.optString("filename").ifEmpty { fileName }
                return "https://www.mediafire.com/file/$qk/${pyEncode(name).replace("+", "%20")}/file"
            }
            Thread.sleep(3000)
        }
        throw ApiException("MediaFire: upload belum selesai. Coba lagi.")
    }

    /** POST ke MediaFire API dengan parameter di query + signature. */
    private fun call(
        action: String,
        session: Session,
        params: Map<String, String>,
        body: RequestBody? = null,
        headers: Map<String, String> = emptyMap()
    ): JSONObject {
        val uri = API + action
        val all = HashMap(params)
        all["response_format"] = "json"
        all["session_token"] = session.token
        val query = all.keys.sorted().joinToString("&") { k ->
            pyEncode(k) + "=" + pyEncode(all.getValue(k))
        }
        val sig = md5Hex((session.secretKey % 256).toString() + session.time + uri + "?" + query)

        val hb = Headers.Builder()
        for ((k, v) in headers) hb.addUnsafeNonAscii(k, v)

        // Cocokkan perilaku SDK Python: untuk panggilan tanpa file, kirim parameter di body POST.
        // Untuk upload file, kirim parameter di query string (body = file).
        val isFileUpload = body != null
        val url: String
        val postBody: RequestBody
        if (isFileUpload) {
            url = BASE + uri + "?" + query + "&signature=" + sig
            postBody = body!!
        } else {
            url = BASE + uri
            postBody = (query + "&signature=" + sig).toRequestBody("application/x-www-form-urlencoded".toMediaType())
        }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .headers(hb.build())
            .post(postBody)
            .build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw ApiException("MediaFire HTTP ${resp.code}: ${text.take(160)}")
            }
            val root = try {
                JSONObject(text).getJSONObject("response")
            } catch (e: Exception) {
                throw ApiException("Respons MediaFire tidak valid: ${text.take(160)}")
            }
            if (root.optString("result") != "Success") {
                throw ApiException(
                    "MediaFire: ${root.optString("message", "permintaan gagal")} (${root.optString("error")})"
                )
            }
            if (root.optString("new_key") == "yes") {
                session.secretKey = (session.secretKey * 16807L) % 2147483647L
            }
            return root
        }
    }

    /**
     * Ubah link halaman MediaFire menjadi link unduhan langsung dengan membaca HTML halamannya.
     * Kalau bukan link MediaFire, atau link langsung tidak ditemukan, link asli dikembalikan.
     */
    fun resolveDownloadUrl(url: String): String {
        val host = try {
            URI(url).host.orEmpty().lowercase()
        } catch (e: Exception) {
            ""
        }
        if (host != "mediafire.com" && !host.endsWith(".mediafire.com")) return url
        if (host.startsWith("download")) return url
        return try {
            val req = Request.Builder().url(url).header("User-Agent", UA).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return url
                val html = resp.body?.string().orEmpty()
                val m = Regex("https://download[0-9]*\\.mediafire\\.com/[^\"'<>\\s\\\\]+").find(html)
                m?.value?.replace("&amp;", "&") ?: url
            }
        } catch (e: Exception) {
            url
        }
    }

    private fun rangeBody(file: File, offset: Long, length: Long): RequestBody =
        object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength(): Long = length

            override fun writeTo(sink: BufferedSink) {
                RandomAccessFile(file, "r").use { raf ->
                    raf.seek(offset)
                    val buf = ByteArray(256 * 1024)
                    var left = length
                    while (left > 0) {
                        val n = raf.read(buf, 0, min(buf.size.toLong(), left).toInt())
                        if (n == -1) break
                        sink.write(buf, 0, n)
                        left -= n
                    }
                }
            }
        }

    private fun sha256Range(file: File, offset: Long, length: Long): String {
        val md = MessageDigest.getInstance("SHA-256")
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(offset)
            val buf = ByteArray(256 * 1024)
            var left = length
            while (left > 0) {
                val n = raf.read(buf, 0, min(buf.size.toLong(), left).toInt())
                if (n == -1) break
                md.update(buf, 0, n)
                left -= n
            }
        }
        return hex(md.digest())
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun sha1Hex(s: String): String =
        hex(MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.US_ASCII)))

    private fun md5Hex(s: String): String =
        hex(MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.US_ASCII)))

    /** Encode seperti urlencode Python (spasi jadi +, bintang jadi %2A, tilde tetap ~). */
    private fun pyEncode(s: String): String =
        URLEncoder.encode(s, "UTF-8").replace("*", "%2A").replace("%7E", "~")
}
