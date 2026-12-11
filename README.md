# Dokunmasız — telefonu gözünle veya elinle kontrol et

Arka planda çalışan bir Android uygulaması. Ön kamera ile **iki ayrı moddan birinde** çalışır; modlar asla birbirine karışmaz, aynı anda yalnızca biri açıktır.

<p>
<img src="docs/home_dark_tr.jpg" width="200"> <img src="docs/home_light_en.jpg" width="200"> <img src="docs/settings_dark_tr.jpg" width="200">
</p>

## 👁 Göz modu

İki kontrol şekli:
- **İmleç bakışında** — ok doğrudan baktığın yere gider (bakış kalibrasyonu gerekir; istersen "Baş" kaynağı).
- **Bakış joystick'i** — ekranın bir kenarına/köşesine bakınca ok o yöne **sabit hızla** ilerler, ortaya bakınca durur. Hız ve durma bölgesi ayarlanır. Mutlak bakış doğruluğu düşük olsa bile güvenilir çalışır.

| Hareket | Sonuç |
|---|---|
| Ekranda bir yere **bak** | Ok oraya gider; baktıkça daha da sabitlenir |
| Bakarken **başını hafifçe çevir** | Oku milimetrik kaydırır (ince ayar) |
| **Sol gözü kısa kırp** | Okun olduğu yere dokunur |
| **Sol göz kapalı kalsın**, sağ gözle oku gezdir | Basılı tutar / sürükler, açınca bırakır |
| **İki gözü kısa kapat** | Seçtiğin eylem (varsayılan: Geri) |
| **İki gözü uzun kapat** | Seçtiğin eylem (varsayılan: Duraklat/Devam) |

Normal göz kırpmaları ve aşağı bakınca göz kapağının inmesi tıklama sayılmaz. İmleç kaynağı olarak **Bakış** (varsayılan) ya da en hassas seçenek olan **Baş** seçilebilir.

## ✋ El modu

Dört kontrol şekli:
1. **Avuç imleci** — ok avucunun olduğu yerde.
2. **Avuç joystick'i** — avucunu kameranın ortasından bir yöne kaydır, ok o yöne sabit hızla akar; ortaya dön = dur.
3. **İşaret parmağı imleci** (varsayılan) — işaret parmağının ucu kamerada neredeyse ok orada.
4. **9 bölgeli parmak joystick'i** — kamera 9 kareye bölünür; parmak ortadaysa ok durur, diğer karelerde o yöne sabit hızla gider.

Parmaklar birbirine **yaklaşırken** ok donar; böylece çimdik eli kaydırsa da dokunma tam çimdikten önceki noktaya düşer, bırakınca ve sürüklerken ok zıplamaz (testte: sapma 0,04 mm, en büyük sıçrama < 1 mm).
Görüntü ayna gibi çevrilir (elini sağa götür → ok sağa); köşedeki küçük **konum göstergesi** elinin/bakışının nerede algılandığını ve bölgeleri gösterir.

| Hareket | Sonuç |
|---|---|
| Açık avucunu kameraya göster ve oynat | Ok avucunu izler |
| **Başparmak + orta parmak** kısa birleştir | Dokunma |
| Birleşik tut ve elini oynat | Basılı tut / sürükle |
| **Başparmak + işaret parmağı** birleştir, aşağı/yukarı çek | Ses kıs / aç |
| Yumruk / ✌ işaretini tut | Seçtiğin eylemler (varsayılan: Geri / Ana ekran) |

Dokunma parmağı ayarlardan değiştirilebilir (ses diğer parmağa geçer).

## Ortak

- 🔒 **Yüz kilidi:** yalnızca kayıtlı yüz görünürken çalışır (eşik kayıt sırasında kişiye göre ayarlanır).
- 🧲 **Düğmelere yapışma:** dokunma en yakın tıklanabilir öğeye gider, öğe vurgulanır.
- 🎨 **Açık / koyu / otomatik tema**, 🌐 **Türkçe, English, Русский, Türkmençe**.
- Bildirimden duraklat, mod değiştir, durdur. Ekran kapanınca kamera kapanır.

## Kurulum (telefondan)

1. **Releases** sayfasından en son `Dokunmasiz.apk` dosyasını indir ve kur.
2. Uygulamada **Kamera izni** ver ve **Erişilebilirlik servisi**ni aç.
   Anahtar gri / "kısıtlanmış ayar" diyorsa: *Uygulama bilgisi → ⋮ → Kısıtlanmış ayarlara izin ver*.
3. Modu seç ve büyük düğmeye bas; sihirbaz seni adım adım götürür:
   - **Yüz kaydı** (16 örnek, canlı benzerlik testi)
   - Göz modu: **göz kırpma kalibrasyonu** (canlı göz ölçerleri + 3 kırpma alıştırması) → **bakış kalibrasyonu** (15 nokta + 5 bağımsız doğrulama noktası, milimetre cinsinden doğruluk raporu) → **test alanı**
   - El modu: **çimdik kalibrasyonu** → **hareket alanı** (merkez + 4 köşe) → **test alanı**
4. Telefonu farklı tuttuğun için imleç kaydıysa: ana ekrandaki **Hızlı düzeltme** (5 nokta, ~8 sn).

## Nasıl çalışıyor (teknik)

**Ölçüm:** Ön kameranın sensör gürültüsü altında MediaPipe iris konumu kare başına ekranda ~4–5 mm sapma üretir (bkz. `FilterSimulationTest`); baş pozu bunun ~20'de biri kadar gürültülüdür. Tasarım buna göre yapıldı:

- **Bakış modeli** (`GazeModel.kt`): fiziksel özellikler — baş konumu, mesafe × baş yönü, mesafe × iki gözün ortalama iris kayması (MediaPipe yüz dönüşüm matrisinden 3B poz). Sırt regresyonu; λ ve karesel terimler **bir-noktayı-dışarıda-bırak çapraz doğrulama** ile seçilir. Sol göz kapalıyken (sürükleme) ayrı "yalnız sağ göz" modeli kesintisiz devralır.
- **Fiksasyon filtresi** (`Filters.kt`): göz sıçrar ve durur. Durduğu sürece örneklerin ortalaması alınır (bakıldıkça daha sabit), istatistiksel olarak anlamlı sıçramada hemen yeni noktaya geçilir; tek karelik aykırı değerlere karşı medyan + kırpma, ışık değişimine karşı uyarlamalı gürültü tahmini.
  Simülasyonda: titreme **113 → 6 mm/s**, hata **3,5 → 1,3 mm**, yeni noktaya oturma **~170 ms**.
- **Göz kapağı tabanı** bakış yüksekliğine bağlı öğrenilir: aşağı bakmak kırpma sanılmaz.
- **İmleç çizimi** ekran yenileme hızında (60/90/120 Hz) hedefe süzülür; kamera 30 fps olsa da akıcıdır.
- **El**: avuç merkezi (parmaklar oynasa da kararlı), 3B el koordinatlarında çimdik mesafesi (eli döndürmekten etkilenmez), kişisel eşikler, mm cinsinden ayarlı One Euro + ölü bölge.

**Yapı:** Kotlin + Jetpack Compose (Material 3, özel tasarım sistemi), CameraX (720p, 30 fps), MediaPipe Face/Hand Landmarker, MobileFaceNet (TFLite), AccessibilityService (`dispatchGesture` + `continueStroke`), kamera tipinde ön plan servisi. minSdk 26.

```
app/src/main/java/com/begenc/phonecontrol/
├─ core/     platformdan bağımsız mantık (birim testli + simülasyon)
├─ vision/   CameraX + MediaPipe + MobileFaceNet
├─ control/  EyeController / HandController, servisler, imleç katmanı, hedef bulucu
├─ data/     ayarlar, profiller, dil
└─ ui/       tasarım sistemi, ana ekran, ayarlar, kurulum sihirbazları, test alanı
```

## Derleme

```bash
./gradlew testDebugUnitTest --tests 'com.begenc.phonecontrol.core.*' assembleDebug
```
Modeller ilk derlemede indirilir. Arayüz ekran görüntüleri (Robolectric) için: `./gradlew testDebugUnitTest --tests '*ScreenshotTest*'` → `build/screens/`.
Her `main` gönderiminde GitHub Actions APK'yı derleyip Release olarak yayınlar.

## Gizlilik ve sınırlar

- Kamera görüntüsü **yalnızca cihazda** işlenir, kaydedilmez, gönderilmez.
- Ön kamerayla bakış takibi fiziksel olarak ~0,5–1 cm doğrulukla sınırlıdır; küçük düğmeler için *düğmelere yapışma* ve *baş ile ince ayar* bu yüzden var. En yüksek hassasiyet: imleç kaynağı **Baş**.
- Yüz kilidi canlılık testi yapmaz; banka/şifre koruması yerine geçmez.
- Kamera sürekli açık olduğundan pil tüketimi artar.
