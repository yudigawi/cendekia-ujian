# Cendekia Ujian (Android)

Satu aplikasi untuk semua sekolah. Saat pertama dibuka, siswa memilih sekolahnya. Guru tetap memantau dari Cendekia ONE (Awasi dan Hasil pengecekan).

Cara kerjanya:

- Aplikasi membuka web Cendekia ONE sekolah dan menandai dirinya ke server.
- Saat siswa mulai mengerjakan ujian yang diberi centang **Wajib pakai aplikasi**:
  - HP disematkan ke aplikasi.
  - Siswa diminta izin rekam layar.
- Layar **hanya direkam bila siswa keluar dari aplikasi**: satu foto tiap 2 detik, dikirim ke server sekolah, dan disimpan 30 hari.
- Selama siswa ada di aplikasi, tidak ada yang direkam.
- Pengguna iPhone tetap boleh ujian lewat browser.

## 1. Buat repo dan push

1. Di GitHub, buat repo baru **private** bernama `cendekia-ujian` (kosong, tanpa README).
2. Buka folder `D:\laragon\www\cendekia-ujian` di Git GUI, lalu commit semua file dan push ke repo itu (branch `main`).
3. Buka tab **Actions** di repo. Workflow **Build APK** langsung berjalan, sekitar 5–8 menit.

Sebelum kunci tanda tangan dibuat (langkah 2), APK tetap jadi tetapi memakai kunci debug. Itu cukup untuk mencoba.

## 2. Kunci tanda tangan (sekali saja)

Kunci ini membuat APK versi berikutnya bisa dipasang menimpa versi lama. Jangan sampai hilang.

1. Buka repo → **Settings → Secrets and variables → Actions → New repository secret**. Buat dua secret:
   - `KEYSTORE_PASSWORD`: kata sandi buatan Anda sendiri, minimal 8 karakter. Catat di tempat aman. Jangan dikirim ke siapa pun, termasuk ke chat.
   - `KEY_ALIAS`: misalnya `cendekia`.
2. Buka tab **Actions → Buat kunci tanda tangan (sekali saja) → Run workflow**.
3. Setelah selesai, buka hasil run itu dan unduh artefak **keystore-base64**. Ekstrak zip-nya, buka `keystore-base64.txt` dengan Notepad, lalu salin seluruh isinya.
4. Buat secret ketiga, `KEYSTORE_BASE64`, dan tempel isi tadi.
5. Hapus artefak keystore-base64 dari halaman run itu (ikon tempat sampah).
6. Simpan juga `keystore-base64.txt` di flashdisk atau penyimpanan aman sebagai cadangan, lalu hapus dari folder Unduhan.
7. Jalankan ulang **Build APK** (Actions → Build APK → Run workflow). APK sekarang memakai kunci rilis.

## 3. Ambil APK dan bagikan ke siswa

1. Actions → run **Build APK** terbaru → unduh artefak `cendekia-ujian-N`, lalu ekstrak. Isinya `cendekia-ujian.apk`.
2. Taruh file itu di server tiap sekolah: `public/unduh/cendekia-ujian.apk`. Folder `unduh` dibuat kalau belum ada.
3. Setelah itu, siswa yang membuka ujian wajib-aplikasi dari browser akan melihat tombol **Unduh aplikasi**.

Kalau APK ditaruh di tempat lain (misalnya Google Drive), isi pengaturan `cbt_aplikasi_url` dengan tautannya.

Saat memasang, HP siswa akan meminta izin "Instal dari sumber tidak dikenal" untuk browser atau file manager. Izinkan.

## 4. Memilih sekolah (termasuk sekolah baru)

- Saat pertama dibuka, siswa **mengetik alamat web sekolahnya** (misalnya `smpitarafah.cendekiaa.net`) lalu menekan **Sambungkan**.
- Aplikasi mengecek alamat itu ke server dan menampilkan **"Tersambung ✓"** beserta nama sekolah dari pengaturan Cendekia ONE.
- Kalau sekolahnya salah, siswa menekan "Bukan sekolahku". Kalau alamatnya salah atau internet mati, muncul "Tidak tersambung".
- Sekolah baru tidak perlu APK baru. Cukup web Cendekia ONE-nya sudah diperbarui, lalu siswa mengetik alamatnya.
- Mengganti sekolah: di halaman awal tekan tombol kembali → **Ganti sekolah**.
- Di bawah kolom ketik ada pilihan cepat dari `app/src/main/assets/sekolah.json` (boleh ditambah, boleh dikosongkan).

## 5. Di server Cendekia ONE

- Setelah update, jalankan `php artisan migrate`. Perintah ini membuat tabel foto bukti dan kolom "wajib aplikasi".
- Di form ujian (dan halaman paket soal), centang **Wajib pakai aplikasi Cendekia Ujian** untuk ujian yang ingin diamankan.
- Foto bukti tampil di bawah "Alasan siswa" pada Awasi, Cek, dan Hasil pengecekan. Foto lebih dari 30 hari terhapus otomatis.

## Catatan

- Siswa bisa melepas sematan layar dengan tombol khusus HP. Bila ia keluar, layar direkam dan ujian terkunci PIN (Mode Ruang) seperti biasa.
- Android 14 ke atas meminta izin rekam layar setiap kali ujian dimulai. Ini aturan Android.
- Butuh Android 8.0 atau lebih baru.
