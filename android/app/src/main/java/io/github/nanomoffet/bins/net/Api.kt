package io.github.nanomoffet.bins.net

import io.github.nanomoffet.bins.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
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

@Serializable data class SnapshotDto(val baseUrl: String, val bins: List<BinDto>)
@Serializable data class BinDto(
    val code: String, val number: Int, val name: String, val location: String, val notes: String,
    val items: List<ItemDto>, val photos: List<PhotoDto>,
)
@Serializable data class ItemDto(val uid: String, val name: String, val qty: Int)
@Serializable data class PhotoDto(val uid: String, val path: String)
/** status: applied | duplicate | rejected. All three are final for that op. */
@Serializable data class OpResult(val id: String = "", val status: String, val error: String? = null)
@Serializable private data class OpsResponse(val results: List<OpResult>)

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
            // Only send credentials to our own server.
            if (s.user.isNotEmpty() && req.url.toString().startsWith(s.base)) {
                chain.proceed(req.newBuilder().header("Authorization", Credentials.basic(s.user, s.password)).build())
            } else chain.proceed(req)
        }
        .build()

    private fun url(path: String): String {
        val base = settings.server.value.base
        if (!base.startsWith("http://") && !base.startsWith("https://")) throw IOException("Set the server address in Settings")
        return base + path
    }

    private suspend fun call(request: Request): String = withContext(Dispatchers.IO) {
        val res = try {
            client.newCall(request).execute()
        } catch (e: java.net.UnknownHostException) {
            throw IOException("Can't find ${request.url.host}. Check the server address in Settings")
        } catch (e: java.net.SocketTimeoutException) {
            throw IOException("Can't reach the server at ${settings.server.value.base} (timed out)")
        } catch (e: java.net.ConnectException) {
            throw IOException("Can't reach the server at ${settings.server.value.base}")
        }
        res.use { res ->
            when {
                res.code == 401 -> throw IOException("Wrong username or password")
                !res.isSuccessful -> throw IOException("Server error ${res.code}")
                else -> res.body?.string() ?: throw IOException("Empty response")
            }
        }
    }

    suspend fun snapshot(): SnapshotDto =
        json.decodeFromString(call(Request.Builder().url(url("/api/snapshot")).build()))

    suspend fun pushOps(ops: List<JsonObject>): List<OpResult> {
        val body = buildJsonObject { put("ops", JsonArray(ops)) }.toString()
            .toRequestBody("application/json".toMediaType())
        return json.decodeFromString<OpsResponse>(call(Request.Builder().url(url("/api/ops")).post(body).build())).results
    }

    suspend fun uploadPhoto(opId: String, code: String, uid: String, file: File): OpResult {
        val body: RequestBody = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("opId", opId)
            .addFormDataPart("code", code)
            .addFormDataPart("uid", uid)
            .addFormDataPart("photo", "$uid.jpg", file.asRequestBody("image/jpeg".toMediaType()))
            .build()
        return json.decodeFromString(call(Request.Builder().url(url("/api/photos")).post(body).build()))
    }

    fun photoUrl(path: String) = settings.server.value.base + path
}
