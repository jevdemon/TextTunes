package org.evdemon.texttunes

import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/**
 * HTTP layer for NewPipeExtractor, modeled on NewPipe's DownloaderImpl but using Android's
 * built-in HttpURLConnection (no OkHttp dependency).
 */
class HttpDownloader private constructor() : Downloader() {

    companion object {
        // Same desktop user agent NewPipe sends
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"

        val instance: HttpDownloader by lazy { HttpDownloader() }

        private const val TIMEOUT_MS = 30_000
    }

    override fun execute(request: Request): Response {
        val conn = URL(request.url()).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = request.httpMethod()
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", USER_AGENT)

            // Extractor headers replace any default of the same name
            request.headers().forEach { (name, values) ->
                values.forEachIndexed { i, value ->
                    if (i == 0) conn.setRequestProperty(name, value)
                    else conn.addRequestProperty(name, value)
                }
            }

            val body = request.dataToSend()
            if (body != null) {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }

            val code = conn.responseCode
            if (code == 429) {
                throw ReCaptchaException("reCaptcha Challenge requested", request.url())
            }

            val raw: InputStream? = if (code >= 400) conn.errorStream else conn.inputStream
            // Android normally decompresses gzip itself; this covers the case where it doesn't
            val stream = if (raw != null && "gzip".equals(conn.contentEncoding, ignoreCase = true)) {
                GZIPInputStream(raw)
            } else {
                raw
            }
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""

            // Drop the status-line entry (null key) that HttpURLConnection includes
            val headers = conn.headerFields.filterKeys { it != null }

            return Response(code, conn.responseMessage, headers, text, conn.url.toString())
        } finally {
            conn.disconnect()
        }
    }
}
