package net.cendekiaa.ujian

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Warna, bentuk, dan logo sekolah (diambil dari web sekolah, disimpan di HP). */
object Gaya {
    val HIJAU = Color.parseColor("#166534")
    val HIJAU_TUA = Color.parseColor("#14532D")
    val EMAS = Color.parseColor("#A16207")
    val TEKS = Color.parseColor("#0F172A")
    val ABU = Color.parseColor("#64748B")
    val GARIS = Color.parseColor("#E2E8F0")

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    fun kotak(c: Context, warna: Int, garis: Int = Color.TRANSPARENT, sudut: Int = 14) = GradientDrawable().apply {
        cornerRadius = dp(c, sudut).toFloat(); setColor(warna); if (garis != Color.TRANSPARENT) setStroke(dp(c, 1), garis)
    }

    fun lingkaran(warna: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(warna) }

    /** Latar kepala halaman: hijau ke emas (warna Cendekia ONE). */
    fun latarKepala() = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(HIJAU_TUA, HIJAU, EMAS))

    /** Baris merek: logo Cendekia ONE + "Cendekia Ujian". */
    fun merek(c: Context): View = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(ImageView(c).apply {
            setImageResource(R.drawable.logo_cendekia); background = kotak(c, Color.WHITE, sudut = 10)
            val p = dp(c, 3); setPadding(p, p, p, p)
        }, LinearLayout.LayoutParams(dp(c, 34), dp(c, 34)))
        addView(TextView(c).apply {
            text = "Cendekia Ujian"; textSize = 18f; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(c, 10), 0, 0, 0)
        })
    }

    /** Lingkaran berisi inisial nama sekolah (sebelum logo termuat). */
    fun inisial(nama: String): String =
        nama.split(' ', '-').filter { it.isNotBlank() && it[0].isLetter() }.take(2).joinToString("") { it[0].uppercase() }.ifBlank { "?" }

    // ── Logo sekolah ─────────────────────────────────────────────
    private fun berkasLogo(c: Context, alamat: String) =
        File(c.filesDir, "logo_" + (Uri.parse(alamat).host ?: "x").replace(Regex("[^a-z0-9.]"), "_") + ".png")

    fun logoTersimpan(c: Context, alamat: String): Bitmap? = try {
        berkasLogo(c, alamat).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
    } catch (_: Exception) { null }

    /** Ambil info sekolah dari /cendekia-ujian/info. Hasil: (nama, alamat logo) atau null. Jalankan di thread latar. */
    fun ambilInfo(alamat: String): Triple<Int, String?, String?> = try {
        val k = (URL("$alamat/cendekia-ujian/info").openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000; readTimeout = 8000; setRequestProperty("Accept", "application/json")
        }
        val kode = k.responseCode
        val teks = if (kode == 200) k.inputStream.bufferedReader().use { it.readText() } else ""
        k.disconnect()
        try {
            val o = JSONObject(teks)
            if (o.optString("aplikasi") == "cendekia-one") Triple(1, o.optString("singkat").ifBlank { o.optString("nama") }, o.optString("logo").ifBlank { null })
            else Triple(2, null, null)
        } catch (_: Exception) { Triple(2, null, null) }
    } catch (_: Exception) { Triple(0, null, null) }

    /** Unduh logo sekolah lalu simpan. Jalankan di thread latar. */
    fun unduhLogo(c: Context, alamat: String, logo: String?): Bitmap? {
        val calon = listOfNotNull(
            logo?.let { if (it.startsWith("http")) it else alamat.trimEnd('/') + "/" + it.trimStart('/') },
            "$alamat/icons/icon-192x192.png"
        )
        for (u in calon) {
            try {
                val k = (URL(u).openConnection() as HttpURLConnection).apply { connectTimeout = 8000; readTimeout = 10000 }
                if (k.responseCode == 200) {
                    val b = k.inputStream.use { BitmapFactory.decodeStream(it) }
                    k.disconnect()
                    if (b != null) {
                        val kecil = Bitmap.createScaledBitmap(b, 192, (192f * b.height / b.width).toInt().coerceAtLeast(1), true)
                        berkasLogo(c, alamat).outputStream().use { kecil.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        return kecil
                    }
                } else k.disconnect()
            } catch (_: Exception) {}
        }
        return null
    }

    /** Logo bulat: tampilkan inisial dulu, lalu logo (dari simpanan atau unduh). */
    fun logoSekolah(c: Context, nama: String, alamat: String, ukuranDp: Int, logo: String? = null): View {
        val wadah = android.widget.FrameLayout(c).apply { background = lingkaran(Color.WHITE) }
        val huruf = TextView(c).apply {
            text = inisial(nama); gravity = Gravity.CENTER; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
            textSize = ukuranDp / 3.2f; background = lingkaran(HIJAU)
        }
        val gambar = ImageView(c).apply { scaleType = ImageView.ScaleType.FIT_CENTER; visibility = View.GONE }
        wadah.addView(huruf, android.widget.FrameLayout.LayoutParams(-1, -1))
        val p = dp(c, (ukuranDp * 0.06).toInt())
        wadah.addView(gambar, android.widget.FrameLayout.LayoutParams(-1, -1).apply { setMargins(p, p, p, p) })
        fun pasang(b: Bitmap?) { if (b != null) { gambar.setImageBitmap(b); gambar.visibility = View.VISIBLE; huruf.visibility = View.GONE } }
        val ada = logoTersimpan(c, alamat)
        if (ada != null) pasang(ada)
        else Thread {
            val l = logo ?: ambilInfo(alamat).third
            val b = unduhLogo(c, alamat, l)
            wadah.post { pasang(b) }
        }.start()
        return wadah
    }
}
