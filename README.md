# Tak İzle

![Tak İzle: filmlerin telefonunda, ekranın TV'de, arada bir kablo](docs/images/kapak.png)

Telefonundaki ya da tabletindeki filmleri **USB kablosuyla** Android TV'de izle. Dosya kopyalamazsın, internet
harcamazsın, telefona uygulama kurmazsın.

*[English summary below.](#english)*

![Tak, izin ver, izle](docs/images/adimlar.png)

## Neler yapar?

- **Doğrudan oynatır.** Film telefondan akar, TV'ye kopyalanmaz. İleri geri sarmak için beklemezsin.
- **Kendi düzenler.** Bölümleri dizi olarak toplar, klasörlerini kendi adıyla gösterir, dosya adındaki
  `1080p`, `WEB-DL` gibi ekleri temizler.
- **Kaldığın yeri hatırlar.** Yarım kalan film, bıraktığın dakikadan açılır.
- **Altyazıyı bulur.** Filmin yanındaki `.srt`, `.vtt`, `.ass` dosyasını kendisi açar; eski Türkçe altyazılarda
  ş, ğ, ı bozulmaz.
- **İnternete çıkmaz.** Uygulamanın internet izni yoktur. Telefonundaki dosyaları yalnızca okur; silmez, değiştirmez.
- **Hafiftir.** Kurulum dosyası 1 MB'tan küçüktür.

| | |
|---|---|
| ![Film listesi](store/ekran-1-1920x1080.jpg) | ![Diziler ve klasörler](store/ekran-2-1920x1080.jpg) |
| ![Oynatıcı ve altyazı](store/ekran-3-1920x1080.jpg) | ![Bağlantı ekranı](store/ekran-4-1920x1080.jpg) |

*Ekranlar uygulamanın kendisinden alındı. İçlerindeki filmler gerçek değildir, tanıtım için çizildi.*

## Ne gerekir?

| | |
|---|---|
| **TV** | Android 8.1 veya üstü bir Android TV, Google TV ya da TV kutusu; telefonla konuşabilen bir USB girişi |
| **Telefon ya da tablet** | "Dosya aktarımı" (MTP) sunan bir Android cihaz. Geliştirici seçenekleri gerekmez |
| **Kablo** | Veri taşıyan bir USB kablosu. Yalnızca şarj eden kablolarla çalışmaz |

Dijitsu 43DS9800 TV ve Samsung Galaxy Tab A9+ ile denendi. Başka cihazlarda da çalışması beklenir, ama henüz
denenmedi. Samsung (Tizen) ve LG (webOS) TV'lere kurulamaz. Hangi film biçimlerinin açılacağı TV'nin
çözücülerine bağlıdır.

## Kullanım

1. Telefonunu ya da tabletini kabloyla TV'ye tak ve kilidini aç.
2. Telefonda izin sorusu çıkarsa **İzin ver**'e bas. Çıkmazsa bildirimlerden **Dosya aktarımı**'nı seç.
3. TV'de **Tak İzle**'yi aç. TV de USB izni isterse **Tamam**'ı seç.
4. Filmi seç.

| Kumanda | Film oynarken |
|---|---|
| **OK** | Duraklatır, devam ettirir |
| **◀ ▶** | 10 saniye sarar; basılı tutunca birer dakika |
| **▲** | Ses ve altyazı seçimi |
| **Geri** | Listeye döner, kaldığın yeri saklar |

### Sorun mu var?

- **Telefon yalnızca şarj oluyor:** Kablo veri taşımıyor olabilir, başka bir kablo dene. TV'nin öteki USB girişini de dene.
- **"Dosyalarını göstermiyor" yazıyor:** Telefonun kilidini aç, **İzin ver**'e bas.
- **Bir video listede yok:** WhatsApp klasörleri ve uygulamaların kendi klasörleri (`Android`) bilerek gösterilmez.

## Kurulum

Hazır kurulum dosyası henüz yayımlanmadı. Şimdilik kaynaktan derleniyor. Android SDK (platform 35, build-tools 36.0.0)
ve JDK 17 ya da üstü yeterli; Gradle gerekmez, kitaplıklar `libs/` içinde:

```bash
./build.sh
```

```bash
adb install -r build/tak-izle.apk
```

ADB kullanmak istemezsen `build/tak-izle.apk` dosyasını USB bellekle TV'ye taşıyıp bir dosya yöneticisiyle de kurabilirsin.

## Kod

| Dosya | Ne yapar |
|---|---|
| `Tablet.java` | Cihazı bulur, MTP ile dosyaları listeler ve okur |
| `Library.java` | Dosya adlarından başlıkları, dizileri ve bölümleri çıkarır |
| `Frames.java` | Filmlerden kapak karesi alır |
| `TabletDataSource.java` | Filmi parça parça oynatıcıya verir |
| `MainActivity.java`, `PlayerActivity.java` | Liste ve oynatıcı ekranları |

`store/` klasöründe mağaza görselleri ve onları çizen kaynaklar var.

## English

Tak İzle ("plug and watch") is an Android TV app that plays the videos on your Android phone or tablet over a USB cable.
Films stream over MTP ("File transfer") without being copied; nothing is installed on the phone, developer options are
not needed, and the app has no internet permission. It groups episodes into series, remembers where you stopped and
loads subtitle files that sit next to a film. The interface is in Turkish. Needs Android 8.1+ and a USB port that can
act as a host. Tested on a Dijitsu 43DS9800 with a Samsung Galaxy Tab A9+. Build it with `./build.sh`.

## Kullanılan açık kaynak parçalar

[AndroidX Media3](https://github.com/androidx/media), AndroidX, [Guava](https://github.com/google/guava) ve Kotlin
kitaplıkları ([Apache 2.0](licenses/libraries-Apache-2.0.txt)), Checker Framework açıklamaları ([MIT](licenses/checker-qual-MIT.txt)) ve
[Outfit](https://github.com/Outfitio/Outfit-Fonts) yazı tipi ([SIL OFL 1.1](licenses/outfit-font-OFL.txt)).
