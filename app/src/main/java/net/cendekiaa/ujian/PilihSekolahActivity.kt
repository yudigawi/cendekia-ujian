package net.cendekiaa.ujian

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Layar pertama: siswa memilih sekolahnya (sekali saja, tersimpan). */
class PilihSekolahActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ganti = intent.getBooleanExtra("ganti", false)
        if (!ganti && Pengaturan.alamat(this) != null) { bukaUjian(); return }
        tampilkan()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun kotak(warna: Int, garis: Int = Color.TRANSPARENT) = GradientDrawable().apply {
        cornerRadius = dp(14).toFloat(); setColor(warna); if (garis != Color.TRANSPARENT) setStroke(dp(1), garis)
    }

    private fun tampilkan() {
        val isi = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(36), dp(22), dp(28)) }
        isi.addView(TextView(this).apply {
            text = "Cendekia Ujian"; textSize = 26f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.parseColor("#0B3B8C"))
        })
        isi.addView(TextView(this).apply {
            text = "Ketik alamat web sekolahmu. Cukup sekali, nanti tersimpan."; textSize = 15f
            setTextColor(Color.parseColor("#475569")); setPadding(0, dp(6), 0, dp(14))
        })
        val kolom = EditText(this).apply {
            hint = "contoh: smpitarafah.cendekiaa.net"; inputType = InputType.TYPE_TEXT_VARIATION_URI; isSingleLine = true
        }
        isi.addView(kolom)
        isi.addView(Button(this).apply {
            text = "Sambungkan"; setTextColor(Color.WHITE); background = kotak(Color.parseColor("#0B3B8C"))
            layoutParams = LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(10) }
            setOnClickListener {
                var a = kolom.text.toString().trim().lowercase().removeSuffix("/")
                if (a.isEmpty()) return@setOnClickListener
                if (!a.startsWith("http")) a = "https://$a"
                val host = Uri.parse(a).host
                if (host.isNullOrBlank() || !host.contains('.')) {
                    Toast.makeText(this@PilihSekolahActivity, "Alamat belum benar", Toast.LENGTH_SHORT).show(); return@setOnClickListener
                }
                cekSambung(host, "https://$host")
            }
        })

        val daftar = daftarSekolah()
        if (daftar.isNotEmpty()) {
            isi.addView(TextView(this).apply {
                text = "atau pilih:"; textSize = 14f; setTextColor(Color.parseColor("#475569")); setPadding(0, dp(22), 0, dp(8))
            })
            for ((nama, alamat) in daftar) {
                isi.addView(TextView(this).apply {
                    text = "$nama\n${Uri.parse(alamat).host ?: alamat}"; textSize = 16f; setTextColor(Color.parseColor("#0F172A"))
                    background = kotak(Color.parseColor("#F1F5F9"), Color.parseColor("#E2E8F0"))
                    setPadding(dp(16), dp(14), dp(16), dp(14))
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                    setOnClickListener { cekSambung(nama, alamat) }
                })
            }
        }
        isi.addView(TextView(this).apply {
            text = "Guru memantau ujian dari Cendekia ONE seperti biasa."; textSize = 12f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#94A3B8")); setPadding(0, dp(28), 0, 0)
        })
        setContentView(ScrollView(this).apply { addView(isi); isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER })
    }

    /** Cek alamat ke server (/cendekia-ujian/info) lalu beri tahu: tersambung ke sekolah mana. */
    private fun cekSambung(namaAwal: String, alamat: String) {
        val tunggu = AlertDialog.Builder(this).setMessage("Menyambungkan ke ${Uri.parse(alamat).host}…").setCancelable(false).show()
        Thread {
            var hasil: Pair<Int, String?>   // 1 = Cendekia ONE (nama), 2 = web ada tapi belum dikenali, 0 = tidak tersambung
            try {
                val c = (URL("$alamat/cendekia-ujian/info").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000; readTimeout = 8000; setRequestProperty("Accept", "application/json")
                }
                val kode = c.responseCode
                val teks = if (kode == 200) c.inputStream.bufferedReader().use { it.readText() } else ""
                c.disconnect()
                hasil = try {
                    val o = JSONObject(teks)
                    if (o.optString("aplikasi") == "cendekia-one") 1 to o.optString("nama").ifBlank { namaAwal } else 2 to null
                } catch (e: Exception) { 2 to null }
            } catch (e: Exception) { hasil = 0 to null }
            runOnUiThread {
                tunggu.dismiss()
                when (hasil.first) {
                    1 -> AlertDialog.Builder(this)
                        .setTitle("Tersambung ✓")
                        .setMessage("${hasil.second}\n${Uri.parse(alamat).host}")
                        .setPositiveButton("Masuk") { _, _ -> pilih(hasil.second ?: namaAwal, alamat) }
                        .setNegativeButton("Bukan sekolahku", null).show()
                    2 -> AlertDialog.Builder(this)
                        .setTitle("Belum dikenali")
                        .setMessage("Web ${Uri.parse(alamat).host} terbuka, tetapi belum dikenali sebagai Cendekia ONE (mungkin belum diperbarui). Tetap lanjut?")
                        .setPositiveButton("Tetap lanjut") { _, _ -> pilih(namaAwal, alamat) }
                        .setNegativeButton("Periksa alamat", null).show()
                    else -> AlertDialog.Builder(this)
                        .setTitle("Tidak tersambung")
                        .setMessage("Periksa internet dan alamat web sekolah, lalu coba lagi.")
                        .setPositiveButton("OK", null).show()
                }
            }
        }.start()
    }

    private fun daftarSekolah(): List<Pair<String, String>> = try {
        val arr = JSONArray(assets.open("sekolah.json").bufferedReader().use { it.readText() })
        (0 until arr.length()).map { arr.getJSONObject(it).let { o -> o.getString("nama") to o.getString("alamat") } }
    } catch (e: Exception) { emptyList() }

    private fun pilih(nama: String, alamat: String) {
        Pengaturan.simpan(this, nama, alamat)
        bukaUjian()
    }

    private fun bukaUjian() {
        startActivity(Intent(this, UjianActivity::class.java))
        finish()
    }
}
