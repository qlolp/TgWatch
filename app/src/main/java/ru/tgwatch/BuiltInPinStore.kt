package ru.tgwatch

import android.content.Context
import java.io.InputStreamReader

/** SHA-256 SPKI pins for bundled HTTPS probe hosts; custom user URLs are never pinned. */
object BuiltInPinStore {
    private val builtinHosts = setOf(
        "api.telegram.org",
        "web.telegram.org",
        "core.telegram.org",
        "matrix.org",
        "web.whatsapp.com",
        "ya.ru",
        "mail.ru",
        "www.gstatic.com",
    )
    @Volatile private var hostPins: Map<String, Set<String>> = emptyMap()

    fun load(ctx: Context) {
        hostPins = parse(ctx.assets.open("builtin_tls_pins.properties"))
    }

    fun pinsFor(host: String): Set<String>? {
        val key = host.lowercase()
        if (key !in builtinHosts) return null
        return hostPins[key]?.takeUnless { it.isEmpty() }
    }

    fun isBuiltInHttpsHost(host: String): Boolean = host.lowercase() in builtinHosts

    internal fun replacePins(map: Map<String, Set<String>>) {
        hostPins = map
    }

    internal fun parse(input: java.io.InputStream): Map<String, Set<String>> {
        val pins = linkedMapOf<String, MutableSet<String>>()
        InputStreamReader(input, Charsets.UTF_8).useLines { lines ->
            lines.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { line ->
                val split = line.indexOf('=')
                require(split > 0) { "Invalid pin line" }
                val host = line.substring(0, split).trim().lowercase()
                val values = line.substring(split + 1).split(',').map { it.trim() }.filter { it.isNotEmpty() }
                pins.getOrPut(host) { linkedSetOf() }.addAll(values)
            }
        }
        return pins.mapValues { it.value.toSet() }
    }
}
