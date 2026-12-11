# PixUp

Aplikasi Android untuk memperbesar resolusi gambar (2×, 3×, 4×) langsung di HP, offline, dengan AI Real-ESRGAN (ncnn + Vulkan).

- Konteks **Foto** (cepat): Upscayl Lite 4x (model compact)
- Konteks **Foto HD** (detail, lebih lambat): Real-ESRGAN x4plus
- Konteks **Anime**: Real-ESRGAN x4plus-anime
- Konteks **Teks**: Real-ESR AnimeVideo v3 (2×/3×/4×)

APK dibangun otomatis oleh GitHub Actions setiap ada push ke `main`; hasilnya ada di halaman **Releases**.

© Offiziell Ned

## Lisensi pihak ketiga
- Real-ESRGAN-ncnn-vulkan (MIT), lihat `app/src/main/cpp/LICENSE-Real-ESRGAN-ncnn-vulkan.txt`
- ncnn (BSD 3-Clause), Tencent
- Model Upscayl Lite dari proyek Upscayl (AGPL-3.0)
- Font Poppins dan Space Grotesk (SIL Open Font License)
