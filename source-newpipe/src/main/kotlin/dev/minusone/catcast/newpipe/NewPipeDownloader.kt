package dev.minusone.catcast.newpipe

import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException

/** NewPipeExtractor asks the app for an HTTP client; this is it. */
internal class NewPipeDownloader(private val http: OkHttpClient) : Downloader() {
    override fun execute(request: Request): Response {
        val body = request.dataToSend()?.toRequestBody()
            ?: if (request.httpMethod() == "POST") ByteArray(0).toRequestBody() else null
        val r = okhttp3.Request.Builder().url(request.url()).method(request.httpMethod(), body)
        r.header("User-Agent", USER_AGENT)
        for ((name, values) in request.headers()) {
            r.removeHeader(name)
            values.forEach { r.addHeader(name, it) }
        }
        http.newCall(r.build()).execute().use { res ->
            if (res.code == 429) throw ReCaptchaException("YouTube is rate limiting this network", request.url())
            return Response(res.code, res.message, res.headers.toMultimap(), res.body.string(), res.request.url.toString())
        }
    }

    companion object {
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
    }
}
