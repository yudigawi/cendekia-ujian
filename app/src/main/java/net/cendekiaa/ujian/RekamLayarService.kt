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
        private const val JEDA_MS = 2000L          // jarak antarfoto
        private const val TENGGANG_MS = 1500L      // abaikan jeda singkat (dialog izin, tarik notifikasi sebentar)
        private const val LEBAR = 540              // foto diperkecil agar hemat kuota

        @Volatile var berjalan = false
        @Volatile var diLatarDepan = true
            set(v) { field = v; if (!v) sejakKeluar = SystemClock.elapsedRealtime() }
        @Volatile private var sejakKeluar = 0L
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

        // Wajib: layanan latar depan sudah berjalan SEBELUM getMediaProjection (Android 14)
        val n = notifikasi(judul)
        if (Build.VERSION.SDK_INT >= 29) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(7, n)

        val kode = intent.getIntExtra(EX_KODE, 0)
        val data: Intent? = ambilIntent(intent)
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        proyeksi = try { data?.let { mpm.getMediaProjection(kode, it) } } catch (_: Exception) { null }
        if (proyeksi == null || alamatKirim.isEmpty()) { stopSelf(); return START_NOT_STICKY }

        benang = HandlerThread("rekam").apply { start() }
        h = Handler(benang.looper)
        proyeksi!!.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }          // dihentikan sistem / pengguna
        }, h)

        val m = resources.displayMetrics
        val lebar = LEBAR.coerceAtMost(m.widthPixels)
        val tinggi = (m.heightPixels.toLong() * lebar / m.widthPixels).toInt()
        pembaca = ImageReader.newInstance(lebar, tinggi, PixelFormat.RGBA_8888, 2)
        layar = proyeksi!!.createVirtualDisplay("cendekia-ujian", lebar, tinggi, m.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, pembaca!!.surface, null, h)

        berjalan = true
        h.postDelayed(::detak, JEDA_MS)
        return START_NOT_STICKY
    }

    private fun detak() {
        if (!berjalan) return
        val keluar = !diLatarDepan && SystemClock.elapsedRealtime() - sejakKeluar >= TENGGANG_MS
        val img = try { pembaca?.acquireLatestImage() } catch (_: Exception) { null }
        if (img != null) {
            try {
                if (keluar && antre.get() < 5) {
                    val pl = img.planes[0]
                    val padding = pl.rowStride - pl.pixelStride * img.width
                    val bmp = Bitmap.createBitmap(img.width + padding / pl.pixelStride, img.height, Bitmap.Config.ARGB_8888)
                    bmp.copyPixelsFromBuffer(pl.buffer)
                    val potong = Bitmap.createBitmap(bmp, 0, 0, img.width, img.height)
                    val out = ByteArrayOutputStream()
                    potong.compress(Bitmap.CompressFormat.JPEG, 55, out)
                    bmp.recycle(); potong.recycle()
                    val jpg = out.toByteArray(); val waktu = System.currentTimeMillis()
                    antre.incrementAndGet()
                    kirim.execute { try { unggah(jpg, waktu) } finally { antre.decrementAndGet() } }
                }
            } catch (_: Exception) {
            } finally { img.close() }
        }
        h.postDelayed(::detak, JEDA_MS)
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
            // Server bilang berhenti (ujian selesai / perangkat lain / sesi habis) → hentikan rekaman
            if (kode == 401 || kode == 419 || isi.contains("\"berhenti\":true")) h.post { stopSelf() }
        } catch (_: Exception) {
            // jaringan putus: foto ini dilewati, foto berikutnya dicoba lagi
        } finally { c.disconnect() }
    }

    private fun notifikasi(judul: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(KANAL, "Ujian berlangsung", NotificationManager.IMPORTANCE_LOW))
        val buka = PendingIntent.getActivity(this, 0, Intent(this, UjianActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, KANAL)
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle(if (judul.isNotBlank()) "Ujian: $judul" else "Ujian berlangsung")
            .setContentText("Kembali ke aplikasi. Layar direkam bila kamu keluar.")
            .setContentIntent(buka).setOngoing(true).build()
    }

    override fun onDestroy() {
        berjalan = false
        try { layar?.release() } catch (_: Exception) {}
        try { pembaca?.close() } catch (_: Exception) {}
        try { proyeksi?.stop() } catch (_: Exception) {}
        if (::benang.isInitialized) benang.quitSafely()
        kirim.shutdown()
        super.onDestroy()
    }
}
