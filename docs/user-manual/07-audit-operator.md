# 7. Audit & Pengguna

## Log audit

Menu **Audit** mencatat setiap tindakan penting pada sistem: kapan, oleh siapa, jenis peristiwa,
entitas terkait, dan rincian.

![Log audit](screenshots/18-audit.png)

| Kolom | Keterangan |
|-------|------------|
| Waktu | waktu peristiwa |
| Kanal | jalur masuk perubahan (lihat tabel di bawah) |
| Aktor | pelaku: username, kode klien API, atau nama aplikasi pengirim *message* Kafka; `system` bila tidak ada pelaku bernama |
| Jenis Event | jenis peristiwa (mis. `INVOICE_ISSUED`, `INVOICE_WRITTEN_OFF`) |
| Entitas | entitas dan id yang terpengaruh |
| Detail | rincian tambahan |

| Kanal | Asal perubahan |
|-------|----------------|
| Layar admin | pengguna yang login, atau halaman lupa kata sandi |
| REST API | klien API dengan *access token* |
| Kafka | *command* dari aplikasi sumber di *topic* kontrak |
| Webhook gateway | pemberitahuan pembayaran dari payment gateway |
| Proses internal | pekerjaan terjadwal aplikasi sendiri |

Pilihan **Semua kanal** di samping kotak pencarian menyaring daftar per kanal. Baris yang dicatat
sebelum kanal direkam menampilkan tanda `—`.

Log audit bersifat hanya-baca dan menjadi jejak tak terbantahkan untuk penerbitan faktur,
hapus buku, pembayaran, dan tindakan lain.

## Pengguna dan hak akses

Menu **Pengguna** mengelola pengguna aplikasi dan hanya tampil bagi pengguna dengan hak Kelola
pengguna. Daftar menampilkan username, email, hak akses, dan status setiap pengguna.

![Daftar pengguna](screenshots/19-operators.png)

### Menambah pengguna

Klik **+ Pengguna Baru**, lalu isi formulir:

| Kolom | Keterangan |
|-------|------------|
| Username | nama pengguna unik untuk login |
| Nama Tampilan | nama lengkap |
| Email | alamat tujuan tautan lupa kata sandi; satu alamat untuk satu pengguna |
| Kata Sandi Sementara | minimal 12 karakter; wajib diganti saat login pertama |
| Hak Akses | centang hak yang diberikan, minimal satu (daftar hak ada di [Pendahuluan](01-pendahuluan-dan-navigasi.md)) |
| Klien API | wajib dipilih untuk hak Kredensial klien API, kosong untuk pengguna lain |

Klik **Buat**. Halaman pengguna tersebut terbuka.

### Mengubah pengguna

Klik **Ubah** pada baris pengguna. Halaman pengguna memuat empat bagian, masing-masing dengan
tombol simpannya sendiri.

![Halaman pengguna](screenshots/19a-operator-detail.png)

- **Hak Akses** — centang atau hapus centang, lalu klik **Simpan Hak Akses**. Perubahan berlaku
  setelah pengguna tersebut login ulang. Hak Kelola pengguna tidak dapat dicabut dari satu-satunya
  pengguna aktif yang memilikinya.
- **Email** — isi atau ganti, lalu klik **Simpan Email**. Pengguna tanpa email tidak dapat
  menggunakan **Lupa kata sandi?**.
- **Kata Sandi Sementara** — isi minimal 12 karakter, lalu klik **Pasang Kata Sandi**. Pengguna wajib
  menggantinya saat login berikutnya.
- **Status** — **Nonaktifkan** mencegah pengguna login tanpa menghapus data dan riwayat auditnya;
  **Aktifkan** mengembalikannya.

### Akun developer

Akun untuk developer aplikasi sumber: hak Kredensial klien API dengan Klien API aplikasinya. Tanpa
hak lain, akun ini setelah login hanya membuka halaman **Kredensial API**: Client ID, status, waktu
penggantian terakhir, dan tombol **Ganti Client Secret**.

Client Secret baru tampil satu kali setelah diganti. Client Secret lama dan semua *access token* yang
sudah terbit langsung tidak berlaku.

Pengguna awal (`ar.admin.username`) dibuat dari konfigurasi saat aplikasi pertama dijalankan, dengan
semua hak kecuali Selesaikan pembayaran tertahan dan Kredensial klien API.
