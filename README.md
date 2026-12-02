# Gizli Galeri

Ücretsiz, reklamsız, **internet izni olmayan** Android galeri uygulaması.

- Albümler, fotoğraf/video ızgarası, yakınlaştırmalı görüntüleyici, video oynatıcı
- Paylaş / sil / çoklu seçim (uzun bas)
- **Gizli Kasa**: PIN (4-8 hane) + isteğe bağlı parmak izi/yüz
  - Gizlenen dosyalar AES-256 ile şifrelenip uygulamanın özel klasörüne taşınır, orijinal galeriden silinir
  - Kasa ekranlarında ekran görüntüsü engelli, son uygulamalarda içerik görünmez
  - Uygulama arka plana geçince kasa otomatik kilitlenir
  - 5 yanlış PIN → 30 sn bekleme
  - Geri yükle: dosya `Resimler/Geri Yüklenen` (videolar `Filmler/Geri Yüklenen`) klasörüne döner

**Önemli:** Kasa şifreleme anahtarı cihaza bağlıdır. Uygulamayı kaldırmak veya verisini silmek kasadaki dosyaları kalıcı olarak yok eder. Kaldırmadan önce geri yükle.

APK: her push'ta GitHub Actions derler → *Releases* bölümünde `GizliGaleri.apk`.
Android 10 ve üzeri.
