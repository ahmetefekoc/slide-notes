# SlideNotes

PPTX ve PPT sunumlarını PDF'e dönüştürmeden yerel olarak açan, PowerPoint animasyonlarını adım adım oynatan ve üzerine S Pen / kalem / fosforlu kalem ile not almanızı sağlayan native Android (Kotlin + Jetpack Compose) uygulaması.

## Özellikler
- **Yerel PPTX & PPT Desteği:** `.pptx` (OOXML: slayt düzenleri, temalar, şekiller, tablolar, görseller, zengin metin) ve eski `.ppt` (97-2003 OLE2 ikili formatı) dosyalarını PDF'e çevirmeden açar.
- **Animasyon Oynatıcı:** PowerPoint `p:timing` animasyonlarını (Giriş, Çıkış, Vurgu: Fade, Fly-In, Float-In, Zoom, Wipe, Pulse, Spin, Grow) adım adım ileri/geri oynatır veya tek dokunuşla "Tümü Açık" moduna geçer.
- **S Pen & Kalem Deneyimi:**
  - Kalem, Dolma Kalem, Fosforlu Kalem (`MULTIPLY` karışım modu — metni kapatmaz), Çizgi Silgisi ve Lazer İşaretçi
  - Basınç hassasiyeti ve 120Hz/240Hz yüksek örnekleme
  - **S Pen Modu (Avuç İçi Reddi):** Yalnızca kalemle çizer, parmaklarla yakınlaştırma/kaydırma yapar
  - **S Pen yan tuşu:** Basılı tutulduğunda anında silgi olarak çalışır
- **Otomatik Not Kaydı:** Her slayttaki çizimler normalize koordinatlarla kaydedilir; sunumu tekrar açtığınızda tüm çizimleriniz geri gelir.
- **Doğrudan Dosya Açma:** Samsung Dosyalarım, WhatsApp veya herhangi bir dosya yöneticisinden `.pptx`/`.ppt` dosyasına dokunduğunuzda doğrudan SlideNotes ile açılabilir.

## APK Derleme
### 1. Android Studio ile (Önerilen)
1. Android Studio'da `SlideNotes` klasörünü açın.
2. **Build → Build Bundle(s) / APK(s) → Build APK(s)** seçin.
3. Çıktı: `app/build/outputs/apk/debug/app-debug.apk`

### 2. Komut Satırından (Android SDK + Gradle kuruluysa)
```bash
gradle testDebugUnitTest assembleDebug
```

### 3. GitHub Actions ile (Yerel SDK indirmeden ~90 sn)
Projeyi bir GitHub reposuna yüklediğinizde `.github/workflows/build-apk.yml` otomatik olarak `SlideNotes-debug-apk` çıktısını üretir.
