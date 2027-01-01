package com.example.news

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

object Http {
    /** Some news sites refuse readers that don't look like a browser. */
    const val AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
    private const val MOST = 5_000_000

    /** Returns the bytes and the final address. Https only, redirects included. */
    fun get(address: String): Pair<ByteArray, String> {
        var url = URL(address)
        repeat(6) {
            require(url.protocol == "https") { "Only https addresses work" }
            val c = url.openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 12_000
                c.readTimeout = 15_000
                c.setRequestProperty("User-Agent", AGENT)
                c.setRequestProperty("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml, */*;q=0.8")
                val code = c.responseCode
                if (code in 300..399) {
                    url = URL(url, c.getHeaderField("Location") ?: error("Bad redirect"))
                    return@repeat
                }
                if (code !in 200..299) error("The site answered $code")
                val out = ByteArrayOutputStream()
                c.inputStream.use { input ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > MOST) error("Too big")
                    }
                }
                return out.toByteArray() to url.toString()
            } finally {
                c.disconnect()
            }
        }
        error("Too many redirects")
    }
}
