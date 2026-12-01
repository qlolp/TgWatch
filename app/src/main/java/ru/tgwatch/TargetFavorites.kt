package ru.tgwatch

import android.content.Context

/** Public target wire IDs only; never stores endpoints or credentials. */
internal object TargetFavorites {
    private const val KEY = "target_favorites"

    fun wires(ctx: Context): Set<String> = Prefs.sp(ctx).getStringSet(KEY, null)
        ?.filter { it in WebhookStatuses.services }?.toSet().orEmpty()

    fun isFavorite(ctx: Context, id: TargetId): Boolean = id.wire in wires(ctx)

    fun toggle(ctx: Context, id: TargetId): Boolean {
        val next = wires(ctx).toMutableSet()
        val nowFavorite = if (id.wire in next) {
            next -= id.wire
            false
        } else {
            next += id.wire
            true
        }
        Prefs.sp(ctx).edit().putStringSet(KEY, next).apply()
        return nowFavorite
    }

    fun ordered(ctx: Context, visible: List<TargetId>): List<TargetId> = ordered(visible, wires(ctx))

    internal fun ordered(visible: List<TargetId>, favorites: Set<String>): List<TargetId> {
        val favorite = visible.filter { it.wire in favorites }.sortedBy { it.ordinal }
        val rest = visible.filter { it.wire !in favorites }.sortedBy { it.ordinal }
        return favorite + rest
    }
}
