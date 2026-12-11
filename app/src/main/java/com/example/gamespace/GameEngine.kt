package com.example.gamespace

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.provider.Settings

enum class Mode(val label: String) {
    ECO("Eco"), BALANCED("Equilibrado"), MAX("Máximo")
}

/** Versión reconstruida: lista apps, aplica el boost, lleva los minutos y restaura ajustes. */
class GameEngine(private val ctx: Context) {
    data class App(val label: String, val pkg: String)

    private val prefs = ctx.getSharedPreferences("gamespace", Context.MODE_PRIVATE)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val res get() = ctx.contentResolver

    fun canWriteSettings() = Settings.System.canWrite(ctx)
    fun canDnd() = nm.isNotificationPolicyAccessGranted

    fun launchableApps(): List<App> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val found = pm.queryIntentActivities(intent, 0)
            .filter { it.activityInfo.packageName != ctx.packageName }
            .distinctBy { it.activityInfo.packageName }
        // Juegos primero, luego el resto, cada grupo en orden alfabético
        return found.sortedWith(
            compareByDescending<android.content.pm.ResolveInfo> {
                it.activityInfo.applicationInfo.category == ApplicationInfo.CATEGORY_GAME
            }.thenBy { it.loadLabel(pm).toString().lowercase() }
        ).map { App(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
    }

    fun boost(mode: Mode, dnd: Boolean, lockBright: Boolean, pkg: String?): String {
        val notes = mutableListOf<String>()
        if (!prefs.getBoolean("snap", false)) saveSnapshot()

        if (canWriteSettings()) {
            val (lo, hi) = when (mode) {
                Mode.ECO -> 60f to 60f
                Mode.BALANCED -> 60f to 144f
                Mode.MAX -> 144f to 144f
            }
            runCatching {
                Settings.System.putFloat(res, "min_refresh_rate", lo)
                Settings.System.putFloat(res, "peak_refresh_rate", hi)
            }
            if (lockBright) runCatching {
                Settings.System.putInt(res, Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            }
            notes += "modo ${mode.label}"
        } else notes += "falta permiso de ajustes"

        if (dnd) {
            if (canDnd()) {
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
                notes += "No molestar"
            } else notes += "falta permiso de No molestar"
        }

        if (pkg != null) {
            prefs.edit().putString("pkg", pkg).putLong("start", System.currentTimeMillis()).apply()
        }
        return "Boost listo: " + notes.joinToString(" · ")
    }

    fun launch(pkg: String) {
        ctx.packageManager.getLaunchIntentForPackage(pkg)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?.let { ctx.startActivity(it) }
    }

    fun minutes(pkg: String): Int = (prefs.getLong("ms_$pkg", 0L) / 60000L).toInt()

    /** Al volver del juego: suma el tiempo jugado y restaura los ajustes. */
    fun finishSession() {
        val pkg = prefs.getString("pkg", null)
        if (pkg != null) {
            val ms = System.currentTimeMillis() - prefs.getLong("start", 0L)
            if (ms in 1..86_400_000L) {
                prefs.edit().putLong("ms_$pkg", prefs.getLong("ms_$pkg", 0L) + ms).apply()
            }
            prefs.edit().remove("pkg").apply()
        }
        if (prefs.getBoolean("snap", false)) restoreSnapshot()
    }

    private fun getF(key: String): Float =
        try { Settings.System.getFloat(res, key) } catch (e: Settings.SettingNotFoundException) { -1f }

    private fun saveSnapshot() {
        prefs.edit()
            .putBoolean("snap", true)
            .putInt("s_filter", nm.currentInterruptionFilter)
            .putInt("s_bmode", runCatching {
                Settings.System.getInt(res, Settings.System.SCREEN_BRIGHTNESS_MODE)
            }.getOrDefault(-1))
            .putFloat("s_min", getF("min_refresh_rate"))
            .putFloat("s_peak", getF("peak_refresh_rate"))
            .apply()
    }

    private fun restoreSnapshot() {
        if (canDnd()) {
            val f = prefs.getInt("s_filter", 0)
            if (f > 0) nm.setInterruptionFilter(f)
        }
        if (canWriteSettings()) runCatching {
            val bm = prefs.getInt("s_bmode", -1)
            if (bm >= 0) Settings.System.putInt(res, Settings.System.SCREEN_BRIGHTNESS_MODE, bm)
            val mn = prefs.getFloat("s_min", -1f)
            if (mn >= 0f) Settings.System.putFloat(res, "min_refresh_rate", mn)
            val pk = prefs.getFloat("s_peak", -1f)
            if (pk >= 0f) Settings.System.putFloat(res, "peak_refresh_rate", pk)
        }
        prefs.edit().putBoolean("snap", false).apply()
    }
}
