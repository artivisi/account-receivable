# 1. Pendahuluan & Navigasi

## Masuk (login)

Buka `/login`, isi **Username** dan **Kata Sandi**, lalu klik **Masuk**.

![Halaman login](screenshots/01-login.png)

Pengguna admin awal dibuat otomatis saat aplikasi pertama kali dijalankan, dari konfigurasi
`ar.admin.username` / `ar.admin.password`. Pengguna tambahan dikelola di menu
[Pengguna](07-audit-operator.md) oleh pengguna dengan hak Kelola pengguna.

Jika username atau kata sandi salah, muncul pesan "Username atau kata sandi salah." Setelah logout,
tampil pemberitahuan "Sesi sudah diakhiri."

### Lupa kata sandi

1. Klik **Lupa kata sandi?** di halaman login.
2. Isi alamat email yang terdaftar pada akun, lalu klik **Kirim Tautan**.
3. Buka tautan pada email yang diterima, isi kata sandi baru (minimal 12 karakter) dua kali, lalu
   klik **Simpan Kata Sandi**.
4. Masuk dengan kata sandi baru.

Tautan hanya dapat digunakan satu kali dan kedaluwarsa setelah waktu yang tertulis pada email.
Permintaan kedua dalam satu menit tidak mengirim email baru. Akun tanpa alamat email diatur ulang
di menu Pengguna oleh pengguna dengan hak Kelola pengguna.

## Hak akses

Aplikasi tidak mengenal peran. Setiap pengguna menerima hak akses satu per satu di menu
[Pengguna](07-audit-operator.md).

| Hak akses | Cakupan |
|-----------|---------|
| Lihat data piutang | membuka semua halaman piutang dan laporan tanpa tombol aksi |
| Kelola piutang | debitur, tipe faktur, faktur, unggah massal, jatuh tempo, tagihan VA, temuan piutang, dunning |
| Catat pembayaran | mencatat pembayaran yang diterima di luar VA |
| Kredit dan hapus buku | menerbitkan nota kredit dan memutuskan antrean hapus buku |
| Selesaikan pembayaran tertahan | mengalokasikan pembayaran yang belum teralokasi atau mencatat pengembaliannya |
| Kelola pengguna | membuat pengguna, mengatur hak akses, memasang kata sandi sementara |
| Kelola klien API | mendaftarkan dan menonaktifkan klien API, mengganti Client Secret |
| Kredensial klien API | melihat Client ID dan mengganti Client Secret satu klien API |

Empat hak dari Kelola piutang hingga Selesaikan pembayaran tertahan memerlukan hak Lihat data
piutang. Setelah login, pengguna masuk ke halaman pertama yang dapat dibukanya.

## Navigasi

Bilah navigasi berupa **panel samping kiri** (sidebar) yang tampil di setiap halaman. Logo dan nama
aplikasi berada di atas; menu dikelompokkan agar mudah ditemukan:

- **Dashboard**
- **Master** — Debtors, Types
- **Piutang** — Invoices, Charges, Dunning
- **Laporan** — Reports, Audit
- **Pengaturan** — Pengguna, Klien API, Kredensial API (masing-masing hanya tampil bagi pemilik haknya)

Nama pengguna yang sedang masuk dan tombol **Logout** berada di bagian bawah panel. Logo bersifat
per-deployment (lihat [README](README.md)); ArtiVisi tercantum sebagai *Developed by* di kaki panel.

## Dashboard umur piutang

Halaman awal setelah login adalah dashboard umur piutang (*aging*): ringkasan total tunggakan
dikelompokkan per rentang jatuh tempo.

![Dashboard umur piutang](screenshots/02-dashboard.png)

Setiap kartu adalah satu *bucket* umur, dengan jumlah nominal dan banyaknya kewajiban:

| Bucket | Arti |
|--------|------|
| `CURRENT` | belum jatuh tempo |
| `DUE_1_30` | menunggak 1–30 hari |
| `DUE_31_60` | menunggak 31–60 hari |
| `DUE_61_90` | menunggak 61–90 hari |
| `DUE_90_PLUS` | menunggak lebih dari 90 hari |

Pada data contoh, `CURRENT` berisi 6.500.000 (4 kewajiban) dan `DUE_1_30` berisi 3.850.000
(3 kewajiban), dengan **Total outstanding** 10.350.000. Umur piutang bersifat **turunan** —
dihitung dari `dueDate` dan sisa `outstanding`, bukan status yang disimpan. Sebuah faktur bisa
sekaligus *partially paid* dan *overdue* (lihat INV000003).
</content>
