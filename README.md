# IndoSub CloudStream

![CloudStream](https://img.shields.io/badge/CloudStream-Extension-3B82F6?style=for-the-badge)
![Shortcode](https://img.shields.io/badge/Shortcode-subindocs-10B981?style=for-the-badge)
![Bahasa](https://img.shields.io/badge/Subtitle-Indonesia-EF4444?style=for-the-badge)
[![GitHub Stars](https://img.shields.io/github/stars/streamcraftlabs/indosub-cloudstream-plugin?style=for-the-badge&color=F59E0B)](https://github.com/streamcraftlabs/indosub-cloudstream-plugin/stargazers)
[![Lapor Bug & Request](https://img.shields.io/badge/Lapor%20Bug%20%26-Request-EC4899?style=for-the-badge)](https://github.com/streamcraftlabs/indosub-cloudstream-plugin/issues/new/choose)

Koleksi ekstensi **CloudStream** gratis untuk menonton film, serial TV, drama Asia, dan anime **Subtitle Indonesia** di HP Android maupun Android TV.

> [!TIP]
> **✨ Versi Lebih Lengkap Sudah Hadir: [TMDBIndo](https://github.com/streamcraftlabs/cloudstream-tmdbindo-plugin)!**
>
> Kenapa masih pakai 5 plugin terpisah kalau **1 plugin bisa semua**? Di **TMDBIndo**, cukup cari 1 kali dan semua link Sub Indo dari **IDLIX + BlurayUFR + LK21 + Rebahin + Otakudesu** langsung keluar barengan!
>
> ✅ **1 Plugin = Semua Sumber Sub Indo** *(tidak perlu pindah-pindah plugin lagi).*
>
> Cukup tambah shortcode **`tmdbindo`** atau klik tombol di bawah untuk langsung pasang:
>
> [![Install TMDBIndo 1-Click](https://img.shields.io/badge/🚀%20Install%20TMDBIndo-1--Click-059669?style=for-the-badge)](https://streamcraftlabs.github.io/cloudstream-tmdbindo-plugin/)

> **Repositori CloudStream Lainnya:** **[TMDBIndo](https://github.com/streamcraftlabs/cloudstream-tmdbindo-plugin)** (`tmdbindo` — Katalog TMDB gabungan Sub Indo) · **[TMDBStream](https://github.com/streamcraftlabs/cloudstream-plugin)** (`tmdbhub` — Katalog Global, Asia & Anime hingga 4K Multi-Sub) · **[TMDBKids](https://github.com/streamcraftlabs/cloudstream-kids-plugin)** (`tmdbkids` — Katalog Keluarga & Anak `G/PG/PG-13`)

---

## Dukung Proyek Ini

Jika ekstensi ini bermanfaat dan membantu Anda menonton dengan nyaman, mohon beri **⭐ Star** pada repository GitHub ini agar lebih mudah ditemukan pengguna lain.

### Kartu / E-Wallet / Google Pay / PayPal (Instan)

[![Dukung via SociaBuzz](https://img.shields.io/badge/Dukung-Kartu%20%2F%20E--Wallet%20%2F%20PayPal-10B981?style=for-the-badge)](https://sociabuzz.com/craftlabdigital/support)

Dukung secara instan melalui **E-Wallet / Kartu / Google Pay / Apple Pay / PayPal** *(tanpa perlu bikin akun)*: **[sociabuzz.com/craftlabdigital/support](https://sociabuzz.com/craftlabdigital/support)**

### Crypto (BTC / USDT)

| Jaringan | Aset | Alamat Wallet | QR Code |
|---|---|---|---|
| **Bitcoin** | `BTC` | `bc1qjyghmxasr0rv9yxq9js5wntwv7gxu25dvkagxa` | <img src="assets/btc-qr.png" alt="Bitcoin (BTC) QR Code" width="140"> |
| **Ethereum (ERC-20) / Arbitrum** | `USDT` | `0x70a2799432e460f9ca67b069184af475686a7a28` | <img src="assets/usdt-erc20-qr.png" alt="USDT Ethereum / Arbitrum QR Code" width="140"> |

---

## Cara Install di CloudStream

**Cara 1 — 1-Click Install (untuk HP Android & Tablet):**

[![Install di CloudStream](https://img.shields.io/badge/1--Click%20Install-CloudStream-2563EB?style=for-the-badge)](https://streamcraftlabs.github.io/indosub-cloudstream-plugin/)

**Cara 2 — Install Manual (Android TV & HP):**

1. Buka aplikasi **CloudStream** di Android (HP, Tablet, atau Android TV).
2. Masuk ke **Settings** → **Extensions** → **Add repository**.
3. Masukkan **Shortcode** berikut:

```text
subindocs
```

*(Atau tempel URL repository lengkap secara langsung:)*

```text
https://raw.githubusercontent.com/streamcraftlabs/indosub-cloudstream-plugin/builds/repo.json
```

4. Buka repository **IndoSub CloudStream**, lalu install ekstensi yang ingin Anda gunakan.
5. Ekstensi akan mendapatkan pembaruan otomatis setiap kali versi baru dirilis.

---

## Daftar Ekstensi

### Film & Series

| Ekstensi | Kategori | Bahasa |
|---|---|---|
| **BlurayUFR** | Movie, TV Series | Indonesia |
| **IDLIX** | Movie, TV Series | Indonesia |
| **LK21** | Movie, TV Series | Indonesia |
| **Rebahin** | Movie, TV Series | Indonesia |

### Anime

| Ekstensi | Kategori | Bahasa |
|---|---|---|
| **Otakudesu** | Anime, Anime Movie, OVA | Indonesia |

---

## Fitur Utama

- **Gratis & Tanpa Server Tambahan:** Berjalan langsung di perangkat Android melalui CloudStream.
- **Kualitas Jernih & Rapi:** Memprioritaskan resolusi **1080p** dan **720p** tanpa link atau resolusi ganda.
- **Dukungan Softsub & Hardsub Indonesia:** Mengambil subtitle bawaan dari masing-masing penyedia secara otomatis.
- **Auto-Update CI:** Setiap perbaikan domain/mirror dibuild dan dipublikasikan otomatis oleh CI setiap rilis versi baru, tanpa perlu install ulang manual.

---

## Tips & Troubleshooting

- **Gagal Update (`DigestException` / SHA-256 mismatch):** CloudStream menyimpan cache daftar plugin sekitar 15 menit. Jika muncul error saat langsung memperbarui, tunggu ~15 menit atau lakukan **Force Stop → Clear Cache** pada aplikasi CloudStream lalu coba update lagi.
- **Domain Terblokir ISP:** Pastikan DNS di perangkat Anda (mis. DNS Pribadi `dns.adguard-dns.com` atau `1dot1dot1dot1.cloudflare-dns.com`) aktif apabila provider terblokir operator.
- **Lapor Bug / Request:** Menemukan link mati atau ekstensi bermasalah? Silakan laporkan melalui halaman [Issues](https://github.com/streamcraftlabs/indosub-cloudstream-plugin/issues).

---

## Proyek Lainnya

- **[Global TMDB CloudStream (`tmdbhub`)](https://github.com/streamcraftlabs/cloudstream-plugin)** — Ekstensi global TMDB up to **4K** (Film, Series, Drama Asia & Anime) untuk CloudStream.
