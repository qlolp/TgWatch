package ru.tgwatch

import android.net.Network
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException

internal object BuiltInTlsPinning {
    fun openConnection(network: Network, url: URL): HttpURLConnection {
        val connection = network.openConnection(url) as HttpURLConnection
        return if (connection is HttpsURLConnection && BuiltInPinStore.pinsFor(url.host) != null) {
            PinningConnection(connection)
        } else connection
    }

    internal fun spkiPin(publicKey: java.security.PublicKey): String {
        val spki = MessageDigest.getInstance("SHA-256").digest(publicKey.encoded)
        return java.util.Base64.getEncoder().encodeToString(spki)
    }

    internal fun validatePin(host: String, chain: Array<X509Certificate>) {
        val expected = BuiltInPinStore.pinsFor(host) ?: return
        val leaf = chain.firstOrNull() ?: throw SSLException("No server certificate")
        if (spkiPin(leaf.publicKey) !in expected) throw SSLException("Certificate pin mismatch")
    }

    @Suppress("TooManyFunctions")
    private class PinningConnection(private val delegate: HttpsURLConnection) : HttpURLConnection(delegate.url) {
        private var verified = false

        private fun verifyOnce() {
            if (verified) return
            verified = true
            validatePin(delegate.url.host, delegate.serverCertificates?.map { it as X509Certificate }
                ?.toTypedArray() ?: throw SSLException("No server certificate"))
        }

        override fun connect() {
            delegate.connect()
            verifyOnce()
        }

        override fun getResponseCode(): Int {
            verifyOnce()
            return delegate.responseCode
        }

        override fun getInputStream() = delegate.inputStream.also { verifyOnce() }
        override fun getErrorStream() = delegate.errorStream
        override fun getHeaderField(name: String?) = delegate.getHeaderField(name)
        override fun getHeaderFields() = delegate.headerFields
        override fun getHeaderFieldKey(n: Int) = delegate.getHeaderFieldKey(n)
        override fun getHeaderField(n: Int) = delegate.getHeaderField(n)
        override fun getContentLength() = delegate.contentLength
        override fun getContentLengthLong() = delegate.contentLengthLong
        override fun getContentEncoding() = delegate.contentEncoding
        override fun setRequestProperty(key: String?, value: String?) = delegate.setRequestProperty(key, value)
        override fun addRequestProperty(key: String?, value: String?) = delegate.addRequestProperty(key, value)
        override fun getRequestProperty(key: String?) = delegate.getRequestProperty(key)
        override fun setRequestMethod(method: String?) { delegate.requestMethod = method }
        override fun getRequestMethod() = delegate.requestMethod
        override fun setConnectTimeout(timeout: Int) { delegate.connectTimeout = timeout }
        override fun getConnectTimeout() = delegate.connectTimeout
        override fun setReadTimeout(timeout: Int) { delegate.readTimeout = timeout }
        override fun getReadTimeout() = delegate.readTimeout
        override fun setInstanceFollowRedirects(followRedirects: Boolean) {
            delegate.instanceFollowRedirects = followRedirects
        }
        override fun getInstanceFollowRedirects() = delegate.instanceFollowRedirects
        override fun setUseCaches(useCaches: Boolean) { delegate.useCaches = useCaches }
        override fun getURL() = delegate.url
        override fun disconnect() = delegate.disconnect()
        override fun usingProxy() = delegate.usingProxy()
    }
}
