package io.github.nanomoffet.bins.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import io.github.nanomoffet.bins.net.Api
import io.github.nanomoffet.bins.net.OpResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.UUID

data class SyncStatus(
    val running: Boolean = false,
    val error: String? = null,
    val lastSuccess: Long? = null,
    /** Changes the server refused during the last sync (e.g. bin deleted elsewhere). */
    val lastRejected: Int = 0,
)

/**
 * Offline-first data access. Every edit is applied to the local database right
 * away and recorded as an operation in the outbox (same transaction). sync()
 * sends the outbox in order, then replaces the local copy with the server's
 * snapshot, but only once the outbox is empty, so unsent edits never vanish.
 */
class Repository(
    private val context: Context,
    private val db: AppDatabase,
    private val api: Api,
    private val settings: Settings,
    private val requestBackgroundSync: () -> Unit,
) {
    private val dao = db.dao()
    private val photoDir = File(context.filesDir, "photos").apply { mkdirs() }
    private val syncLock = Mutex()

    private val _sync = MutableStateFlow(SyncStatus())
    val syncStatus: StateFlow<SyncStatus> = _sync.asStateFlow()
    val pendingCount: Flow<Int> = dao.pendingCount()

    // ---- Reads ----

    fun bins(query: String): Flow<List<BinWithItems>> {
        val q = query.trim()
        return if (q.isEmpty()) dao.binsWithItems()
        else dao.search("%" + q.replace(Regex("""[\\%_]""")) { "\\" + it.value } + "%")
    }

    fun bin(code: String) = dao.bin(code)
    fun items(code: String) = dao.items(code)
    fun photos(code: String) = dao.photos(code)
    fun photoModel(p: PhotoEntity): Any? =
        p.localPath?.let(::File)?.takeIf { it.exists() } ?: p.remotePath?.let(api::photoUrl)

    // ---- Writes (local first, then queued for the server) ----

    private suspend fun enqueue(type: String, payload: JsonObject, filePath: String? = null) {
        dao.insertOp(OpEntity(opId = UUID.randomUUID().toString(), type = type, payload = payload.toString(), filePath = filePath))
    }

    private suspend fun edit(block: suspend () -> Unit) {
        db.withTransaction { block() }
        requestBackgroundSync()
    }

    suspend fun createBin(name: String, location: String): String {
        var code: String
        do code = newCode() while (dao.getBin(code) != null)
        edit {
            dao.upsertBin(BinEntity(code, null, name.trim(), location.trim(), ""))
            enqueue("bin.create", buildJsonObject {
                put("code", code); put("name", name.trim()); put("location", location.trim())
            })
        }
        return code
    }

    suspend fun updateBin(code: String, name: String, location: String, notes: String) = edit {
        val bin = dao.getBin(code) ?: return@edit
        dao.upsertBin(bin.copy(name = name.trim().ifEmpty { bin.name }, location = location.trim(), notes = notes.trim()))
        enqueue("bin.update", buildJsonObject {
            put("code", code); put("name", name.trim()); put("location", location.trim()); put("notes", notes.trim())
        })
    }

    suspend fun deleteBin(code: String) = edit {
        dao.photosOf(code).forEach { it.localPath?.let { p -> File(p).delete() } }
        dao.deletePhotosOf(code); dao.deleteItemsOf(code); dao.deleteBinRow(code)
        enqueue("bin.delete", buildJsonObject { put("code", code) })
    }

    suspend fun addItem(code: String, name: String, qty: Int) = edit {
        val uid = UUID.randomUUID().toString()
        val q = qty.coerceIn(1, 9999)
        dao.upsertItem(ItemEntity(uid, code, name.trim(), q, System.currentTimeMillis()))
        enqueue("item.add", buildJsonObject {
            put("code", code); put("uid", uid); put("name", name.trim()); put("qty", q)
        })
    }

    suspend fun changeQty(uid: String, delta: Int) = edit {
        dao.changeQty(uid, delta)
        enqueue("item.qty", buildJsonObject { put("uid", uid); put("delta", delta) })
    }

    suspend fun deleteItem(uid: String) = edit {
        dao.deleteItem(uid)
        enqueue("item.delete", buildJsonObject { put("uid", uid) })
    }

    /** Copies the picked/taken image into app storage (resized, upright) and queues the upload. */
    suspend fun addPhoto(code: String, uri: Uri) {
        val uid = UUID.randomUUID().toString()
        val file = File(photoDir, "$uid.jpg")
        withContext(Dispatchers.IO) { importImage(context, uri, file) }
        edit {
            dao.upsertPhoto(PhotoEntity(uid, code, null, file.path, System.currentTimeMillis()))
            enqueue("photo.upload", buildJsonObject { put("code", code); put("uid", uid) }, file.path)
        }
    }

    suspend fun deletePhoto(uid: String) = edit {
        dao.deletePhoto(uid)
        enqueue("photo.delete", buildJsonObject { put("uid", uid) })
    }

    // ---- Sync ----

    /** Push queued edits, then pull the server's state. Safe to call any time. */
    suspend fun sync(): Boolean = syncLock.withLock {
        _sync.update { it.copy(running = true) }
        try {
            var rejected = 0
            // Loop: if edits arrive while we sync, push those too before pulling.
            repeat(5) {
                rejected += push()
                if (pull()) {
                    _sync.value = SyncStatus(lastSuccess = System.currentTimeMillis(), lastRejected = rejected)
                    return@withLock true
                }
            }
            _sync.update { it.copy(running = false) }
            requestBackgroundSync()
            true
        } catch (e: IOException) {
            _sync.update { it.copy(running = false, error = e.message ?: "Can't reach the server") }
            false
        } catch (e: kotlinx.serialization.SerializationException) {
            _sync.update { it.copy(running = false, error = "Unexpected server response. Is the address right?") }
            false
        }
    }

    /** Sends the whole outbox in order. Returns the number of rejected ops. */
    private suspend fun push(): Int {
        var rejected = 0
        while (true) {
            val batch = dao.nextOps(100)
            if (batch.isEmpty()) return rejected
            val first = batch.first()
            if (first.type == "photo.upload") {
                val p = Json.parseToJsonElement(first.payload).jsonObject
                val file = first.filePath?.let(::File)
                val result = if (file == null || !file.exists()) OpResult(first.opId, "rejected", "photo file missing")
                else api.uploadPhoto(first.opId, p.str("code"), p.str("uid"), file)
                if (result.status == "rejected") rejected++
                dao.deleteOps(listOf(first.seq))
            } else {
                val run = batch.takeWhile { it.type != "photo.upload" }
                val results = api.pushOps(run.map { op ->
                    JsonObject(Json.parseToJsonElement(op.payload).jsonObject +
                        mapOf("id" to JsonPrimitive(op.opId), "type" to JsonPrimitive(op.type)))
                })
                rejected += results.count { it.status == "rejected" }
                // Every returned result is final (applied, duplicate or rejected).
                dao.deleteOps(run.take(results.size).map { it.seq })
                if (results.isEmpty()) throw IOException("Server returned no results")
            }
        }
    }

    /** Replaces local data with the server's. Returns false if new local edits are waiting. */
    private suspend fun pull(): Boolean {
        val snap = api.snapshot()
        settings.setLabelBase(snap.baseUrl.trimEnd('/'))
        val applied = db.withTransaction {
            if (dao.opCount() > 0) return@withTransaction false
            val localPaths = dao.allPhotos().associate { it.uid to it.localPath }
            dao.clearItems(); dao.clearPhotos(); dao.clearBins()
            dao.insertBins(snap.bins.map { BinEntity(it.code, it.number, it.name, it.location, it.notes) })
            dao.insertItems(snap.bins.flatMap { b ->
                b.items.mapIndexed { i, it -> ItemEntity(it.uid, b.code, it.name, it.qty, i.toLong()) }
            })
            dao.insertPhotos(snap.bins.flatMap { b ->
                b.photos.mapIndexed { i, it -> PhotoEntity(it.uid, b.code, it.path, localPaths[it.uid], i.toLong()) }
            })
            true
        }
        if (applied) {
            cleanupFiles()
            prefetchPhotos(snap.bins.flatMap { b -> b.photos.map { api.photoUrl(it.path) } })
        }
        return applied
    }

    /** Delete local image files nothing refers to any more. */
    private suspend fun cleanupFiles() {
        val keep = (dao.allPhotos().mapNotNull { it.localPath } + dao.opFiles()).toSet()
        photoDir.listFiles()?.filter { it.path !in keep }?.forEach { it.delete() }
    }

    /** Download photos into Coil's disk cache so they're viewable offline. */
    private fun prefetchPhotos(urls: List<String>) {
        val loader = context.imageLoader
        urls.forEach { url ->
            loader.enqueue(ImageRequest.Builder(context).data(url).memoryCachePolicy(CachePolicy.DISABLED).build())
        }
    }

    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content

    companion object {
        // Same alphabet as the server: no 0/o, 1/l/i.
        private const val ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"
        private val random = SecureRandom()
        fun newCode(len: Int = 6) = buildString { repeat(len) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }

        private val CODE_IN_URL = Regex("""/b/([a-z0-9]{4,16})(?:[/?#]|$)""", RegexOption.IGNORE_CASE)
        /** Extracts a bin code from a scanned label URL, or null if it isn't one. */
        fun codeFromUrl(url: String?): String? = url?.let { CODE_IN_URL.find(it)?.groupValues?.get(1)?.lowercase() }
    }
}
