package com.artivisi.accountreceivable.entity;

/**
 * What an admin UI user may do. Granted to each user directly ({@code app_user_permission}); there
 * are no roles. The name is the Spring Security authority, so the access rules and the templates
 * name a permission as written here.
 */
public enum Permission {

    VIEW_RECEIVABLES("Lihat data piutang",
            "Membuka semua halaman piutang dan laporan tanpa mengubah data.", false),
    MANAGE_RECEIVABLES("Kelola piutang",
            "Debitur, tipe faktur, faktur, unggah massal, jatuh tempo, tagihan VA, temuan piutang, dan dunning.", true),
    RECORD_PAYMENT("Catat pembayaran",
            "Mencatat pembayaran yang diterima di luar VA.", true),
    CREDIT_AND_WRITE_OFF("Kredit dan hapus buku",
            "Menerbitkan nota kredit dan memutuskan antrean hapus buku.", true),
    RESOLVE_UNAPPLIED_CASH("Selesaikan pembayaran tertahan",
            "Mengalokasikan pembayaran yang belum teralokasi ke faktur atau mencatat pengembaliannya.", true),
    MANAGE_USERS("Kelola pengguna",
            "Membuat pengguna, mengatur hak akses, dan memasang kata sandi sementara.", false),
    MANAGE_API_CLIENTS("Kelola klien API",
            "Mendaftarkan dan menonaktifkan klien API serta mengganti Client Secret.", false),
    API_CLIENT_CREDENTIALS("Kredensial klien API",
            "Melihat Client ID dan mengganti Client Secret satu klien API yang ditetapkan.", false);

    private final String label;
    private final String description;
    private final boolean needsView;

    Permission(String label, String description, boolean needsView) {
        this.label = label;
        this.description = description;
        this.needsView = needsView;
    }

    public String getLabel() {
        return label;
    }

    public String getDescription() {
        return description;
    }

    /** True for a permission whose actions sit on the receivables pages, which {@link #VIEW_RECEIVABLES} opens. */
    public boolean needsView() {
        return needsView;
    }
}
