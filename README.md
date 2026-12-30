# Alp RC kontrol — Wi-Fi RC Kamera ve Kontrol Uygulaması

CooingDV Wi-Fi RC araçları için hazırlanmış, reklamsız ve hafif Android kontrol uygulaması.

## Özellikler
- **Canlı Kamera Akışı:** `libmjpeg_jni.so` native köprüsü üzerinden düşük gecikmeli JPEG akışı
- **Dokunmatik Sürüş Kontrolü:** İleri / Geri / Sol / Sağ (`0x33, steering, throttle, flags, 0x88` protokolü)
- **Hız Kademesi (`%30` / `%60` / `%100`):** Gaz eksenini seçilen orana göre ölçekler
- **Fotoğraf Çekme (`📷 FOTO`):** Anlık kareyi JPEG olarak `Pictures/AlpRcKontrol` klasörüne kaydeder
- **Video Kaydetme (`⏺ KAYIT`):** Canlı MJPEG akışını `Movies/AlpRcKontrol` klasörüne kaydeder
- **180° Ekran Döndürme (`🔄 180°`):** Ters monte edilen kameralar için canlı görüntüyü ve fotoğrafları 180° çevirir

## APK Üretmek İçin Son Adım (Native Kütüphaneleri Ekleme)
Orijinal `com.cooingdv.wificar` APK dosyasının içindeki native kütüphaneleri bu repoya yükleyin:

1. `app/src/main/jniLibs/arm64-v8a/` klasörüne gidin ve **Add file → Upload files** ile şu **iki dosyayı** yükleyin:
   - `libmjpeg_jni.so`
   - `libmy_log_wrapper.so`
2. *(İsteğe bağlı — eski 32-bit cihazlar için)* `app/src/main/jniLibs/armeabi-v7a/` klasörüne de aynı iki dosyanın 32-bit sürümlerini yükleyebilirsiniz.
3. **Commit changes** dediğinizde **Actions → Build Alp RC kontrol APK** otomatik çalışır ve birkaç saniye içinde **Releases** bölümünde doğrudan telefona indirilebilir **`Alp-RC-kontrol.apk`** dosyasını yayınlar.
