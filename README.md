# Göz Kontrol — telefonu dokunmadan kontrol et

Arka planda çalışan bir Android uygulaması. Ön kamera ile yüzünü takip eder:

| Hareket | Sonuç |
|---|---|
| 👁 **Sağ gözünü** (ve başını) oynat | Ekrandaki ok imleci takip eder |
| 😉 **Sol gözünü kısa kırp** | Okun olduğu yere **tıklar** |
| ✊ **Sol gözün kapalı kalsın** + sağ gözle oku gezdir | **Basılı tutar ve sürükler**, sol gözü açınca bırakır (uzun basma da böyle olur) |
| 😌 **İki gözü birlikte kısa kapat** (~0.5 sn) | Seçtiğin eylem (varsayılan: **Geri**) |
| 😴 **İki gözü uzun kapat** (~1.5 sn) | Seçtiğin eylem (varsayılan: **duraklat / devam**) |
| 🤏 **Başparmak + işaret parmağını birleştir**, aşağı çek / yukarı çek | **Ses kıs / ses aç** |
| 🔒 | Yalnızca kurulumda **kaydedilen yüz** ile çalışır |

İki göz eylemleri ayarlardan seçilebilir: Geri, Ana ekran, Son uygulamalar, Bildirimler, Hızlı ayarlar, Sayfayı aşağı/yukarı kaydır, Ekran görüntüsü, Ekranı kilitle, Duraklat/devam.
Normal (istemsiz) göz kırpmaları yok sayılır.

## Kurulum (telefondan)

1. Bu reponun **Releases** sayfasından en son `GozKontrol.apk` dosyasını indir ve kur (bilinmeyen kaynaklara izin vermen gerekebilir).
2. Uygulamayı aç → **Kamera izni** ver.
3. **Erişilebilirlik servisi**ni aç (Ayarlar → Erişilebilirlik → Göz Kontrol).
   Anahtar gri ise / "kısıtlanmış ayar" diyorsa (Android 13+ dışarıdan kurulan uygulamalar): *Uygulama bilgisi → sağ üst ⋮ → Kısıtlanmış ayarlara izin ver*, sonra tekrar dene.
4. **Kuruluma başla**:
   1. **Yüz kaydı** – yüzünden 12 örnek alınır, ardından canlı benzerlik testi gösterilir.
   2. **Göz kalibrasyonu** – sesli uyarılarla: gözler açık → sadece sol göz kapalı → iki göz kapalı. Böylece eşikler sana göre ayarlanır ve sol/sağ göz otomatik tanınır.
   3. **Bakış kalibrasyonu** – ekranda dolaşan 11 kırmızı noktaya bak.
   4. **Test** – oku dairelere götürüp sol gözünle "tıkla"; iyiyse **Kaydet**.
5. **Göz kontrolünü başlat**. Uygulamayı kapatabilirsin; bildirimden duraklat / durdur.

İpuçları: Telefonu dik (portre) tut, yüzün iyi aydınlatılsın, kalibrasyondaki mesafede kullan. İmleç kayıyorsa *Gelişmiş kontroller*den hassasiyeti / yumuşatmayı değiştir ya da yeniden kalibre et.

## Teknik yapı

- **Dil / UI:** Kotlin, Jetpack Compose — minSdk 26 (Android 8.0), targetSdk 35
- **Kamera:** CameraX, ön kamera, ~640×480 analiz
- **Yüz, iris, göz kırpma:** [MediaPipe Face Landmarker](https://ai.google.dev/edge/mediapipe/solutions/vision/face_landmarker) (478 nokta + `eyeBlinkLeft/Right` blendshape'leri)
- **El / çimdik:** MediaPipe Hand Landmarker (başparmak ucu 4 ↔ işaret ucu 8)
- **Yüz doğrulama:** MobileFaceNet (TensorFlow Lite, 192 boyutlu gömme, kosinüs benzerliği)
- **İmleç / tıklama / sürükleme:** AccessibilityService — `TYPE_ACCESSIBILITY_OVERLAY` ok imleci, `dispatchGesture` + `continueStroke` ile kesintisiz sürükleme
- **Arka plan:** `camera` tipinde ön plan servisi (bildirimle)
- **Bakış modeli:** iris konumu (göz köşelerine göre) + baş yönü (burun/göz geometrisi) → ekran koordinatı, ridge regresyon; One Euro filtresi ile yumuşatma

```
app/src/main/java/com/begenc/phonecontrol/
├─ core/      platformdan bağımsız mantık (birim testli)
│   ├─ Observations.kt       yüz/el ölçümleri, göz açıklığı, bakış özellikleri
│   ├─ GazeModel.kt          kalibrasyon regresyonu + imleç eşleyici
│   ├─ EyeGestureMachine.kt  tıklama / sürükleme / iki göz durum makinesi
│   ├─ EyeProfile.kt         kişisel göz eşikleri, kalibrasyon hesabı
│   ├─ PinchVolume.kt        çimdik → ses, yüz doğrulayıcı
│   └─ OneEuroFilter.kt
├─ vision/    CameraX + MediaPipe + MobileFaceNet
├─ control/   ön plan servisi, erişilebilirlik servisi, ok imleci
├─ data/      ayarlar ve profil (SharedPreferences, yalnızca cihazda)
└─ ui/        Compose ekranları (ana ekran, kurulum sihirbazı)
```

## Derleme

```bash
./gradlew testDebugUnitTest assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Model dosyaları (`face_landmarker.task`, `hand_landmarker.task`, `mobile_face_net.tflite`) ilk derlemede otomatik indirilir (`downloadModels` görevi), repoya eklenmez.
Her `main` push'unda GitHub Actions testleri çalıştırır, APK'yı derler ve yeni bir Release olarak yayınlar.
APK sabit bir debug anahtarıyla (`keystore/debug.keystore`, şifre `android`) imzalanır; böylece yeni sürümler eskisinin üzerine kurulur. Mağazaya koymak istersen kendi gizli anahtarını kullan.

## Gizlilik ve sınırlar

- Kamera görüntüsü **yalnızca cihazda** işlenir; hiçbir yere gönderilmez, kaydedilmez. Yüz kaydı sadece sayısal bir vektör olarak saklanır.
- Ön kamerayla bakış takibi yaklaşık bir yöntemdir: imleç gözle birlikte baş hareketini de kullanır. Küçük düğmeler için başını hafifçe oynatman gerekebilir.
- Yüz kilidi canlılık testi yapmaz; birinin fotoğrafın ile kandırılması teorik olarak mümkündür. Banka/şifre koruması yerine geçmez.
- Kamera sürekli açık olduğu için pil tüketimi artar; ekran kapanınca kamera otomatik kapanır.

## Model kaynakları

- MediaPipe Face/Hand Landmarker — Google, Apache 2.0
- MobileFaceNet TFLite — [estebanuri/face_recognition](https://github.com/estebanuri/face_recognition) projesinden (sirius-ai/MobileFaceNet_TF tabanlı)
