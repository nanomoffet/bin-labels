package io.github.nanomoffet.bins.net

import io.github.nanomoffet.bins.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

@Serializable data class SnapshotDto(val baseUrl: String, val bins: List<BinDto>, val features: FeaturesDto = FeaturesDto())
@Serializable data class FeaturesDto(val suggestItems: Boolean = false)
@Serializable data class BinDto(
    val code: String, val number: Int, val name: String, val location: String, val notes: String,
    val items: List<ItemDto>, val photos: List<PhotoDto>, val tags: List<String> = emptyList(),
)
@Serializable data class ItemDto(val uid: String, val name: String, val qty: Int)
@Serializable data class PhotoDto(val uid: String, val path: String)
/** status: applied | duplicate | rejected. All three are final for that op. */
@Serializable data class OpResult(val id: String = "", val status: String, val error: String? = null)
@Serializable private data class OpsResponse(val results: List<OpResult>)
@Serializable data class Suggestion(val name: String, val qty: Int)
@Serializable private data class SuggestResponse(val items: List<Suggestion>)
@Serializable data class HistoryEvent(val at: String, val actor: String, val summary: String)
@Serializable private data class HistoryResponse(val events: List<HistoryEvent>)

/** Talks to the bin-labels server's /api. Any IOException means "try again later". */
class Api(private val settings: Settings) {
    private val json = Json { ignoreUnknownKeys = true }

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val s = settings.server.value
            val req = chain.request()
            // Only send credentials and our name to our own server.
            if (req.url.toString().startsWith(s.base)) {
                val b = req.newBuilder().header("X-Client-Name", settings.clientName.value.replace('\u2019', '\'').filter { it.code in 32..126 })
                if (s.user.isNotEmpty()) b.header("Authorization", Credentials.basic(s.user, s.password, Charsets.UTF_8))
                chain.proceed(b.build())
            } else chain.proceed(req)
        }
        .build()

    /** Listing items from a photo takes Claude a while; allow for it. */
    private val slowClient = client.newBuilder().readTimeout(3, TimeUnit.MINUTES).build()

    private fun url(path: String): String {
        val base = settings.server.value.base
        if (!base.startsWith("http://") && !base.startsWith("https://")) throw IOException("Set the server address in Settings")
        return base + path
    }

    private suspend fun call(request: Request, http: OkHttpClient = client): String = withContext(Dispatchers.IO) {
        val res = try {
            http.newCall(request).execute()
        } catch (e: java.net.UnknownHostException) {
            throw IOException("Can't find ${request.url.host}. Check the server address in Settings")
        } catch (e: java.net.SocketTimeoutException) {
            throw IOException("Can't reach the server at ${settings.server.value.base} (timed out)")
        } catch (e: java.net.ConnectException) {
            throw IOException("Can't reach the server at ${settings.server.value.base}")
        }
        res.use { res ->
            val body = res.body?.string()
            when {
                res.code == 401 -> throw IOException("Wrong username or password")
                !res.isSuccessful -> throw IOException(serverMessage(body) ?: "Server error ${res.code}")
                else -> body ?: throw IOException("Empty response")
            }
        }
    }

    /** The {"error": "..."} message the server sends with API errors, if there is one. */
    private fun serverMessage(body: String?): String? = runCatching {
        json.parseToJsonElement(body!!).jsonObject["error"]?.jsonPrimitive?.content
    }.getOrNull()

    suspend fun snapshot(): SnapshotDto =
        json.decodeFromString(call(Request.Builder().url(url("/api/snapshot")).build()))

    suspend fun pushOps(ops: List<JsonObject>): List<OpResult> {
        val body = buildJsonObject { put("ops", JsonArray(ops)) }.toString()
            .toRequestBody("application/json".toMediaType())
        return json.decodeFromString<OpsResponse>(call(Request.Builder().url(url("/api/ops")).post(body).build())).results
    }

    suspend fun uploadPhoto(opId: String, code: String, uid: String, at: Long?, file: File): OpResult {
        val body: RequestBody = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("opId", opId)
            .addFormDataPart("code", code)
            .addFormDataPart("uid", uid)
            .apply { if (at != null) addFormDataPart("at", at.toString()) }
            .addFormDataPart("photo", "$uid.jpg", file.asRequestBody("image/jpeg".toMediaType()))
            .build()
        return json.decodeFromString(call(Request.Builder().url(url("/api/photos")).post(body).build()))
    }

    /** Asks the server to list the items in a photo: one it already has (photoUid) or a local file. */
    suspend fun suggestItems(code: String, photoUid: String?, file: File?): List<Suggestion> {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("code", code).apply {
            if (file != null) addFormDataPart("photo", file.name, file.asRequestBody("image/jpeg".toMediaType()))
            else addFormDataPart("photoUid", photoUid!!)
        }.build()
        return json.decodeFromString<SuggestResponse>(
            call(Request.Builder().url(url("/api/suggest-items")).post(body).build(), slowClient)
        ).items
    }

    suspend fun history(code: String): List<HistoryEvent> =
        json.decodeFromString<HistoryResponse>(call(Request.Builder().url(url("/api/bins/$code/history")).build())).events

    fun photoUrl(path: String) = settings.server.value.base + path
}
