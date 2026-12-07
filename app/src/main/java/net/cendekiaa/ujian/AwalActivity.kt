package net.cendekiaa.ujian

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.Html
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/** Halaman awal: sekolah terpilih (+ Ganti), tata cara ujian, sanksi, lalu Masuk ujian. */
class AwalActivity : AppCompatActivity() {

    private fun dp(v: Int) = Gaya.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val alamat = Pengaturan.alamat(this)
        if (alamat == null) { startActivity(Intent(this, PilihSekolahActivity::class.java)); finish(); return }
        val nama = Pengaturan.namaSekolah(this) ?: alamat
        window.statusBarColor = Gaya.HIJAU_TUA

        val akar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }

        // Kepala: merek + kartu sekolah dengan tombol Ganti
        akar.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Gaya.latarKepala()
            setPadding(dp(18), dp(20), dp(18), dp(18))
            addView(Gaya.merek(this@AwalActivity))
            addView(LinearLayout(this@AwalActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = Gaya.kotak(this@AwalActivity, Color.argb(40, 255, 255, 255))
                setPadding(dp(10), dp(10), dp(10), dp(10))
                addView(Gaya.logoSekolah(this@AwalActivity, nama, alamat, 44), LinearLayout.LayoutParams(dp(44), dp(44)))
                addView(LinearLayout(this@AwalActivity).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, dp(8), 0)
                    addView(TextView(this@AwalActivity).apply { text = nama; textSize = 15.5f; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD) })
                    addView(TextView(this@AwalActivity).apply { text = "sekolah terpilih"; textSize = 11.5f; setTextColor(Color.parseColor("#D1FAE5")) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(TextView(this@AwalActivity).apply {
                    text = "⇄ Ganti"; textSize = 12.5f; setTextColor(Gaya.HIJAU); setTypeface(typeface, Typeface.BOLD)
                    background = Gaya.kotak(this@AwalActivity, Color.WHITE, sudut = 20); setPadding(dp(12), dp(6), dp(12), dp(6))
                    setOnClickListener {
                        startActivity(Intent(this@AwalActivity, PilihSekolahActivity::class.java).putExtra("ganti", true)); finish()
                    }
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        })

        // Isi: tata cara & sanksi
        val isi = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(12)) }
        isi.addView(kartu("📋  Tata cara ujian", Color.parseColor("#F8FAFC"), Gaya.GARIS, Gaya.TEKS, listOf(
            "Masuk dengan <b>akun siswa</b>, buka ujian, lalu masukkan <b>PIN dari pengawas</b>.",
            "Izinkan <b>rekam layar</b> (pilih \"Seluruh layar\") — wajib sebelum soal terbuka.",
            "Aplikasi otomatis <b>disematkan</b>. Tekan <b>Sematkan</b> bila diminta, dan jangan keluar sampai selesai.",
            "Bila sudah selesai, tekan <b>Kumpulkan</b>."
        ), bernomor = true))
        isi.addView(kartu("⚠️  Sanksi pelanggaran", Color.parseColor("#FFF7ED"), Color.parseColor("#FED7AA"), Color.parseColor("#9A3412"), listOf(
            "Keluar aplikasi, melepas sematan, atau menghentikan rekam layar → <b>ujian terkunci</b> dan perlu PIN pengawas untuk lanjut.",
            "Kejadian, alasanmu, foto layar, dan <b>riwayat aplikasi</b> yang dibuka tercatat dan dilihat guru.",
            "Guru dapat <b>memotong nilai</b> atau <b>menghentikan ujian</b>."
        ), bernomor = false))
        isi.addView(TextView(this).apply {
            text = "📌  Saat ujian dimulai, Android menampilkan \"Sematkan aplikasi?\" — tekan Sematkan. Tombol bawah & notifikasi disembunyikan selama ujian."
            textSize = 12.5f; setTextColor(Color.parseColor("#1E3A8A")); setLineSpacing(0f, 1.15f)
            background = Gaya.kotak(this@AwalActivity, Color.parseColor("#EFF6FF"), Color.parseColor("#BFDBFE"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        akar.addView(ScrollView(this).apply { addView(isi); overScrollMode = View.OVER_SCROLL_NEVER }, LinearLayout.LayoutParams(-1, 0, 1f))

        // Kaki: centang + tombol masuk
        val tombol = Button(this).apply {
            text = "Masuk ujian"; textSize = 16f; isAllCaps = false; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
            background = Gaya.kotak(this@AwalActivity, Color.parseColor("#94A3B8")); isEnabled = false
            setOnClickListener { startActivity(Intent(this@AwalActivity, UjianActivity::class.java)); finish() }
        }
        val centang = CheckBox(this).apply {
            text = "Saya sudah membaca dan siap mengikuti aturan ujian."; textSize = 13f; setTextColor(Color.parseColor("#334155"))
            buttonTintList = android.content.res.ColorStateList.valueOf(Gaya.HIJAU)
            setOnCheckedChangeListener { _, c ->
                tombol.isEnabled = c
                tombol.background = Gaya.kotak(this@AwalActivity, if (c) Gaya.HIJAU else Color.parseColor("#94A3B8"))
            }
        }
        akar.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(16))
            setBackgroundColor(Color.WHITE); elevation = dp(6).toFloat()
            addView(centang)
            addView(tombol, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(6) })
        })
        setContentView(akar)
    }

    private fun kartu(judul: String, latar: Int, garis: Int, warnaJudul: Int, butir: List<String>, bernomor: Boolean): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Gaya.kotak(this@AwalActivity, latar, garis)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
            addView(TextView(this@AwalActivity).apply { text = judul; textSize = 15f; setTextColor(warnaJudul); setTypeface(typeface, Typeface.BOLD) })
            butir.forEachIndexed { i, t ->
                addView(LinearLayout(this@AwalActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(7), 0, 0)
                    addView(TextView(this@AwalActivity).apply {
                        text = if (bernomor) "${i + 1}." else "•"; textSize = 13.5f; setTextColor(warnaJudul); setTypeface(typeface, Typeface.BOLD)
                    }, LinearLayout.LayoutParams(dp(20), -2))
                    addView(TextView(this@AwalActivity).apply {
                        text = Html.fromHtml(t, Html.FROM_HTML_MODE_LEGACY); textSize = 13.5f; setTextColor(Color.parseColor("#334155"))
                        setLineSpacing(0f, 1.15f)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                })
            }
        }
}
