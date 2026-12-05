package net.cendekiaa.ujian

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Riwayat aplikasi yang dibuka siswa selama keluar dari aplikasi ujian, dibaca dari catatan pemakaian Android
 * ("Akses penggunaan"). Catatan ini dibuat Android sendiri, jadi tetap ada walaupun aplikasi ujian ditutup
 * atau rekam layar dimatikan. Isinya hanya nama aplikasi dan lamanya — bukan isi layar.
 */
object RiwayatAplikasi {
    private const val PREF = "cendekia_riwayat"

    fun izin(c: Context): Boolean {
        val ao = c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29)
            ao.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
        else @Suppress("DEPRECATION") ao.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun bukaPengaturan(c: Context) {
        try {
            c.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${c.packageName}")))
        } catch (_: Exception) {
            try { c.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } catch (_: Exception) {}
        }
    }

    /** Info aplikasi: tempat "⋮ → Izinkan setelan terbatas" (Android 13+, aplikasi dari luar Play Store). */
    fun bukaInfoAplikasi(c: Context) {
        try {
            c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")))
        } catch (_: Exception) {}
    }

    // ── Jam keluar disimpan di HP (tetap ada walau aplikasi ditutup / dimatikan) ──
    fun catatKeluar(c: Context, ujian: String) {
        val p = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (p.getLong("dari", 0L) > 0L) return              // masih keluar yang sama
        p.edit().putLong("dari", System.currentTimeMillis()).putString("ujian", ujian).apply()
    }
    fun keluarSejak(c: Context): Pair<Long, String> {
        val p = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        return p.getLong("dari", 0L) to p.getString("ujian", "").orEmpty()
    }
    fun hapus(c: Context) { c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply() }

    /** Aplikasi yang tampil di layar antara dari..sampai (urut pertama dibuka), dengan lama total (detik). */
    fun hitung(c: Context, dari: Long, sampai: Long): JSONArray {
        val usm = c.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val ev = usm.queryEvents(dari, sampai)
        val total = LinkedHashMap<String, Long>()
        val mulai = HashMap<String, Long>()
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            val pkg = e.packageName ?: continue
            if (pkg == c.packageName) continue
            when (e.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> {            // = ACTIVITY_RESUMED
                    total.putIfAbsent(pkg, 0L)
                    if (!mulai.containsKey(pkg)) mulai[pkg] = e.timeStamp
                }
                UsageEvents.Event.MOVE_TO_BACKGROUND -> {            // = ACTIVITY_PAUSED
                    val m = mulai.remove(pkg) ?: if (!total.containsKey(pkg)) dari else null
                    total.putIfAbsent(pkg, 0L)
                    if (m != null) total[pkg] = total.getValue(pkg) + (e.timeStamp - m).coerceAtLeast(0)
                }
            }
        }
        for ((pkg, m) in mulai) total[pkg] = (total[pkg] ?: 0L) + (sampai - m).coerceAtLeast(0)

        val pm = c.packageManager
        val hasil = JSONArray()
        for ((pkg, ms) in total) {
            if (hasil.length() >= 15) break
            val nama = try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg }
            hasil.put(JSONObject().put("n", nama.take(60)).put("p", pkg.take(100)).put("d", ((ms + 500) / 1000).coerceAtLeast(1)))
        }
        return hasil
    }
}
