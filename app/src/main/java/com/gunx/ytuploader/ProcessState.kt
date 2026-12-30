package com.gunx.ytuploader

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class ProcessStep(
    val key: String,
    val label: String,
    val state: String = PENDING,
    val detail: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key)
        put("label", label)
        put("state", state)
        put("detail", detail)
    }

    companion object {
        const val PENDING = "pending"
        const val RUNNING = "running"
        const val DONE = "done"
        const val FAILED = "failed"
        const val SKIPPED = "skipped"

        const val KEY_DOWNLOAD_FILE = "download_file"
        const val KEY_UPLOAD_MEDIAFIRE = "upload_mediafire"
        const val KEY_SHORTLINK = "shortlink"
        const val KEY_DOWNLOAD_VIDEO = "download_video"
        const val KEY_UPLOAD_VIDEO = "upload_video"
        const val KEY_THUMBNAIL = "thumbnail"

        fun fromJson(o: JSONObject): ProcessStep = ProcessStep(
            key = o.optString("key"),
            label = o.optString("label"),
            state = o.optString("state").ifBlank { PENDING },
            detail = o.optString("detail")
        )

        /** Langkah standar proses upload addon. */
        fun initialSteps(hasPackage: Boolean, isDirectDownload: Boolean = false): List<ProcessStep> {
            val skippedPkg = if (isDirectDownload) "Tidak perlu (unduh video langsung)" else "Tanpa file paket"
            return listOf(
                ProcessStep(
                    KEY_DOWNLOAD_FILE, "Unduh file",
                    if (hasPackage) PENDING else SKIPPED,
                    if (hasPackage) "" else skippedPkg
                ),
                ProcessStep(
                    KEY_UPLOAD_MEDIAFIRE, "Upload ke MediaFire",
                    if (hasPackage) PENDING else SKIPPED,
                    if (hasPackage) "" else skippedPkg
                ),
                ProcessStep(
                    KEY_SHORTLINK, "Buat shortlink",
                    if (hasPackage) PENDING else SKIPPED,
                    if (hasPackage) "" else skippedPkg
                ),
                ProcessStep(KEY_DOWNLOAD_VIDEO, "Unduh video", PENDING, ""),
                ProcessStep(KEY_UPLOAD_VIDEO, "Upload video", PENDING, ""),
                ProcessStep(KEY_THUMBNAIL, "Pasang thumbnail", PENDING, "")
            )
        }

        fun labelFor(key: String): String = when (key) {
            KEY_DOWNLOAD_FILE -> "Unduh file"
            KEY_UPLOAD_MEDIAFIRE -> "Upload ke MediaFire"
            KEY_SHORTLINK -> "Buat shortlink"
            KEY_DOWNLOAD_VIDEO -> "Unduh video"
            KEY_UPLOAD_VIDEO -> "Upload video"
            KEY_THUMBNAIL -> "Pasang thumbnail"
            else -> key
        }
    }
}

data class ProcessInfo(
    val id: String,
    val title: String,
    val status: String = STATUS_PREPARING,
    val steps: List<ProcessStep> = emptyList(),
    val error: String = "",
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("status", status)
        val arr = JSONArray()
        for (s in steps) arr.put(s.toJson())
        put("steps", arr)
        put("error", error)
        put("updatedAt", updatedAt)
    }

    fun currentStep(): ProcessStep? =
        steps.firstOrNull { it.state == ProcessStep.RUNNING }
            ?: steps.firstOrNull { it.state == ProcessStep.FAILED }
            ?: steps.firstOrNull { it.state == ProcessStep.PENDING }

    fun statusText(): String = when (status) {
        STATUS_PREPARING -> {
            val step = currentStep()
            if (step != null && step.detail.isNotBlank()) "Sedang proses: ${step.label} • ${step.detail}"
            else if (step != null) "Sedang proses: ${step.label}"
            else "Sedang diproses"
        }
        STATUS_QUEUED -> "Menunggu antrian upload"
        STATUS_UPLOADING -> {
            val step = currentStep()
            if (step != null && step.detail.isNotBlank()) "Sedang upload: ${step.detail}"
            else "Sedang upload video"
        }
        STATUS_DONE -> "Selesai"
        STATUS_FAILED -> if (error.isNotBlank()) "Gagal: $error" else "Gagal"
        else -> status
    }

    companion object {
        const val STATUS_PREPARING = "preparing"
        const val STATUS_QUEUED = "queued"
        const val STATUS_UPLOADING = "uploading"
        const val STATUS_DONE = "done"
        const val STATUS_FAILED = "failed"

        fun fromJson(o: JSONObject): ProcessInfo {
            val steps = mutableListOf<ProcessStep>()
            val arr = o.optJSONArray("steps") ?: JSONArray()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { steps.add(ProcessStep.fromJson(it)) }
            }
            return ProcessInfo(
                id = o.optString("id"),
                title = o.optString("title"),
                status = o.optString("status").ifBlank { STATUS_PREPARING },
                steps = steps,
                error = o.optString("error"),
                updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
            )
        }
    }
}

/** Menyimpan status langkah proses upload supaya bisa dibaca menu Status kapan saja. */
object ProcessStore {
    private const val PREF = "process_state"
    private const val KEY = "process_list"
    private const val MAX_ITEMS = 100

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun load(ctx: Context): MutableList<ProcessInfo> {
        val raw = prefs(ctx).getString(KEY, "[]").orEmpty()
        val list = mutableListOf<ProcessInfo>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { list.add(ProcessInfo.fromJson(it)) }
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun save(ctx: Context, list: List<ProcessInfo>) {
        val arr = JSONArray()
        val trimmed = list.sortedByDescending { it.updatedAt }.take(MAX_ITEMS)
        for (p in trimmed) arr.put(p.toJson())
        prefs(ctx).edit().putString(KEY, arr.toString()).apply()
    }

    fun get(ctx: Context, id: String): ProcessInfo? = load(ctx).firstOrNull { it.id == id }

    fun upsert(ctx: Context, info: ProcessInfo) {
        val list = load(ctx)
        val idx = list.indexOfFirst { it.id == info.id }
        if (idx >= 0) list[idx] = info else list.add(0, info)
        save(ctx, list)
    }

    fun update(
        ctx: Context,
        id: String,
        title: String? = null,
        status: String? = null,
        error: String? = null,
        stepKey: String? = null,
        stepState: String? = null,
        stepDetail: String? = null,
        steps: List<ProcessStep>? = null
    ) {
        val list = load(ctx)
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return
        val old = list[idx]
        val newSteps = when {
            steps != null -> steps
            stepKey != null -> old.steps.map { s ->
                if (s.key == stepKey) {
                    s.copy(
                        state = stepState ?: s.state,
                        detail = stepDetail ?: s.detail
                    )
                } else s
            }
            else -> old.steps
        }
        val updated = old.copy(
            title = title?.let { it.ifBlank { old.title } } ?: old.title,
            status = status ?: old.status,
            steps = newSteps,
            error = error ?: old.error,
            updatedAt = System.currentTimeMillis()
        )
        list[idx] = updated
        save(ctx, list)
    }

    /** Tandai langkah yang sedang berjalan sebagai gagal. */
    fun failRunningStep(ctx: Context, id: String, message: String) {
        val info = get(ctx, id) ?: return
        val running = info.currentStep()
        val key = running?.key
        if (key != null) {
            update(
                ctx, id,
                status = ProcessInfo.STATUS_FAILED,
                error = message,
                stepKey = key,
                stepState = ProcessStep.FAILED,
                stepDetail = message
            )
        } else {
            update(ctx, id, status = ProcessInfo.STATUS_FAILED, error = message)
        }
    }

    /** Pastikan item antrian punya status proses (untuk antrian lama). */
    fun ensureForQueueItem(ctx: Context, item: QueueItem) {
        if (get(ctx, item.id) != null) return
        val steps = ProcessStep.initialSteps(hasPackage = false).map { s ->
            when (s.key) {
                ProcessStep.KEY_DOWNLOAD_FILE,
                ProcessStep.KEY_UPLOAD_MEDIAFIRE,
                ProcessStep.KEY_SHORTLINK -> s.copy(
                    state = if (item.addonLink.isBlank() && s.key != ProcessStep.KEY_SHORTLINK) ProcessStep.SKIPPED else ProcessStep.DONE,
                    detail = ""
                )
                ProcessStep.KEY_DOWNLOAD_VIDEO -> s.copy(state = ProcessStep.DONE)
                ProcessStep.KEY_THUMBNAIL -> s.copy(
                    state = if (item.thumbPath.isNullOrBlank()) ProcessStep.SKIPPED else ProcessStep.PENDING,
                    detail = if (item.thumbPath.isNullOrBlank()) "Tidak ada thumbnail" else ""
                )
                else -> s
            }
        }
        upsert(
            ctx,
            ProcessInfo(
                id = item.id,
                title = item.title,
                status = ProcessInfo.STATUS_QUEUED,
                steps = steps
            )
        )
    }

    fun remove(ctx: Context, id: String) {
        save(ctx, load(ctx).filter { it.id != id })
    }
}
