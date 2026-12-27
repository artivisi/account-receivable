# 7. Audit & Operator

## Log audit

Menu **Audit** mencatat setiap tindakan penting pada sistem: kapan, oleh siapa, jenis peristiwa,
entitas terkait, dan rincian.

![Log audit](screenshots/18-audit.png)

| Kolom | Keterangan |
|-------|------------|
| When | waktu peristiwa |
| Actor | pengguna pelaku |
| Event | jenis peristiwa (mis. `INVOICE_ISSUED`, `INVOICE_WRITTEN_OFF`) |
| Entity | entitas dan id yang terpengaruh |
| Detail | rincian tambahan |

Log audit bersifat hanya-baca dan menjadi jejak tak terbantahkan untuk penerbitan faktur,
hapus buku, pembayaran, dan tindakan lain.

## Operator (manajemen pengguna)

Menu **Operators** (khusus peran **ADMIN**) mengelola pengguna aplikasi.

![Manajemen operator](screenshots/19-operators.png)

### Menambah operator

Isi formulir di bagian atas:

| Kolom | Keterangan |
|-------|------------|
| Username | nama pengguna unik untuk login |
| Nama Tampilan | nama tampilan |
| Role | `ADMIN`, `OPERATOR`, `VIEWER` (baca saja), atau `DEVELOPER` |
| Klien API | hanya untuk role `DEVELOPER`: aplikasi yang kredensialnya dikelola pengguna ini |
| Email | alamat tujuan tautan lupa kata sandi; satu alamat untuk satu pengguna |
| Kata Sandi | kata sandi awal, minimal 12 karakter; wajib diganti saat login pertama |

Klik **Buat**. Pengguna baru muncul di tabel.

### Akun developer

Akun dengan role `DEVELOPER` untuk developer aplikasi sumber. Setelah login, akun ini hanya membuka
halaman **Kredensial API**: Client ID, status, waktu penggantian terakhir, dan tombol **Ganti Client
Secret** untuk Klien API yang dipilih saat akun dibuat. Menu lain tidak dapat dibuka.

Client Secret baru tampil satu kali setelah diganti. Client Secret lama dan semua *access token* yang
sudah terbit langsung tidak berlaku.

### Mengubah email

Kolom **Email** pada setiap baris dapat diisi atau diganti, lalu klik **Simpan**. Pengguna dengan kolom
email kosong tidak dapat menggunakan **Lupa kata sandi?**.

### Reset kata sandi oleh ADMIN

Isi kata sandi sementara (minimal 12 karakter) pada kolom **Reset Kata Sandi** di baris pengguna, lalu klik **Reset**.
Pengguna wajib menggantinya saat login berikutnya.

### Mengaktifkan / menonaktifkan

Kolom **Enabled** menampilkan status akun. Tombol **Disable/Enable** pada setiap baris mengubah
status: pengguna yang dinonaktifkan tidak dapat login, tanpa perlu menghapus akunnya. Pengguna admin
awal (`admin`) berasal dari konfigurasi dan selalu ada saat aplikasi pertama dijalankan.
</content>
