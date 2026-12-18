# IndoSub CloudStream

![CloudStream 3](https://img.shields.io/badge/CloudStream-3-3B82F6?style=for-the-badge)
![Shortcode](https://img.shields.io/badge/Shortcode-subindocs-10B981?style=for-the-badge)
![Bahasa](https://img.shields.io/badge/Subtitle-Indonesia-EF4444?style=for-the-badge)
[![GitHub Stars](https://img.shields.io/github/stars/streamcraftlabs/indosub-cloudstream-plugin?style=for-the-badge&color=F59E0B)](https://github.com/streamcraftlabs/indosub-cloudstream-plugin/stargazers)

Koleksi ekstensi **CloudStream 3** gratis dan *open-source* untuk menonton film, serial TV, drama Asia, dan anime **Subtitle Indonesia** di HP Android maupun Android TV.

---

## Dukung Proyek Ini

Jika ekstensi ini bermanfaat dan membantu Anda menonton dengan nyaman, mohon beri **⭐ Star** pada repository GitHub ini agar lebih mudah ditemukan pengguna lain.

Anda juga dapat mendukung pengembangan dan pemeliharaannya melalui **Trakteer** atau **Crypto (USDT)**:

[![Dukung di Trakteer](https://img.shields.io/badge/Dukung%20di-Trakteer-BE1E2D?style=for-the-badge&logo=ko-fi&logoColor=white)](https://trakteer.id/streamcraftlabs)

### Alternatif Donasi Crypto (USDT)

| Jaringan | Aset | Alamat Wallet | QR Code |
|---|---|---|---|
| **X Layer** | `USDT` | `XKO4F561Df3F9b5AB98d46922e2e47AFe90a664ABd5` | <img src="assets/usdt-xlayer-qr.png" alt="USDT X Layer QR Code" width="140"> |
| **Ethereum (ERC-20) / Arbitrum** | `USDT` | `0x4f561df3f9b5ab98d46922e2e47afe90a664abd5` | <img src="assets/usdt-erc20-qr.png" alt="USDT Ethereum / Arbitrum QR Code" width="140"> |
| **Solana** | `USDT` | `6zXi9TSJGii6wpZTpbJUnm7SEHeTq6arS5MJ2LDkxxJP` | <img src="assets/usdt-solana-qr.png" alt="USDT Solana QR Code" width="140"> |

---

## Cara Install di CloudStream

**Cara 1 — 1-Click Install (untuk HP Android & Tablet):**

[![Install di CloudStream](https://img.shields.io/badge/1--Click%20Install-CloudStream-2563EB?style=for-the-badge)](https://cs.repo/raw.githubusercontent.com/streamcraftlabs/indosub-cloudstream-plugin/builds/repo.json)

**Cara 2 — Install Manual (Android TV & HP):**

1. Buka aplikasi **CloudStream 3** di Android (HP, Tablet, atau Android TV).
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

- **Gratis & Tanpa Server Tambahan:** Berjalan langsung di perangkat Android melalui CloudStream 3.
- **Kualitas Jernih & Rapi:** Memprioritaskan resolusi **1080p** dan **720p** tanpa link atau resolusi ganda.
- **Dukungan Softsub & Hardsub Indonesia:** Mengambil subtitle bawaan dari masing-masing penyedia secara otomatis.
- **Auto-Update GitHub Actions:** Setiap perbaikan domain/mirror dibuild otomatis tanpa perlu install ulang manual.

---

## Tips & Troubleshooting

- **Gagal Update (`DigestException` / SHA-256 mismatch):** CloudStream menyimpan cache daftar plugin sekitar 15 menit. Jika muncul error saat langsung memperbarui, tunggu ~15 menit atau lakukan **Force Stop → Clear Cache** pada aplikasi CloudStream lalu coba update lagi.
- **Domain Terblokir ISP:** Pastikan DNS di perangkat Anda (mis. DNS Pribadi `dns.adguard-dns.com` atau `1dot1dot1dot1.cloudflare-dns.com`) aktif apabila provider terblokir operator.
- **Lapor Bug / Request:** Menemukan link mati atau ekstensi bermasalah? Silakan laporkan melalui halaman [Issues](https://github.com/streamcraftlabs/indosub-cloudstream-plugin/issues).

---

## Proyek Lainnya

- **[IndoSub Nuvio Plugin](https://github.com/streamcraftlabs/indosub-nuvio-plugin)** — Koleksi 13 provider Subtitle Indonesia untuk **Nuvio** & **Stremio**.
- **[Global TMDB CloudStream (`tmdbhub`)](https://github.com/streamcraftlabs/cloudstream-plugin)** — Ekstensi global TMDB up to **4K** (Film, Series, Drama Asia & Anime) untuk CloudStream 3.

---

## Build Manual (Opsional)

Membutuhkan **JDK 17+** dan **Android SDK**.

```bash
# Build semua ekstensi (.cs3)
./gradlew make makePluginsJson

# Build satu ekstensi saja
./gradlew :IDLIX:make
```

File `.cs3` hasil build tersimpan di `<NamaModul>/build/*.cs3`.
