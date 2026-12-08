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
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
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
    private lateinit var bilah: View              // bilah atas: logo & nama sekolah + "Ganti" (disembunyikan saat ujian)
    private lateinit var tutup: LinearLayout       // penutup layar ujian: wajib izinkan rekam layar
    private lateinit var tutupAlasan: TextView
    private lateinit var tutupJudul: TextView
    private lateinit var tutupIsi: TextView
    private lateinit var tutupTombol: Button
    private lateinit var tutupTombol2: Button     // "Buka Info aplikasi" (izinkan setelan terbatas)
    private var tutupPenggunaan = false            // penutup sedang meminta izin "Akses penggunaan"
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
            <h2 style="color:#166534">Aplikasi khusus ujian siswa</h2>
            <p style="color:#475569">Akun ini bukan akun siswa. Guru memantau ujian lewat Cendekia ONE di browser.</p>
            <a href="cendekia://keluar" style="display:inline-block;margin-top:16px;background:#166534;color:#fff;padding:12px 20px;border-radius:10px;text-decoration:none">Keluar & masuk dengan akun siswa</a>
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
            // Izin ditolak / dibatalkan: soal tetap tertutup sampai rekam layar diizinkan.
            tampilTutup("Kamu belum mengizinkan rekam layar.")
        }
        if (hasil.resultCode == Activity.RESULT_OK) web.postDelayed({ cekRekam() }, 2000)
    }

    // ── Penutup wajib rekam layar ─────────────────────────────────────
    private fun buatTutup(): View {
        val d = resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        tutupAlasan = TextView(this).apply { textSize = 13f; setTextColor(Color.parseColor("#B91C1C")); setPadding(0, px(14), 0, 0) }
        tutup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.WHITE)
            setPadding(px(28), px(28), px(28), px(28))
            isClickable = true; isFocusable = true          // soal di belakangnya tidak bisa disentuh
            visibility = View.GONE
            tutupJudul = TextView(this@UjianActivity).apply {
                textSize = 22f; setTextColor(Gaya.HIJAU); setTypeface(typeface, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
            }
            addView(tutupJudul)
            tutupIsi = TextView(this@UjianActivity).apply {
                textSize = 16f; setTextColor(Color.parseColor("#1F2937")); setPadding(0, px(16), 0, 0)
                setLineSpacing(0f, 1.2f)
            }
            addView(tutupIsi)
            addView(tutupAlasan)
            tutupTombol = Button(this@UjianActivity).apply {
                textSize = 16f; setTextColor(Color.WHITE); setBackgroundColor(Gaya.HIJAU)
                setOnClickListener { if (tutupPenggunaan) bukaIzinPenggunaan() else mintaIzinRekam() }
            }
            addView(tutupTombol, LinearLayout.LayoutParams(-1, px(54)).apply { topMargin = px(24) })
            tutupTombol2 = Button(this@UjianActivity).apply {
                text = "Buka Info aplikasi (Langkah 1)"
                textSize = 15f; setTextColor(Gaya.HIJAU); setBackgroundColor(Color.parseColor("#DCFCE7"))
                visibility = View.GONE
                setOnClickListener { bukaIzinPenggunaan(infoAplikasi = true) }
            }
            addView(tutupTombol2, LinearLayout.LayoutParams(-1, px(50)).apply { topMargin = px(12) })
        }
        return tutup
    }
    private fun tampilTutup(alasan: String) {
        if (!sedangUjian) return
        tutupPenggunaan = false
        tutupJudul.text = "Wajib: izinkan rekam layar"
        tutupIsi.text = "Soal ujian ditutup dan ujian TIDAK BISA dilanjutkan sebelum kamu mengizinkan rekam layar.\n\n" +
            "1. Tekan tombol hijau di bawah.\n" +
            "2. Pilih \"Seluruh layar\" (bukan \"Satu aplikasi\").\n" +
            "3. Tekan \"Mulai\" / \"Bagikan layar\".\n\n" +
            "Layar hanya direkam saat kamu keluar dari aplikasi ujian. Selama kamu tetap di aplikasi ini, tidak ada yang direkam."
        tutupTombol.text = "Izinkan rekam layar"
        tutupTombol2.visibility = View.GONE
        tutupAlasan.text = "Penyebab: $alasan"
        tutup.visibility = View.VISIBLE
        tutup.bringToFront()
    }
    private var laporMati = false          // rekaman mati sudah dilaporkan ke halaman ujian
    private var pernahDisematkan = false
    private fun tampilTutupPenggunaan() {
        tutupPenggunaan = true
        tutupJudul.text = "Wajib: nyalakan Akses penggunaan"
        tutupIsi.text = "Soal ujian ditutup dan ujian TIDAK BISA dilanjutkan sebelum izin \"Akses penggunaan\" untuk Cendekia Ujian dinyalakan.\n\n" +
            LANGKAH_PENGGUNAAN + "\n\n" +
            "Izin ini mencatat aplikasi apa yang kamu buka saat keluar dari ujian, beserta lamanya. Isi layarmu tidak dibaca. " +
            "Membuka pengaturan saat ujian dihitung keluar, jadi minta PIN ke pengawas."
        tutupTombol.text = "Buka Akses penggunaan (Langkah 2)"
        tutupTombol2.visibility = View.VISIBLE
        tutupAlasan.text = ""
        tutup.visibility = View.VISIBLE
        tutup.bringToFront()
    }
    /**
     * Saat aplikasi disematkan, Android TIDAK mengizinkan membuka aplikasi lain (termasuk Pengaturan).
     * Jadi lepas sematan dulu (bukan pelanggaran), buka pengaturan, lalu sematkan lagi saat kembali.
     */
    private var bukaSetelan = false
    private fun bukaIzinPenggunaan(infoAplikasi: Boolean = false) {
        bukaSetelan = true
        pernahDisematkan = false                       // jangan dilaporkan sebagai "sematan dilepas"
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) try { stopLockTask() } catch (_: Exception) {}
        web.postDelayed({ if (infoAplikasi) RiwayatAplikasi.bukaInfoAplikasi(this) else RiwayatAplikasi.bukaPengaturan(this) }, 400)
    }
    private fun sematkanLagiSesudahSetelan() {
        if (!bukaSetelan) return
        bukaSetelan = false
        if (!sedangUjian) return
        dialogSistem = true
        web.evaluateJavascript("window.__cuDialog=Date.now()", null)
        try { startLockTask() } catch (_: Exception) {}
        web.postDelayed({ dialogSistem = false }, 4000)
    }

    /** Sebelum ujian: minta izin Akses penggunaan sekali (tidak dihitung keluar karena belum ujian). */
    private fun cekPenggunaanAwal() {
        if (sedangUjian || isFinishing || RiwayatAplikasi.izin(this)) return
        AlertDialog.Builder(this)
            .setTitle("Nyalakan Akses penggunaan")
            .setMessage("Ujian di aplikasi ini mewajibkan izin \"Akses penggunaan\". Izin ini mencatat aplikasi apa saja yang dibuka " +
                "saat kamu keluar dari ujian, beserta lamanya (isi layar tidak dibaca).\n\n" + LANGKAH_PENGGUNAAN)
            .setPositiveButton("Akses penggunaan") { _, _ -> RiwayatAplikasi.bukaPengaturan(this) }
            .setNeutralButton("Info aplikasi") { _, _ -> RiwayatAplikasi.bukaInfoAplikasi(this) }
            .setNegativeButton("Nanti", null)
            .show()
    }
    /** Kirim riwayat aplikasi selama keluar (jam keluar disimpan di HP, jadi tetap terbaca walau aplikasi sempat ditutup). */
    private fun kirimRiwayat() {
        val (dari, id) = RiwayatAplikasi.keluarSejak(this)
        if (dari <= 0L) return
        val kini = System.currentTimeMillis()
        val idSekarang = ujian?.optString("bukti").orEmpty()
        if (id != idSekarang || kini - dari > 6 * 3600_000L) { RiwayatAplikasi.hapus(this); return }   // ujian lain / terlalu lama
        val data = JSONObject().put("dari", dari).put("sampai", kini)
        if (RiwayatAplikasi.izin(this)) {
            data.put("izin", true).put("apps", try { RiwayatAplikasi.hitung(this, dari, kini) } catch (_: Exception) { org.json.JSONArray() })
        } else data.put("izin", false).put("apps", org.json.JSONArray())
        RiwayatAplikasi.hapus(this)
        web.evaluateJavascript("window.cuRiwayat&&window.cuRiwayat($data)", null)
    }

    private fun cekRekam() {
        if (!sedangUjian) { tutup.visibility = View.GONE; return }
        if (!RiwayatAplikasi.izin(this)) { tampilTutupPenggunaan(); return }
        if (RekamLayarService.berjalan) { tutup.visibility = View.GONE; laporMati = false; return }
        tampilTutup(RekamLayarService.ringkas)
        // Dimatikan HP / siswa (tutup notifikasi, "berhenti berbagi", lepas sematan) → kunci ujian seperti keluar
        val r = RekamLayarService.ringkas
        if (!laporMati && (r.startsWith("rekam dihentikan") || r.startsWith("dihentikan server"))) {
            laporMati = true
            lapor("rekam layar dimatikan")
        }
    }
    private fun lapor(alasan: String) =
        web.evaluateJavascript("window.cuRekamMati&&window.cuRekamMati(" + JSONObject.quote(alasan) + ")", null)

    /** Sematan dilepas saat ujian → kunci ujian (PIN) dan minta sematkan lagi. */
    private fun cekSematan() {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) { pernahDisematkan = true; return }
        if (!pernahDisematkan) return
        pernahDisematkan = false
        lapor("sematan aplikasi dilepas")
        dialogSistem = true
        web.evaluateJavascript("window.__cuDialog=Date.now()", null)
        try { startLockTask() } catch (_: Exception) {}
        web.postDelayed({ dialogSistem = false }, 4000)
    }
    // Selama ujian dan aplikasi di depan: cek tiap 2 detik; rekaman mati / sematan dilepas → soal ditutup & ujian dikunci.
    private val pantau = object : Runnable {
        override fun run() {
            if (!sedangUjian) return
            if (RekamLayarService.diLatarDepan && !dialogSistem) { cekSematan(); cekRekam() }
            web.postDelayed(this, 2000)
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
        kirimRiwayat()
        // Masuk lagi sesudah keluar: WAJIB izinkan rekam layar lagi dulu, baru soal / isian PIN terbuka.
        ulangRekam("Kamu keluar dari aplikasi ujian. Izinkan rekam layar lagi sebelum memasukkan PIN.")
    }

    /** Matikan rekaman lama (bila ada), tutup soal, lalu minta izin rekam layar yang baru. */
    private fun ulangRekam(alasan: String) {
        if (!sedangUjian) return
        tampilTutup(alasan)
        if (RekamLayarService.berjalan) {
            stopService(Intent(this, RekamLayarService::class.java))
            web.postDelayed({ mintaIzinRekam() }, 800)       // tunggu rekaman lama benar-benar berhenti
        } else mintaIzinRekam()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val alamat = Pengaturan.alamat(this)
        if (alamat == null) { startActivity(Intent(this, PilihSekolahActivity::class.java)); finish(); return }
        host = Uri.parse(alamat).host ?: ""

        web = WebView(this)
        muat = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; visibility = View.GONE }
        bilah = buatBilah(alamat)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bilah, LinearLayout.LayoutParams(-1, -2))
            addView(FrameLayout(this@UjianActivity).apply {
                addView(web, FrameLayout.LayoutParams(-1, -1))
                addView(muat, FrameLayout.LayoutParams(-1, (4 * resources.displayMetrics.density).toInt()))
                addView(buatTutup(), FrameLayout.LayoutParams(-1, -1))
            }, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        window.statusBarColor = Gaya.HIJAU_TUA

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
        web.postDelayed({ cekPenggunaanAwal() }, 2500)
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
        sematkanLagiSesudahSetelan()                  // sesudah membuka Pengaturan: sematkan lagi dulu
        cekRekamSaatKembali()
    }
    override fun onPause() {
        super.onPause()
        if (dialogSistem || !::web.isInitialized) return   // dialog izin rekam / sematkan layar dari aplikasi sendiri: bukan keluar
        keLatar()
    }
    private fun keLatar() {
        if (sedangUjian) {
            pernahKeluar = true
            RiwayatAplikasi.catatKeluar(this, ujian?.optString("bukti").orEmpty())
        }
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
            pernahKeluar = true; cekRekamSaatKembali()
        }
    }

    /**
     * Saat ujian: sembunyikan tombol navigasi (Kembali/Beranda/Terbaru) dan bilah status — layar penuh.
     * Android tetap memunculkannya sebentar bila siswa mengusap dari tepi layar (tidak bisa dimatikan total
     * di HP pribadi), lalu disembunyikan lagi otomatis. Selama disematkan, Beranda & Terbaru tetap tidak berfungsi.
     */
    private fun layarPenuh(aktif: Boolean) {
        val c = androidx.core.view.WindowInsetsControllerCompat(window, window.decorView)
        val bar = androidx.core.view.WindowInsetsCompat.Type.systemBars()
        if (aktif) {
            c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(bar)
        } else c.show(bar)
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!::web.isInitialized) return
        web.removeCallbacks(fokusHilang)
        if (hasFocus) {
            if (sedangUjian) layarPenuh(true)                 // sesudah dialog / kembali: sembunyikan lagi
            web.evaluateJavascript("window.cuSplitSelesai&&window.cuSplitSelesai()", null)
        } else if (sedangUjian && !dialogSistem) {
            web.postDelayed(fokusHilang, 2000)                // fokus diambil jendela lain > 2 detik → laporkan
        }
    }

    /**
     * Aplikasi masih tampil (tidak dijeda) tapi fokus dipegang jendela lain: jendela mengambang / pop-up aplikasi lain,
     * atau panel notifikasi ditarik. Dilaporkan ke halaman ujian → Mode Ruang: terkunci, minta PIN.
     */
    private val fokusHilang = Runnable {
        if (sedangUjian && !dialogSistem && !hasWindowFocus() && !isFinishing
            && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            web.evaluateJavascript("window.cuSplit&&window.cuSplit('jendela mengambang / aplikasi lain')", null)
        }
    }

    /** Android 12+: jendela mengambang aplikasi lain (browser mengambang, bubble, dll.) tidak tampil di atas ujian. */
    private fun sembunyikanMengambang(aktif: Boolean) {
        if (Build.VERSION.SDK_INT >= 31) try { window.setHideOverlayWindows(aktif) } catch (_: Exception) {}
    }

    /** Bilah tipis di atas halaman: logo & nama sekolah, tombol Ganti. Tidak tampil selama ujian. */
    private fun buatBilah(alamat: String): View {
        val nama = Pengaturan.namaSekolah(this) ?: host
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Gaya.HIJAU_TUA)
            setPadding(Gaya.dp(this@UjianActivity, 12), Gaya.dp(this@UjianActivity, 6), Gaya.dp(this@UjianActivity, 10), Gaya.dp(this@UjianActivity, 6))
            addView(Gaya.logoSekolah(this@UjianActivity, nama, alamat, 26), LinearLayout.LayoutParams(Gaya.dp(this@UjianActivity, 26), Gaya.dp(this@UjianActivity, 26)))
            addView(TextView(this@UjianActivity).apply {
                text = nama; textSize = 13.5f; setTextColor(Color.WHITE); setTypeface(typeface, android.graphics.Typeface.BOLD)
                isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(Gaya.dp(this@UjianActivity, 8), 0, Gaya.dp(this@UjianActivity, 8), 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(this@UjianActivity).apply {
                text = "⇄ Ganti"; textSize = 12f; setTextColor(Gaya.HIJAU); setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = Gaya.kotak(this@UjianActivity, Color.WHITE, sudut = 20)
                setPadding(Gaya.dp(this@UjianActivity, 10), Gaya.dp(this@UjianActivity, 4), Gaya.dp(this@UjianActivity, 10), Gaya.dp(this@UjianActivity, 4))
                setOnClickListener { gantiSekolah() }
            })
        }
    }

    /** Ganti sekolah: hanya saat tidak ujian; siswa keluar dari akun lalu memilih sekolah lagi. */
    private fun gantiSekolah() {
        if (sedangUjian) { Toast.makeText(this, "Selesaikan ujian dulu sebelum ganti sekolah.", Toast.LENGTH_LONG).show(); return }
        AlertDialog.Builder(this)
            .setTitle("Ganti sekolah?")
            .setMessage("Kamu akan keluar dari akun ${Pengaturan.namaSekolah(this) ?: host}, lalu memilih sekolah lain.")
            .setPositiveButton("Ya, ganti") { _, _ ->
                if (sedangUjian) return@setPositiveButton
                startActivity(Intent(this, PilihSekolahActivity::class.java).putExtra("ganti", true)); finish()
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun tanyaKeluar() {
        AlertDialog.Builder(this)
            .setItems(arrayOf("Muat ulang", "Ganti sekolah", "Tutup aplikasi")) { _, i ->
                when (i) {
                    0 -> web.reload()
                    1 -> gantiSekolah()
                    2 -> finish()
                }
            }.show()
    }

    // ── Mulai / selesai ujian ──────────────────────────────────────────
    private fun mulai(data: JSONObject) {
        ujian = data
        if (sedangUjian) return
        sedangUjian = true
        bilah.visibility = View.GONE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        layarPenuh(true)
        sembunyikanMengambang(true)
        dialogSistem = true
        web.evaluateJavascript("window.__cuDialog=Date.now()", null)          // halaman: abaikan hilang fokus karena dialog izin
        try { startLockTask() } catch (_: Exception) {}       // Android menampilkan "Sematkan aplikasi?"
        kirimRiwayat()                                         // aplikasi sempat ditutup saat keluar → kirim riwayatnya sekarang
        // Ujian dibuka (pertama kali, atau aplikasi ditutup lalu dibuka lagi): selalu minta izin rekam layar baru
        ulangRekam("Izinkan rekam layar untuk memulai / melanjutkan ujian.")
        web.postDelayed({ dialogSistem = false }, 4000)
        web.removeCallbacks(pantau); web.postDelayed(pantau, 6000)   // jaga-jaga bila dialog tidak menjeda aplikasi
    }

    private fun mintaIzinRekam() {
        if (RekamLayarService.berjalan) { cekRekam(); return }   // izin baru akan mematikan rekaman yang sedang jalan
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
        if (::bilah.isInitialized) bilah.visibility = View.VISIBLE
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        layarPenuh(false)
        sembunyikanMengambang(false)
        web.removeCallbacks(fokusHilang)
        web.removeCallbacks(pantau)
        tutup.visibility = View.GONE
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
        /** Android 13+: aplikasi dari luar Play Store perlu "Izinkan setelan terbatas" dulu. */
        const val LANGKAH_PENGGUNAAN =
            "Langkah 1 — Info aplikasi: tekan ⋮ (pojok kanan atas) → \"Izinkan setelan terbatas\" → masukkan PIN/sidik jari HP. " +
            "(Kalau ⋮ tidak ada, lewati langkah ini.)\n" +
            "Langkah 2 — Akses penggunaan: pilih Cendekia Ujian → nyalakan \"Perbolehkan izin\".\n" +
            "Lalu tekan Kembali sampai ke aplikasi ujian."
        private val IZIN = listOf("/cendekia-ujian", "/ujian/jadwal-anak", "/cbt", "/login", "/logout",
            "/forgot-password", "/reset-password", "/password", "/sso", "/two-factor-challenge")
    }
}
