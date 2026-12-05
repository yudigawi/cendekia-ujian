package net.cendekiaa.ujian

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject

/**
 * Membuka Cendekia ONE sekolah di WebView.
 * Halaman ujian memanggil window.CendekiaApp.ujianMulai(...) saat siswa mulai mengerjakan:
 *  1. layar disematkan (lock task / sematkan aplikasi),
 *  2. siswa diminta izin rekam layar → layanan siaga merekam HANYA saat aplikasi ditinggalkan,
 *  3. foto dikirim ke server sebagai bukti (dilihat guru di Awasi & hasil pengecekan).
 * ujianSelesai() melepas semuanya.
 */
class UjianActivity : AppCompatActivity() {

    private lateinit var web: WebView
    private lateinit var muat: ProgressBar
    private var host: String = ""
    private var ujian: JSONObject? = null      // data dari halaman: bukti, csrf, perangkat, judul
    private var sedangUjian = false
    private var dialogSistem = false      // sedang menampilkan dialog izin milik aplikasi sendiri
    private var modeLama = false          // server belum diperbarui → semua menu boleh
    private var blokirBeruntun = 0

    /** Halaman yang boleh dibuka di aplikasi: login, Jadwal Ujian siswa, dan halaman CBT. */
    private fun boleh(path: String?): Boolean {
        val p = path ?: "/"
        return IZIN.any { p == it || p.startsWith("$it/") }
    }

    /** Sembunyikan menu samping, tombol menu, navigasi bawah, dan kotak "unduh aplikasi" (sudah di aplikasi). */
    private fun rapikan(view: WebView) {
        if (modeLama) return
        view.evaluateJavascript("""
            (function(){ if (document.getElementById('cu-app-css')) return;
              var s = document.createElement('style'); s.id = 'cu-app-css';
              s.textContent = '#sbHamburger,.sb-hamburger,.sb-overlay,aside.sb,nav.nb,#cuApkBanner{display:none!important}' +
                '.topbar-wrap{padding-left:10px!important}.main{margin-left:0!important}';
              (document.head || document.documentElement).appendChild(s); })();
        """.trimIndent(), null)
    }

    /** Akun bukan siswa (guru/admin) yang login di aplikasi. */
    private fun tampilkanKhususSiswa() {
        val html = """
            <html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head>
            <body style="font-family:sans-serif;padding:40px 24px;text-align:center;color:#0f172a">
            <div style="font-size:44px">&#128221;</div>
            <h2 style="color:#0B3B8C">Aplikasi khusus ujian siswa</h2>
            <p style="color:#475569">Akun ini bukan akun siswa. Guru memantau ujian lewat Cendekia ONE di browser.</p>
            <a href="cendekia://keluar" style="display:inline-block;margin-top:16px;background:#0B3B8C;color:#fff;padding:12px 20px;border-radius:10px;text-decoration:none">Keluar & masuk dengan akun siswa</a>
            </body></html>""".trimIndent()
        web.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
    }

    private fun keluarAkun() {
        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            blokirBeruntun = 0
            web.loadUrl("${Pengaturan.alamat(this)}$HALAMAN_AWAL")
        }
    }

    private val izinRekam = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { hasil ->
        val u = ujian ?: return@registerForActivityResult
        if (hasil.resultCode == Activity.RESULT_OK && hasil.data != null) {
            val i = Intent(this, RekamLayarService::class.java).apply {
                putExtra(RekamLayarService.EX_KODE, hasil.resultCode)
                putExtra(RekamLayarService.EX_DATA, hasil.data)
                putExtra(RekamLayarService.EX_URL, u.optString("bukti"))
                putExtra(RekamLayarService.EX_CSRF, u.optString("csrf"))
                putExtra(RekamLayarService.EX_PERANGKAT, u.optString("perangkat"))
                putExtra(RekamLayarService.EX_JUDUL, u.optString("judul"))
                putExtra(RekamLayarService.EX_UA, web.settings.userAgentString)
            }
            startForegroundService(i)
        } else if (sedangUjian) {
            // Izin ditolak: minta lagi. Selama belum diizinkan, keluar aplikasi tetap terkunci oleh server (PIN).
            AlertDialog.Builder(this)
                .setTitle("Izin rekam layar diperlukan")
                .setMessage("Ujian ini memakai rekam layar. Layar hanya direkam bila kamu keluar dari aplikasi selama ujian.")
                .setCancelable(false)
                .setPositiveButton("Izinkan") { _, _ -> mintaIzinRekam() }
                .show()
        }
    }

    private val izinNotif = registerForActivityResult(ActivityResultContracts.RequestPermission()) { cekNotif() }

    /** Notifikasi mati → Android menyembunyikan notifikasi rekam layar. Minta dinyalakan SEBELUM ujian. */
    private fun cekNotif() {
        if (sedangUjian || androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()) return
        AlertDialog.Builder(this)
            .setTitle("Nyalakan notifikasi")
            .setMessage("Aplikasi ujian perlu izin notifikasi agar rekam layar berjalan dengan benar. Buka pengaturan lalu nyalakan Notifikasi.")
            .setPositiveButton("Buka pengaturan") { _, _ ->
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
                } catch (_: Exception) {}
            }
            .setNegativeButton("Nanti", null)
            .show()
    }

    /** Saat siswa kembali ke aplikasi selama ujian: tampilkan keadaan rekam layar; bila mati, minta izin lagi. */
    private var pernahKeluar = false
    private fun cekRekamSaatKembali() {
        if (!sedangUjian || !pernahKeluar) return
        pernahKeluar = false
        if (RekamLayarService.berjalan) {
            Toast.makeText(this, "Rekam layar: ${RekamLayarService.ringkas}", Toast.LENGTH_LONG).show()
        } else {
            AlertDialog.Builder(this)
                .setTitle("Rekam layar tidak aktif")
                .setMessage("Keadaan: ${RekamLayarService.ringkas}.\n\nIzinkan lagi dan pilih \"Seluruh layar\".")
                .setCancelable(false)
                .setPositiveButton("Izinkan") { _, _ -> mintaIzinRekam() }
                .show()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val alamat = Pengaturan.alamat(this)
        if (alamat == null) { startActivity(Intent(this, PilihSekolahActivity::class.java)); finish(); return }
        host = Uri.parse(alamat).host ?: ""

        web = WebView(this)
        muat = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; visibility = View.GONE }
        setContentView(FrameLayout(this).apply {
            addView(web, FrameLayout.LayoutParams(-1, -1))
            addView(muat, FrameLayout.LayoutParams(-1, (4 * resources.displayMetrics.density).toInt()))
        })
        window.statusBarColor = Color.parseColor("#0B3B8C")

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(false)
            userAgentString = "$userAgentString ${Pengaturan.PENANDA_UA}"
        }
        web.addJavascriptInterface(Jembatan(), "CendekiaApp")
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, p: Int) {
                muat.progress = p; muat.visibility = if (p < 100) View.VISIBLE else View.GONE
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val u = req.url
                if (u.scheme == "cendekia" && u.host == "keluar") { keluarAkun(); return true }
                if (u.host == host) {
                    // Aplikasi khusus ujian: menu lain (beranda, nilai, tagihan, …) tidak dibuka di sini
                    if (!modeLama && !boleh(u.path)) {
                        Toast.makeText(this@UjianActivity, "Aplikasi ini khusus ujian. Menu lain buka lewat browser.", Toast.LENGTH_SHORT).show()
                        view.loadUrl("${Pengaturan.alamat(this@UjianActivity)}$HALAMAN_AWAL")   // mis. tombol Kembali sesudah ujian → Jadwal Ujian
                        return true
                    }
                    return false
                }
                if (sedangUjian) return true                         // saat ujian: tautan luar diabaikan
                try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (_: Exception) {}
                return true
            }
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                muat.visibility = View.VISIBLE
                val u = Uri.parse(url ?: return)
                // Pengalihan dari server ke halaman di luar ujian (mis. beranda sesudah login) → kembali ke Jadwal Ujian
                if (!modeLama && u.host == host && !boleh(u.path)) {
                    view.stopLoading()
                    blokirBeruntun++
                    if (blokirBeruntun >= 2) tampilkanKhususSiswa() else view.loadUrl("${Pengaturan.alamat(this@UjianActivity)}$HALAMAN_AWAL")
                }
            }
            override fun onPageCommitVisible(view: WebView, url: String?) { rapikan(view) }
            override fun onPageFinished(view: WebView, url: String?) {
                rapikan(view)
                CookieManager.getInstance().flush()
                if (url != null && Uri.parse(url).host == host && boleh(Uri.parse(url).path)) blokirBeruntun = 0
            }
            // Server lama belum punya /cendekia-ujian/mulai → buka beranda biasa (tanpa pembatasan menu)
            override fun onReceivedHttpError(view: WebView, req: WebResourceRequest, res: WebResourceResponse) {
                if (req.isForMainFrame && res.statusCode == 404 && req.url.path == HALAMAN_AWAL) {
                    modeLama = true
                    view.loadUrl("${Pengaturan.alamat(this@UjianActivity)}/")
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    sedangUjian -> Toast.makeText(this@UjianActivity, "Sedang ujian. Selesaikan ujian dulu.", Toast.LENGTH_SHORT).show()
                    web.canGoBack() -> web.goBack()
                    else -> tanyaKeluar()
                }
            }
        })

        if (Build.VERSION.SDK_INT >= 33) izinNotif.launch(android.Manifest.permission.POST_NOTIFICATIONS) else cekNotif()
        if (savedInstanceState != null) web.restoreState(savedInstanceState) else {
            web.loadUrl("$alamat$HALAMAN_AWAL")   // siswa → Jadwal Ujian (server yang mengarahkan)
            Toast.makeText(this, "Tersambung ke ${Pengaturan.namaSekolah(this) ?: host}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    // Beri tahu halaman ujian bahwa aplikasi ditinggalkan (WebView tidak melakukannya sendiri):
    // web.onPause() → document.hidden → halaman mengunci ujian (Mode Ruang) dan meminta PIN saat kembali.
    override fun onResume() {
        super.onResume()
        dialogSistem = false
        if (!::web.isInitialized) return
        if (sedangUjian && isInMultiWindowMode) { keLatar(); return }
        RekamLayarService.diLatarDepan = true
        web.onResume()
        web.evaluateJavascript("window.cuKembali&&window.cuKembali()", null)   // halaman ujian: masuk lagi → minta alasan + PIN
        cekRekamSaatKembali()
    }
    override fun onPause() {
        super.onPause()
        if (dialogSistem || !::web.isInitialized) return   // dialog izin rekam / sematkan layar dari aplikasi sendiri: bukan keluar
        keLatar()
    }
    private fun keLatar() {
        if (sedangUjian) pernahKeluar = true
        RekamLayarService.diLatarDepan = false
        web.evaluateJavascript("window.cuKeluar&&window.cuKeluar()", null)     // halaman ujian: catat keluar & kunci
        web.onPause()
    }

    /** Layar terbagi / jendela mengambang saat ujian = dianggap keluar (terkunci, terekam). */
    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        if (!sedangUjian) return
        if (isInMultiWindowMode) {
            Toast.makeText(this, "Layar terbagi tidak diizinkan saat ujian. Ujian terkunci.", Toast.LENGTH_LONG).show()
            keLatar()
        } else if (!isFinishing) {
            RekamLayarService.diLatarDepan = true
            web.onResume()
            web.evaluateJavascript("window.cuKembali&&window.cuKembali()", null)
            cekRekamSaatKembali()
        }
    }

    private fun tanyaKeluar() {
        AlertDialog.Builder(this)
            .setItems(arrayOf("Muat ulang", "Ganti sekolah", "Tutup aplikasi")) { _, i ->
                when (i) {
                    0 -> web.reload()
                    1 -> { startActivity(Intent(this, PilihSekolahActivity::class.java).putExtra("ganti", true)); finish() }
                    2 -> finish()
                }
            }.show()
    }

    // ── Mulai / selesai ujian ──────────────────────────────────────────
    private fun mulai(data: JSONObject) {
        ujian = data
        if (sedangUjian) return
        sedangUjian = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        dialogSistem = true
        web.evaluateJavascript("window.__cuDialog=Date.now()", null)          // halaman: abaikan hilang fokus karena dialog izin
        try { startLockTask() } catch (_: Exception) {}       // Android menampilkan "Sematkan aplikasi?"
        if (!RekamLayarService.berjalan) mintaIzinRekam()
        web.postDelayed({ dialogSistem = false }, 4000)   // jaga-jaga bila dialog tidak menjeda aplikasi
    }

    private fun mintaIzinRekam() {
        dialogSistem = true
        web.evaluateJavascript("window.__cuDialog=Date.now()", null)
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val i = if (Build.VERSION.SDK_INT >= 34) mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                else mpm.createScreenCaptureIntent()
        izinRekam.launch(i)
    }

    private fun selesai() {
        if (!sedangUjian) return
        sedangUjian = false
        ujian = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) try { stopLockTask() } catch (_: Exception) {}
        stopService(Intent(this, RekamLayarService::class.java))
    }

    override fun onDestroy() {
        if (isFinishing) selesai()
        super.onDestroy()
    }

    /** Dipanggil dari JavaScript halaman ujian (lihat cbt/kerjakan.blade.php). */
    inner class Jembatan {
        @JavascriptInterface
        fun ujianMulai(json: String) {
            val d = try { JSONObject(json) } catch (_: Exception) { return }
            // Alamat kirim bukti selalu ke web sekolah yang dipilih di aplikasi (APP_URL server bisa berbeda domain):
            // ambil path-nya saja, lalu pasang di alamat sekolah. Hanya path ujian CBT yang diterima.
            val b = Uri.parse(d.optString("bukti"))
            val path = b.encodedPath ?: return
            if (!path.startsWith("/cbt/")) return
            d.put("bukti", "${Pengaturan.alamat(this@UjianActivity)}$path" + (b.encodedQuery?.let { "?$it" } ?: ""))
            runOnUiThread { mulai(d) }
        }

        @JavascriptInterface
        fun ujianSelesai() { runOnUiThread { selesai() } }

        @JavascriptInterface
        fun versi(): String = BuildConfig_VERSI
    }

    companion object {
        const val BuildConfig_VERSI = Pengaturan.PENANDA_UA
        const val HALAMAN_AWAL = "/cendekia-ujian/mulai"
        private val IZIN = listOf("/cendekia-ujian", "/ujian/jadwal-anak", "/cbt", "/login", "/logout",
            "/forgot-password", "/reset-password", "/password", "/sso", "/two-factor-challenge")
    }
}
