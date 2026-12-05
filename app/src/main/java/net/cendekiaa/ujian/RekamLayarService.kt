package net.cendekiaa.ujian

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.webkit.CookieManager
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Siaga selama ujian. Mengambil foto layar tiap 2 detik HANYA bila aplikasi sedang ditinggalkan
 * (siswa membuka aplikasi lain / beranda), lalu mengirimnya ke server sekolah.
 * Saat siswa berada di aplikasi ujian, tidak ada yang direkam.
 */
class RekamLayarService : Service() {

    companion object {
        const val EX_KODE = "kode"; const val EX_DATA = "data"; const val EX_URL = "url"; const val EX_CSRF = "csrf"
        const val EX_PERANGKAT = "perangkat"; const val EX_JUDUL = "judul"; const val EX_UA = "ua"
        private const val KANAL = "ujian"
        private const val JEDA_MS = 1000L          // jarak antarfoto (cek tiap 1 detik)
        private const val TENGGANG_MS = 700L       // abaikan kedipan sangat singkat
        private const val LEBAR = 540              // foto diperkecil agar hemat kuota

        @Volatile var berjalan = false
        @Volatile var diLatarDepan = true
            set(v) { field = v; if (!v) sejakKeluar = SystemClock.elapsedRealtime() }
        @Volatile private var sejakKeluar = 0L
        /** Keadaan rekaman untuk ditampilkan aplikasi saat siswa kembali (alat cek tanpa notifikasi). */
        @Volatile var ringkas = "belum dimulai"
    }

    private var proyeksi: MediaProjection? = null
    private var layar: VirtualDisplay? = null
    private var pembaca: ImageReader? = null
    private lateinit var benang: HandlerThread
    private lateinit var h: Handler
    private val kirim = Executors.newSingleThreadExecutor()
    private var alamatKirim = ""; private var csrf = ""; private var perangkat = ""; private var ua = ""
    private val antre = AtomicInteger(0)   // foto yang belum terkirim

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    private fun ambilIntent(i: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(EX_DATA, Intent::class.java) else i.getParcelableExtra<Intent>(EX_DATA)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || berjalan) return START_NOT_STICKY
        alamatKirim = intent.getStringExtra(EX_URL).orEmpty()
        csrf = intent.getStringExtra(EX_CSRF).orEmpty()
        perangkat = intent.getStringExtra(EX_PERANGKAT).orEmpty()
        ua = intent.getStringExtra(EX_UA).orEmpty()
        val judul = intent.getStringExtra(EX_JUDUL).orEmpty()
        judulUjian = judul

        // Wajib: layanan latar depan sudah berjalan SEBELUM getMediaProjection (Android 14)
        val n = notifikasi(judul)
        if (Build.VERSION.SDK_INT >= 29) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(7, n)

        val kode = intent.getIntExtra(EX_KODE, 0)
        val data: Intent? = ambilIntent(intent)
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        proyeksi = try { data?.let { mpm.getMediaProjection(kode, it) } } catch (_: Exception) { null }
        if (proyeksi == null || alamatKirim.isEmpty()) {
            ringkas = if (proyeksi == null) "gagal mulai: izin rekam tidak berlaku" else "gagal mulai: alamat kirim kosong"
            stopSelf(); return START_NOT_STICKY
        }

        benang = HandlerThread("rekam").apply { start() }
        h = Handler(benang.looper)
        proyeksi!!.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {                        // dihentikan sistem / pengguna
                if (berjalan) ringkas = "rekam dihentikan oleh HP " + (SystemClock.elapsedRealtime() - mulaiPada) / 1000 + " dtk setelah mulai, " +
                    (if (diLatarDepan) "saat di aplikasi ujian" else "saat keluar aplikasi") + " (layar dikunci / berbagi layar dihentikan)"
                stopSelf()
            }
        }, h)

        val m = resources.displayMetrics
        val lebar = LEBAR.coerceAtMost(m.widthPixels)
        val tinggi = (m.heightPixels.toLong() * lebar / m.widthPixels).toInt()
        pembaca = ImageReader.newInstance(lebar, tinggi, PixelFormat.RGBA_8888, 2)
        layar = proyeksi!!.createVirtualDisplay("cendekia-ujian", lebar, tinggi, m.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, pembaca!!.surface, null, h)

        berjalan = true
        mulaiPada = SystemClock.elapsedRealtime()
        ringkas = "aktif"
        h.postDelayed(::detak, JEDA_MS)
        return START_NOT_STICKY
    }

    // Gambar layar terakhir. Layar virtual hanya mengirim gambar baru bila tampilan BERUBAH, jadi gambar
    // pertama setelah siswa keluar (mis. beranda yang lalu diam) harus disimpan, bukan dibuang.
    private var gambar: Bitmap? = null
    private var waktuGambar = 0L          // elapsedRealtime saat gambar diambil
    private var gambarBaru = false
    private var terakhirKirim = 0L
    @Volatile private var jmlKirim = 0
    private var jmlGambar = 0             // gambar layar yang diterima (alat cek)
    private var terakhirNotif = 0L
    @Volatile private var jmlGagal = 0
    @Volatile private var pesanGagal = ""
    private var judulUjian = ""
    private var mulaiPada = 0L

    private fun detak() {
        if (!berjalan) return
        val kini = SystemClock.elapsedRealtime()
        try {
            pembaca?.acquireLatestImage()?.let { img ->
                try {
                    val pl = img.planes[0]
                    val padding = pl.rowStride - pl.pixelStride * img.width
                    val penuh = Bitmap.createBitmap(img.width + padding / pl.pixelStride, img.height, Bitmap.Config.ARGB_8888)
                    penuh.copyPixelsFromBuffer(pl.buffer)
                    val potong = Bitmap.createBitmap(penuh, 0, 0, img.width, img.height)
                    if (potong !== penuh) penuh.recycle()
                    gambar?.recycle()
                    gambar = potong; waktuGambar = kini; gambarBaru = true
                    if (!diLatarDepan) jmlGambar++
                } finally { img.close() }
            }
        } catch (_: Exception) {}

        val keluar = !diLatarDepan && kini - sejakKeluar >= TENGGANG_MS
        val g = gambar
        // Kirim bila: siswa sedang di luar aplikasi, gambarnya diambil SESUDAH keluar,
        // dan gambarnya baru — atau layar diam: kirim ulang paling cepat tiap 10 detik.
        if (keluar && g != null && waktuGambar >= sejakKeluar && antre.get() < 5 && (gambarBaru || kini - terakhirKirim >= 10_000)) {
            try {
                val out = ByteArrayOutputStream()
                g.compress(Bitmap.CompressFormat.JPEG, 55, out)
                val jpg = out.toByteArray(); val waktu = System.currentTimeMillis()
                gambarBaru = false; terakhirKirim = kini
                antre.incrementAndGet()
                kirim.execute { try { unggah(jpg, waktu) } finally { antre.decrementAndGet() } }
            } catch (_: Exception) {}
        }
        // Selama di luar aplikasi: perbarui notifikasi tiap 3 detik (gambar diterima / terkirim / gagal)
        if (keluar && kini - terakhirNotif >= 3000) { terakhirNotif = kini; perbaruiNotif() }
        ringkas = "aktif · gambar $jmlGambar · terkirim $jmlKirim" + (if (jmlGagal > 0) " · gagal $jmlGagal ($pesanGagal)" else "")
        h.postDelayed(::detak, JEDA_MS)
    }

    /** Teks notifikasi juga jadi alat cek: berapa foto terkirim / gagal. */
    private fun perbaruiNotif() {
        val teks = when {
            jmlGagal > 0 && jmlKirim == 0 -> "Foto gagal terkirim ($pesanGagal) · gambar $jmlGambar. Kembali ke aplikasi."
            jmlKirim > 0 -> "Kembali ke aplikasi. $jmlKirim foto layar terekam" + (if (jmlGagal > 0) ", $jmlGagal gagal ($pesanGagal)" else "") + "."
            !diLatarDepan && jmlGambar == 0 -> "Kembali ke aplikasi. (Belum ada gambar layar — saat izin rekam pilih \"Seluruh layar\")"
            else -> "Kembali ke aplikasi. Layar direkam bila kamu keluar."
        }
        try { getSystemService(NotificationManager::class.java).notify(7, notifikasi(judulUjian, teks)) } catch (_: Exception) {}
    }

    /** Kirim multipart: foto + diambil (ms), dengan cookie sesi WebView & token CSRF halaman. */
    private fun unggah(jpg: ByteArray, waktu: Long) {
        val batas = "----cendekia" + System.nanoTime()
        val c = (URL(alamatKirim).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 10000; readTimeout = 15000
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$batas")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("X-Requested-With", "XMLHttpRequest")
            setRequestProperty("X-CSRF-TOKEN", csrf)
            setRequestProperty("X-Cbt-Perangkat", perangkat)
            if (ua.isNotEmpty()) setRequestProperty("User-Agent", ua)
            CookieManager.getInstance().getCookie(alamatKirim)?.let { setRequestProperty("Cookie", it) }
        }
        try {
            c.outputStream.use { o ->
                fun tulis(s: String) = o.write(s.toByteArray())
                tulis("--$batas\r\nContent-Disposition: form-data; name=\"diambil\"\r\n\r\n$waktu\r\n")
                tulis("--$batas\r\nContent-Disposition: form-data; name=\"foto\"; filename=\"layar.jpg\"\r\nContent-Type: image/jpeg\r\n\r\n")
                o.write(jpg)
                tulis("\r\n--$batas--\r\n")
            }
            val kode = c.responseCode
            val isi = (if (kode < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (kode in 200..299 && isi.contains("\"ok\":true")) jmlKirim++
            else { jmlGagal++; pesanGagal = "kode $kode" }
            perbaruiNotif()
            // Server bilang berhenti (ujian selesai / perangkat lain / sesi habis) → hentikan rekaman
            if (kode == 401 || kode == 419 || isi.contains("\"berhenti\":true")) {
                ringkas = "dihentikan server (kode $kode)"; h.post { stopSelf() }
            }
        } catch (_: Exception) {
            jmlGagal++; pesanGagal = "jaringan"; perbaruiNotif()   // foto ini dilewati, foto berikutnya dicoba lagi
        } finally { c.disconnect() }
    }

    private fun notifikasi(judul: String, teks: String = "Kembali ke aplikasi. Layar direkam bila kamu keluar."): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(KANAL, "Ujian berlangsung", NotificationManager.IMPORTANCE_LOW))
        val buka = PendingIntent.getActivity(this, 0, Intent(this, UjianActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, KANAL)
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle(if (judul.isNotBlank()) "Ujian: $judul" else "Ujian berlangsung")
            .setContentText(teks)
            .setContentIntent(buka).setOngoing(true).build()
    }

    override fun onDestroy() {
        if (berjalan && ringkas.startsWith("aktif")) ringkas = "berhenti"
        berjalan = false
        try { layar?.release() } catch (_: Exception) {}
        try { pembaca?.close() } catch (_: Exception) {}
        try { proyeksi?.stop() } catch (_: Exception) {}
        gambar?.recycle(); gambar = null
        if (::benang.isInitialized) benang.quitSafely()
        kirim.shutdown()
        super.onDestroy()
    }
}
