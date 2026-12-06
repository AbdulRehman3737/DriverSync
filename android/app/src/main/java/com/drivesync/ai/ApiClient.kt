package com.drivesync.ai

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, message: String) : Exception(message)

/** Talks to the DriveSync API (NestJS on AWS Lambda, or the PC during development). */
object ApiClient {
    private val JSON = "application/json".toMediaType()
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    /** Exchanges a 6-digit pairing code from the dashboard for a device token. Blocking. */
    fun pair(serverUrl: String, code: String, deviceName: String): String {
        val body = JSONObject().put("code", code).put("deviceName", deviceName).toString()
        val res = post("$serverUrl/api/devices/pair", body, null)
        return JSONObject(res).getString("token")
    }

    /** Uploads queued snapshots (each a JSON object string). Blocking. */
    fun sendSnapshots(serverUrl: String, token: String, snapshots: List<String>) {
        val arr = JSONArray()
        snapshots.forEach { arr.put(JSONObject(it)) }
        post("$serverUrl/api/telemetry", JSONObject().put("snapshots", arr).toString(), token)
    }

    private fun post(url: String, json: String, token: String?): String {
        val req = Request.Builder().url(url).post(json.toRequestBody(JSON)).apply {
            if (token != null) header("Authorization", "Bearer $token")
        }.build()
        http.newCall(req).execute().use { res ->
            val text = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                val msg = runCatching { JSONObject(text).optString("message") }.getOrNull()
                throw ApiException(res.code, msg?.ifBlank { null } ?: "HTTP ${res.code}")
            }
            return text
        }
    }
}
