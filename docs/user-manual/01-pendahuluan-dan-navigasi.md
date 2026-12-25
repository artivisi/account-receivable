# 1. Pendahuluan & Navigasi

## Masuk (login)

Buka `/login`, isi **Username** dan **Kata Sandi**, lalu klik **Masuk**.

![Halaman login](screenshots/01-login.png)

Pengguna admin awal dibuat otomatis saat aplikasi pertama kali dijalankan, dari konfigurasi
`ar.admin.username` / `ar.admin.password`. Pengguna tambahan dikelola di menu
[Operators](07-audit-operator.md) (khusus peran ADMIN).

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
oleh ADMIN di menu Operator.

## Peran pengguna

| Peran | Akses |
|-------|-------|
| `ADMIN` | seluruh menu, termasuk **Operators** (manajemen pengguna) |
| `OPERATOR` | seluruh menu operasional kecuali manajemen pengguna |
| `VIEWER` | baca saja: seluruh halaman dapat dibuka, tetapi tidak ada tombol aksi, formulir baru/ubah, atau unggah massal |
| `DEVELOPER` | hanya halaman **Kredensial API** milik satu Klien API: melihat Client ID dan mengganti Client Secret |

## Navigasi

Bilah navigasi berupa **panel samping kiri** (sidebar) yang tampil di setiap halaman. Logo dan nama
aplikasi berada di atas; menu dikelompokkan agar mudah ditemukan:

- **Dashboard**
- **Master** — Debtors, Types
- **Piutang** — Invoices, Charges, Dunning
- **Keuangan** — Reports
- **Sistem** — Audit, Operators (hanya ADMIN)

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
