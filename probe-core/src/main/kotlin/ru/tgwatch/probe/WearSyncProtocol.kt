package ru.tgwatch.probe

import java.io.StringReader
import java.nio.charset.Charset

/**
 * Opt-in phone↔wear status snapshot v1. Encrypted transport is out of scope here; this type covers
 * the plaintext JSON envelope documented in docs/wear.md.
 */
object WearSyncProtocol {
    const val VERSION = 1
    const val MAX_BYTES = 4096
    private val UTF8 = Charset.forName("UTF-8")

    data class StatusSnapshot(
        val generatedAtEpochMs: Long,
        val targets: List<TargetStatus>,
    ) {
        init {
            require(generatedAtEpochMs >= 0)
            require(targets.size <= 16)
            require(targets.map { it.id }.distinct().size == targets.size)
        }

        data class TargetStatus(val id: String, val status: String, val checkedAtMs: Long, val stale: Boolean) {
            init {
                require(id.isNotEmpty() && id.length <= 32)
                require(status.isNotEmpty() && status.length <= 24)
                require(checkedAtMs >= 0)
            }
        }
    }

    fun encode(snapshot: StatusSnapshot): ByteArray {
        val targets = snapshot.targets.joinToString(",") { target ->
            """{"id":${quote(target.id)},"status":${quote(target.status)},"checkedAt":${target.checkedAtMs},"stale":${target.stale}}"""
        }
        val json =
            """{"version":$VERSION,"generatedAt":${snapshot.generatedAtEpochMs},"targets":[$targets]}"""
        val bytes = json.toByteArray(UTF8)
        require(bytes.size <= MAX_BYTES) { "Wear sync snapshot too large" }
        return bytes
    }

    fun decode(bytes: ByteArray): StatusSnapshot {
        require(bytes.isNotEmpty() && bytes.size <= MAX_BYTES)
        val reader = StrictJsonReader(StringReader(bytes.toString(UTF8)))
        var version = -1
        var generatedAt = -1L
        val targets = mutableListOf<StatusSnapshot.TargetStatus>()
        reader.objectFields { name ->
            when (name) {
                "version" -> version = reader.longValue().toInt()
                "generatedAt" -> generatedAt = reader.longValue()
                "targets" -> reader.arrayValues {
                    var id: String? = null
                    var status: String? = null
                    var checkedAt = -1L
                    var stale = false
                    reader.objectFields { field ->
                        when (field) {
                            "id" -> id = reader.string()
                            "status" -> status = reader.string()
                            "checkedAt" -> checkedAt = reader.longValue()
                            "stale" -> stale = reader.booleanValue()
                            else -> reader.skipValue()
                        }
                    }
                    targets += StatusSnapshot.TargetStatus(
                        checkNotNull(id),
                        checkNotNull(status),
                        checkedAt,
                        stale,
                    )
                }
                else -> reader.skipValue()
            }
        }
        require(version == VERSION)
        reader.finish()
        return StatusSnapshot(generatedAt, targets)
    }

    /** No-op transport hook until an opt-in Data Layer or companion channel is enabled. */
    object Transport {
        fun publish(snapshot: StatusSnapshot): Boolean = false
        fun consume(): StatusSnapshot? = null
    }

    private fun quote(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}