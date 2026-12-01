package ru.tgwatch

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Compact favorites-first dashboard; public labels only. */
class FavoritesOverviewActivity : Activity() {
    companion object {
        private const val PADDING_DP = 16
        private const val REFRESH_MS = 1_000L
        private const val RECEIVER_NOT_EXPORTED_API = 33

        fun open(ctx: Context) {
            ctx.startActivity(Intent(ctx, FavoritesOverviewActivity::class.java).apply {
                if (ctx !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }
    private lateinit var list: LinearLayout
    private val ui = Handler(Looper.getMainLooper())
    private val ticker = Runnable { render(); scheduleTicker() }
    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == MonitorService.ACTION_STATE_CHANGED) render()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (PADDING_DP * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }
        list.addView(TextView(this).apply { setText(R.string.favorites_overview_hint) })
        val scroll = ScrollView(this).apply { addView(list) }
        setContentView(scroll)
        ScreenInsets.apply(this, scroll)
        render()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(MonitorService.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= RECEIVER_NOT_EXPORTED_API) {
            registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(stateReceiver, filter)
        }
        render()
        scheduleTicker()
    }

    override fun onStop() {
        ui.removeCallbacks(ticker)
        try {
            unregisterReceiver(stateReceiver)
        } catch (_: Exception) {
        }
        super.onStop()
    }

    private fun scheduleTicker() {
        ui.removeCallbacks(ticker)
        ui.postDelayed(ticker, REFRESH_MS)
    }

    private fun render() {
        while (list.childCount > 1) list.removeViewAt(1)
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        TargetFavorites.ordered(this, TargetSlots.visible(this)).forEach { id ->
            list.addView(row(id, now, elapsed))
        }
    }

    private fun row(id: TargetId, now: Long, elapsed: Long): Button {
        val snapshot = TargetStateStore.current(this, id)
        val state = TargetOverviewPolicy.state(TargetOverviewInput(snapshot, MonitorService.running,
            TargetPreferences.definition(this, id).enabled,
            TargetSettingsExecutor.busy(id) || TargetConfigTransactions.isPending(id), now, elapsed))
        val favorite = TargetFavorites.isFavorite(this, id)
        val name = TargetNames.label(this, id)
        val star = if (favorite) "★ " else "☆ "
        val summary = when (state) {
            TargetOverviewState.OFF -> getString(R.string.target_overview_off)
            TargetOverviewState.PENDING -> getString(R.string.target_settings_busy)
            TargetOverviewState.CHECKING -> getString(R.string.target_checking, name)
            TargetOverviewState.STALE -> getString(R.string.target_overview_stale)
            TargetOverviewState.MEASURED -> getString(R.string.target_title, name,
                getString(statusLabel(snapshot.status)))
        }
        return Button(this).apply {
            text = "$star$name\n$summary"
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            isAllCaps = false
            setOnClickListener {
                val nowFavorite = TargetFavorites.toggle(this@FavoritesOverviewActivity, id)
                Toast.makeText(this@FavoritesOverviewActivity,
                    if (nowFavorite) R.string.favorites_marked else R.string.favorites_cleared,
                    Toast.LENGTH_SHORT).show()
                render()
            }
        }
    }

    private fun statusLabel(status: TargetStatus): Int = when (status) {
        TargetStatus.OK -> R.string.target_ok
        TargetStatus.DOWN -> R.string.target_down
        TargetStatus.PARTIAL -> R.string.target_partial
        TargetStatus.NO_NETWORK -> R.string.target_offline
        TargetStatus.UNKNOWN -> R.string.target_unknown
    }
}
