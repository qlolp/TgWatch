package ru.tgwatch

/**
 * Side-channel maintenance metadata for future portable export. It is **not** embedded in TGWB v5
 * [TargetBackupCodec] snapshots so existing v5 readers stay unchanged.
 *
 * See [docs/superpowers/specs/2026-10-19-retention-and-maintenance-design.md] for the planned
 * first-class backup field once format v6 is accepted.
 */
internal object MaintenancePortableCodec {
    const val SIDE_CHANNEL_MARKER = "tgwatch.maintenance.v1"
    private const val SEP_TARGETS = "\n"
    private const val SEP_TARGET = ":"
    private const val SEP_ROWS = ";"
    private const val SEP_FIELDS = "|"
    private const val FIELD_COUNT = 5

    fun encode(targets: Map<TargetId, List<MaintenanceWindow>>): String {
        require(targets.size <= TargetId.entries.size)
        return targets.entries.sortedBy { it.key.ordinal }.joinToString(SEP_TARGETS) { (id, windows) ->
            require(windows.size <= MaintenanceWindow.MAX_WINDOWS)
            val body = windows.joinToString(SEP_ROWS) { window ->
                listOf(window.id, window.startMinuteOfDay, window.endMinuteOfDay, window.daysMask,
                    if (window.enabled) 1 else 0).joinToString(SEP_FIELDS)
            }
            "${id.wire}$SEP_TARGET$body"
        }
    }

    fun decode(raw: String): Map<TargetId, List<MaintenanceWindow>>? {
        if (raw.isBlank()) return emptyMap()
        val out = linkedMapOf<TargetId, List<MaintenanceWindow>>()
        raw.split(SEP_TARGETS).forEach { line ->
            if (line.isBlank()) return@forEach
            val split = line.split(SEP_TARGET, limit = 2)
            if (split.size != 2) return null
            val id = TargetId.fromWire(split[0]) ?: return null
            val windows = split[1].split(SEP_ROWS).mapNotNull(::decodeWindow)
            if (split[1].isNotEmpty() && windows.isEmpty()) return null
            out[id] = windows
        }
        return out
    }

    private fun decodeWindow(raw: String): MaintenanceWindow? {
        if (raw.isBlank()) return null
        val parts = raw.split(SEP_FIELDS)
        if (parts.size != FIELD_COUNT) return null
        return runCatching {
            MaintenanceWindow(parts[0], parts[1].toInt(), parts[2].toInt(), parts[3].toInt(), parts[4] == "1")
        }.getOrNull()
    }
}