package com.ace.songgrab

import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import java.net.HttpURLConnection
import java.net.URL
import java.util.LinkedHashMap
import java.util.zip.GZIPInputStream

class NetDownloader : Downloader() {

    override fun execute(request: Request): Response {
        val conn = URL(request.url()).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 20000
        conn.readTimeout = 30000
        conn.setRequestProperty("User-Agent", USER_AGENT)
        conn.setRequestProperty("Accept", "*/*")

        val headers = request.headers()
        if (headers != null) {
            for ((name, values) in headers) {
                if (name.isNullOrBlank() || values == null || values.isEmpty()) continue
                conn.setRequestProperty(name, values.joinToString(", "))
            }
        }

        val method = request.httpMethod()
        conn.requestMethod = method

        if (method == "POST" || method == "PUT" || method == "PATCH") {
            val data = request.dataToSend()
            if (data != null) {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(data.size)
                conn.outputStream.use { it.write(data) }
            }
        }

        val code = conn.responseCode
        val message = conn.responseMessage ?: ""
        val responseHeaders = LinkedHashMap<String, List<String>>()
        val fields = conn.headerFields
        if (fields != null) {
            for ((key, value) in fields) {
                if (key != null && value != null) responseHeaders[key] = value
            }
        }
        val gzipped = conn.contentEncoding?.lowercase()?.contains("gzip") == true
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = if (stream == null) {
            ""
        } else {
            stream.use { input ->
                val source = if (gzipped) GZIPInputStream(input) else input
                source.bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
        }
        val finalUrl = conn.url?.toString() ?: request.url()
        conn.disconnect()
        return Response(code, message, responseHeaders, body, finalUrl)
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"
    }
}
