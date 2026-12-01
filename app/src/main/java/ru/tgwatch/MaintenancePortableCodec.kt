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
    private const val ENABLED_FLAG = "1"
    private const val ID_INDEX = 0
    private const val START_INDEX = 1
    private const val END_INDEX = 2
    private const val DAYS_INDEX = 3
    private const val ENABLED_INDEX = 4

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
        val failed = raw.split(SEP_TARGETS).any { line ->
            if (line.isBlank()) false
            else {
                val decoded = decodeLine(line)
                if (decoded == null) true
                else {
                    out[decoded.first] = decoded.second
                    false
                }
            }
        }
        return if (failed) null else out
    }

    private fun decodeLine(line: String): Pair<TargetId, List<MaintenanceWindow>>? {
        val split = line.split(SEP_TARGET, limit = 2)
        if (split.size != 2) return null
        val id = TargetId.fromWire(split[0])
        val body = split[1]
        val windows = body.split(SEP_ROWS).mapNotNull(::decodeWindow)
        return when {
            id == null -> null
            body.isNotEmpty() && windows.isEmpty() -> null
            else -> id to windows
        }
    }

    private fun decodeWindow(raw: String): MaintenanceWindow? {
        if (raw.isBlank()) return null
        val parts = raw.split(SEP_FIELDS)
        return if (parts.size != FIELD_COUNT) null else runCatching {
            MaintenanceWindow(
                parts[ID_INDEX],
                parts[START_INDEX].toInt(),
                parts[END_INDEX].toInt(),
                parts[DAYS_INDEX].toInt(),
                parts[ENABLED_INDEX] == ENABLED_FLAG,
            )
        }.getOrNull()
    }
}
