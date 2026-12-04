package net.cendekiaa.ujian

import android.content.Context

/** Penyimpanan kecil: sekolah yang dipilih. */
object Pengaturan {
    private const val NAMA = "cendekia_ujian"

    fun alamat(c: Context): String? = c.getSharedPreferences(NAMA, Context.MODE_PRIVATE).getString("alamat", null)
    fun namaSekolah(c: Context): String? = c.getSharedPreferences(NAMA, Context.MODE_PRIVATE).getString("nama", null)

    fun simpan(c: Context, nama: String, alamat: String) {
        c.getSharedPreferences(NAMA, Context.MODE_PRIVATE).edit()
            .putString("nama", nama).putString("alamat", alamat.trimEnd('/')).apply()
    }

    fun hapus(c: Context) {
        c.getSharedPreferences(NAMA, Context.MODE_PRIVATE).edit().clear().apply()
    }

    /** Penanda di User-Agent: server Cendekia ONE mengenali aplikasi dari sini. */
    const val PENANDA_UA = "CendekiaUjian/1.0"
}
