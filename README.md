# IndoSub CloudStream

![CloudStream](https://img.shields.io/badge/CloudStream-Extension-3B82F6?style=for-the-badge)
![Shortcode](https://img.shields.io/badge/Shortcode-subindocs-10B981?style=for-the-badge)
![Bahasa](https://img.shields.io/badge/Subtitle-Indonesia-EF4444?style=for-the-badge)
[![GitHub Stars](https://img.shields.io/github/stars/streamcraftlabs/indosub-cloudstream-plugin?style=for-the-badge&color=F59E0B)](https://github.com/streamcraftlabs/indosub-cloudstream-plugin/stargazers)

Koleksi ekstensi **CloudStream** gratis untuk menonton film, serial TV, drama Asia, dan anime **Subtitle Indonesia** di HP Android maupun Android TV.

---

## Dukung Proyek Ini

Jika ekstensi ini bermanfaat dan membantu Anda menonton dengan nyaman, mohon beri **⭐ Star** pada repository GitHub ini agar lebih mudah ditemukan pengguna lain.

Anda juga dapat mendukung pengembangan dan pemeliharaannya melalui **Crypto (BTC / USDT)**:

| Jaringan | Aset | Alamat Wallet | QR Code |
|---|---|---|---|
| **Bitcoin** | `BTC` | `bc1qaqhrw25adnwet56jpm6y8z24vktptp6e4grph8k629lcxpg6m89qsv8eqh` | <img src="assets/btc-qr.png" alt="Bitcoin (BTC) QR Code" width="140"> |
| **Ethereum (ERC-20) / Arbitrum** | `USDT` | `0x4f561df3f9b5ab98d46922e2e47afe90a664abd5` | <img src="assets/usdt-erc20-qr.png" alt="USDT Ethereum / Arbitrum QR Code" width="140"> |
| **Solana** | `USDT` | `6zXi9TSJGii6wpZTpbJUnm7SEHeTq6arS5MJ2LDkxxJP` | <img src="assets/usdt-solana-qr.png" alt="USDT Solana QR Code" width="140"> |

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
