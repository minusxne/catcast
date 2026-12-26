package dev.minusone.catcast.cast

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

data class CastDevice(val name: String, val host: String, val port: Int = 8009, val model: String = "Chromecast") {
    companion object {
        /** Asks the device at [host] who it is. Works when multicast discovery doesn't (guest Wi-Fi, extenders). */
        suspend fun probe(host: String, http: OkHttpClient): CastDevice? = withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder().url("http://$host:8008/setup/eureka_info").build()
                val info = http.newCall(request).execute().use { Json.parseToJsonElement(it.body.string()).jsonObject }
                CastDevice(info.getValue("name").jsonPrimitive.content, host)
            }.getOrNull()
        }
    }
}
