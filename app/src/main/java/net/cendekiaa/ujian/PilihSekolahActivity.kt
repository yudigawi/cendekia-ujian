package net.cendekiaa.ujian

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray

/**
 * Layar pilih sekolah: siswa cukup mengetik NAMA sekolah → muncul nama & logo sekolah.
 * Dibuka saat pertama kali, atau dari tombol "Ganti sekolah" (extra "ganti").
 */
class PilihSekolahActivity : AppCompatActivity() {

    private lateinit var daftarWadah: LinearLayout
    private var semua: List<Pair<String, String>> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ganti = intent.getBooleanExtra("ganti", false)
        if (!ganti && Pengaturan.alamat(this) != null) { bukaAwal(); return }
        semua = daftarSekolah()
        tampilkan(ganti)
    }

    private fun dp(v: Int) = Gaya.dp(this, v)

    private fun tampilkan(ganti: Boolean) {
        window.statusBarColor = Gaya.HIJAU_TUA
        val akar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }

        // Kepala: merek + penjelasan singkat
        akar.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Gaya.latarKepala()
            setPadding(dp(20), dp(22), dp(20), dp(22))
            addView(Gaya.merek(this@PilihSekolahActivity))
            addView(TextView(this@PilihSekolahActivity).apply {
                text = if (ganti) "Ganti sekolah: cari sekolahmu dengan mengetik namanya."
                       else "Cari sekolahmu. Cukup ketik namanya — tidak perlu alamat web."
                textSize = 14f; setTextColor(Color.parseColor("#E7F5EC")); setPadding(0, dp(10), 0, 0); setLineSpacing(0f, 1.15f)
            })
        })

        val isi = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(16), dp(18), dp(24)) }
        val cari = EditText(this).apply {
            hint = "🔍  Ketik nama sekolah…"; textSize = 16f; isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = Gaya.kotak(this@PilihSekolahActivity, Color.WHITE, Gaya.HIJAU)
            setPadding(dp(16), dp(14), dp(16), dp(14)); setTextColor(Gaya.TEKS)
        }
        isi.addView(cari, LinearLayout.LayoutParams(-1, -2))
        daftarWadah = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        isi.addView(daftarWadah)
        isi.addView(TextView(this).apply {
            text = "Sekolahmu tidak ada?  Pakai alamat web"; textSize = 13.5f; gravity = Gravity.CENTER
            setTextColor(Gaya.HIJAU); setTypeface(typeface, Typeface.BOLD); setPadding(0, dp(18), 0, dp(6))
            setOnClickListener { pakaiAlamat() }
        })
        if (ganti && Pengaturan.alamat(this) != null) isi.addView(TextView(this).apply {
            text = "Batal, tetap di ${Pengaturan.namaSekolah(this@PilihSekolahActivity) ?: "sekolah sekarang"}"
            textSize = 13f; gravity = Gravity.CENTER; setTextColor(Gaya.ABU); setPadding(0, dp(10), 0, 0)
            setOnClickListener { bukaAwal() }
        })
        isi.addView(TextView(this).apply {
            text = "Guru memantau ujian dari Cendekia ONE seperti biasa."; textSize = 12f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#94A3B8")); setPadding(0, dp(22), 0, 0)
        })
        akar.addView(ScrollView(this).apply { addView(isi); isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER },
            LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(akar)

        cari.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { isiDaftar(s?.toString().orEmpty()) }
        })
        isiDaftar("")
    }

    /** Tampilkan sekolah yang cocok dengan kata kunci (nama atau alamat). */
    private fun isiDaftar(kata: String) {
        daftarWadah.removeAllViews()
        val k = kata.trim().lowercase()
        val cocok = if (k.isEmpty()) semua else semua.filter { (n, a) ->
            k.split(' ').filter { it.isNotBlank() }.all { n.lowercase().contains(it) || (Uri.parse(a).host ?: "").contains(it) }
        }
        daftarWadah.addView(TextView(this).apply {
            text = when { k.isEmpty() -> "DAFTAR SEKOLAH"; cocok.isEmpty() -> "TIDAK DITEMUKAN"; else -> "HASIL PENCARIAN" }
            textSize = 11.5f; setTextColor(Gaya.ABU); setTypeface(typeface, Typeface.BOLD); letterSpacing = 0.05f
            setPadding(0, dp(18), 0, dp(8))
        })
        if (cocok.isEmpty()) {
            daftarWadah.addView(TextView(this).apply {
                text = "Coba kata lain, mis. \"nurul\" atau \"arafah\". Bila sekolahmu belum ada di daftar, pakai alamat web di bawah."
                textSize = 13.5f; setTextColor(Gaya.ABU); setLineSpacing(0f, 1.15f)
            })
        }
        for ((nama, alamat) in cocok) daftarWadah.addView(barisSekolah(nama, alamat, cocok.size == 1 && k.isNotEmpty()))
    }

    private fun barisSekolah(nama: String, alamat: String, sorot: Boolean): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = Gaya.kotak(this@PilihSekolahActivity,
            if (sorot) Color.parseColor("#F0FDF4") else Color.WHITE, if (sorot) Color.parseColor("#16A34A") else Gaya.GARIS)
        setPadding(dp(12), dp(12), dp(12), dp(12))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        addView(Gaya.logoSekolah(this@PilihSekolahActivity, nama, alamat, 46), LinearLayout.LayoutParams(dp(46), dp(46)))
        addView(LinearLayout(this@PilihSekolahActivity).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0)
            addView(TextView(this@PilihSekolahActivity).apply { text = nama; textSize = 15.5f; setTextColor(Gaya.TEKS); setTypeface(typeface, Typeface.BOLD) })
            addView(TextView(this@PilihSekolahActivity).apply { text = Uri.parse(alamat).host ?: alamat; textSize = 12f; setTextColor(Gaya.ABU) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(TextView(this@PilihSekolahActivity).apply { text = "›"; textSize = 24f; setTextColor(Gaya.HIJAU) })
        setOnClickListener { cekSambung(nama, alamat) }
    }

    /** Cadangan: ketik alamat web sekolah (sekolah yang belum ada di daftar). */
    private fun pakaiAlamat() {
        val kolom = EditText(this).apply {
            hint = "contoh: namasekolah.cendekiaa.net"; inputType = InputType.TYPE_TEXT_VARIATION_URI; isSingleLine = true
        }
        val bungkus = LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(kolom, LinearLayout.LayoutParams(-1, -2)) }
        AlertDialog.Builder(this).setTitle("Alamat web sekolah").setView(bungkus)
            .setPositiveButton("Sambungkan") { _, _ ->
                var a = kolom.text.toString().trim().lowercase().removeSuffix("/")
                if (a.isEmpty()) return@setPositiveButton
                if (!a.startsWith("http")) a = "https://$a"
                val host = Uri.parse(a).host
                if (host.isNullOrBlank() || !host.contains('.')) { Toast.makeText(this, "Alamat belum benar", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                cekSambung(host, "https://$host")
            }
            .setNegativeButton("Batal", null).show()
    }

    /** Cek ke server sekolah, lalu tampilkan konfirmasi berisi logo besar & nama sekolah. */
    private fun cekSambung(namaAwal: String, alamat: String) {
        val tunggu = AlertDialog.Builder(this).setMessage("Menyambungkan ke ${Uri.parse(alamat).host}…").setCancelable(false).show()
        Thread {
            val (hasil, namaServer, logo) = Gaya.ambilInfo(alamat)
            if (hasil == 1 && Gaya.logoTersimpan(this, alamat) == null) Gaya.unduhLogo(this, alamat, logo)
            runOnUiThread {
                tunggu.dismiss()
                when (hasil) {
                    1 -> konfirmasi(namaServer ?: namaAwal, alamat, logo)
                    2 -> AlertDialog.Builder(this)
                        .setTitle("Belum dikenali")
                        .setMessage("Web ${Uri.parse(alamat).host} terbuka, tetapi belum dikenali sebagai Cendekia ONE (mungkin belum diperbarui). Tetap lanjut?")
                        .setPositiveButton("Tetap lanjut") { _, _ -> pilih(namaAwal, alamat) }
                        .setNegativeButton("Periksa lagi", null).show()
                    else -> AlertDialog.Builder(this)
                        .setTitle("Tidak tersambung")
                        .setMessage("Periksa internet, lalu coba lagi.")
                        .setPositiveButton("OK", null).show()
                }
            }
        }.start()
    }

    private fun konfirmasi(nama: String, alamat: String, logo: String?) {
        val v = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(26), dp(24), dp(8))
            addView(Gaya.logoSekolah(this@PilihSekolahActivity, nama, alamat, 110, logo), LinearLayout.LayoutParams(dp(110), dp(110)))
            addView(TextView(this@PilihSekolahActivity).apply {
                text = "✓ Tersambung"; textSize = 12.5f; setTextColor(Color.parseColor("#15803D")); setTypeface(typeface, Typeface.BOLD)
                background = Gaya.kotak(this@PilihSekolahActivity, Color.parseColor("#DCFCE7"), sudut = 20)
                setPadding(dp(12), dp(4), dp(12), dp(4))
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16) })
            addView(TextView(this@PilihSekolahActivity).apply {
                text = nama; textSize = 20f; setTextColor(Gaya.TEKS); setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, 0)
            })
            addView(TextView(this@PilihSekolahActivity).apply {
                text = "${Uri.parse(alamat).host}\nBenar ini sekolahmu?"; textSize = 13.5f; setTextColor(Gaya.ABU); gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, 0)
            })
        }
        AlertDialog.Builder(this).setView(v)
            .setPositiveButton("Ya, ini sekolahku") { _, _ -> pilih(nama, alamat) }
            .setNegativeButton("Bukan, cari lagi", null).show()
    }

    private fun daftarSekolah(): List<Pair<String, String>> = try {
        val arr = JSONArray(assets.open("sekolah.json").bufferedReader().use { it.readText() })
        (0 until arr.length()).map { arr.getJSONObject(it).let { o -> o.getString("nama") to o.getString("alamat") } }
    } catch (e: Exception) { emptyList() }

    private fun pilih(nama: String, alamat: String) {
        val lama = Pengaturan.alamat(this)
        Pengaturan.simpan(this, nama, alamat)
        if (lama != null && lama.trimEnd('/') != alamat.trimEnd('/')) {
            // Pindah sekolah: keluar dari akun sekolah lama
            CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush(); bukaAwal() }
        } else bukaAwal()
    }

    private fun bukaAwal() {
        startActivity(Intent(this, AwalActivity::class.java))
        finish()
    }

}
