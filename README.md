<p align="center">
  <img src="docs/kapak.png" alt="AndroiDNS: PardusDPI'nin telefon sürümü">
</p>

<p align="center">
  <a href="https://github.com/AhmetKasimTekfidan/AndroiDNS/releases/latest"><img src="https://img.shields.io/github/v/release/AhmetKasimTekfidan/AndroiDNS?label=s%C3%BCr%C3%BCm&color=38bdf8" alt="Son sürüm"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3fd07a" alt="Android 8.0 ve üstü">
  <img src="https://img.shields.io/badge/Kotlin-2-9b87f5" alt="Kotlin 2">
  <img src="https://img.shields.io/badge/root-gerekmez-f5a623" alt="Root gerekmez">
</p>

<p align="center">
  <b><a href="https://github.com/AhmetKasimTekfidan/AndroiDNS/releases/latest">⬇ APK indir</a></b> ·
  <a href="#kurulum">Kurulum</a> ·
  <a href="#ekranlar">Ekranlar</a> ·
  <a href="#nasıl-çalışır">Nasıl çalışır?</a> ·
  <a href="#sınırlar">Sınırlar</a>
</p>

AndroiDNS, [PardusDPI](https://github.com/AhmetKasimTekfidan/PardusDPI)'nin telefon sürümüdür. Aynı koyu
arayüzü, aynı yöntemleri ve aynı kullanımı Android'e taşır. Bağlantıların ilk paketlerini
bölerek ve sıralarını değiştirerek, site adına bakan derin paket incelemesi (DPI) sistemlerinin
nasıl çalıştığını denemenizi sağlar. **Eğitim ve test amaçlıdır.**

## Özellikler

- **Tek anahtar.** Açınca çalışır, telefon her açıldığında kendiliğinden başlar.
- **VPN hizmeti değildir.** Trafik başka bir sunucuya gitmez, telefonda işlenir; IP adresiniz değişmez. Android
  root olmadan paketlere yalnızca VPN izniyle erişim verdiği için açılışta bu izin istenir.
- **Root istemez.** Bilgisayardaki sürücünün işini Android'in VPN arabirimi görür.
- **Canlı grafikler.** Ağ, bağlantı, parça, sahte paket ve DNS sayıları her saniye yenilenir.
- **Çalışan yöntemi kendi bulur.** Açılmayan sitenin adını yazın, yöntemleri sırayla dener ve işe yarayanı kaydeder.
- **11 hazır yöntem.** GoodbyeDPI'nin 1-9 modları, Türkiye ayarı ve site adını ortasından bölen Güçlü mod.
- **Kesilen bağlantıyı onarır.** Bağlantı ilk pakette kesilirse sayfa fark etmeden başka bölme yöntemleri denenir.
- **Site listesi.** İsterseniz yalnızca seçtiğiniz sitelere dokunur.
- **Küçük.** APK 300 KB'den azdır; ek kitaplık, reklam ve hesap yoktur.

## Ekranlar

| Bağlantılar | Performans | Yöntem |
|:---:|:---:|:---:|
| <img src="docs/baglantilar.png" alt="Bağlantılar sekmesi: sayaçlar, grafikler ve site tablosu"> | <img src="docs/performans.png" alt="Performans sekmesindeki büyük grafikler"> | <img src="docs/yontem.png" alt="Yöntem sekmesi: hazır yöntemler ve site deneme"> |
| **Site listesi** | **Gelişmiş** | **Site ayrıntısı** |
| <img src="docs/liste.png" alt="Site listesi sekmesi"> | <img src="docs/gelismis.png" alt="Gelişmiş sekmesindeki GoodbyeDPI seçenekleri"> | <img src="docs/siteler.png" alt="Site tablosunda seçilen sitenin ayrıntısı"> |

Görüntüler sanal bir Android 14 cihazında, test trafiğiyle alındı.

## Kurulum

1. Telefonda [son sürümden](https://github.com/AhmetKasimTekfidan/AndroiDNS/releases/latest) `.apk` dosyasını indirin.
2. Dosyayı açın. "Bilinmeyen kaynak" uyarısı çıkarsa **Ayarlar**'a basıp **bu kaynaktan yükleme** iznini verin, sonra
   dosyayı yeniden açıp **Yükle**'ye basın.
3. **AndroiDNS**'i açıp sağ üstteki anahtara basın ve VPN bağlantı isteğini onaylayın.
4. Android 13 ve üstünde bildirim izni sorulur. İsteğe bağlıdır; verirseniz çalışma durumu bildirimlerde görünür.

**Bir site açılmıyorsa:** **Yöntem** sekmesinde sitenin adını yazıp **Çalışan yöntemi bul**'a basın.

**Eski sürüm (PardusDPI 1.0.0) kuruluysa:** Yeni APK'yı üzerine kurun; adı AndroiDNS olur, ayarlarınız kalır.

**Arka planda kapanıyorsa:** Telefonun pil ayarlarında AndroiDNS'i **kısıtlanmamış** yapın. Android'in VPN
ayarlarından **Her zaman açık VPN**'i de etkinleştirebilirsiniz.

> [!NOTE]
> **2027'de kurulum değişebilir.** Google, Play Store dışından kurulan uygulamalarda da geliştirici doğrulaması
> istemeye başlıyor. Kural [Ocak 2027'de başlayıp birkaç ay içinde tüm ülkelere yayılacak](https://developer.android.com/blog/posts/android-developer-verification-2027).
> AndroiDNS şu an kayıtlı değildir. Kural telefonunuza geldiğinde Android'in kayıtlı olmayan uygulamalar için
> sunduğu "gelişmiş akış" adımlarını izlemeniz gerekebilir.

## Nasıl çalışır?

```mermaid
flowchart TB
    A[Uygulamalar] --> B[Android VPN arabirimi]
    B --> C[AndroiDNS<br>telefonun içinde]
    C -->|bölünmüş, sırası değişmiş<br>ve sahte paketler| D{DPI}
    D -->|site adını göremez| E[İnternet]
```

Telefondaki bağlantılar VPN arabirimiyle uygulamaya gelir. Uygulama her bağlantı için gerçek
bir soket açar, ilk isteği böler, sırasını değiştirir veya önüne sunucuya ulaşmayan sahte paket
koyar. Geri kalan trafik olduğu gibi aktarılır. Şifre çözülmez, sertifika kurulmaz.

Canlı istatistikler ve site adları yalnızca bellekte tutulur, diske yazılmaz.

## Yöntemler

| Yöntem | Ne yapar? |
|---|---|
| **Türkiye (önerilen)** | Böler, ters sırada gönderir, kısa ömürlü sahte paket ekler, QUIC'i kapatır |
| **Güçlü** | Türkiye ayarına ek olarak site adını ortasından böler |
| **Mod 5-9** | GoodbyeDPI'nin güncel modları |
| **Mod 1-4** | GoodbyeDPI'nin eski modları: uyumludan hızlıya |

DNS için Yandex, Quad9 veya kapalı seçilebilir.

<details>
<summary><b>Pardus sürümünden farklar</b></summary>

Android root olmadan ham paket göndermeye izin vermez. Bu yüzden:

- **Yanlış sıra ve yanlış sağlama** kullanılamaz. Mod 6-9 ve Güçlü, bunların yerine site adını ve TLS kaydını böler.
- **IP kimliği süzgeci, eski HTTP numaraları ve sahte paket tekrarı** yoktur.
- **Engel sayfası ve kesme paketleri** süzülemez; onun yerine bağlantı başka bir bölmeyle yeniden denenir.
- **Sahte paketin** sunucuya varmayacağı her sunucu için önce ölçülür. Varacaksa gönderilmez.
- Komut satırı yoktur.

</details>

## Sınırlar

- Android'in VPN arabirimini kullandığı için başka bir VPN ile aynı anda çalışmaz.
- IP adresini gizlemez, IP düzeyindeki engeli aşmaz.
- DNS yönlendirmesi şifresizdir; sorguları seçilen sağlayıcı görür.
- Android 14'te (sanal cihaz) benzetilmiş dört DPI türüne karşı, Android 9'da (sanal cihaz) yalnızca engelsiz gerçek
  sitelerle denendi. Gerçek bir telefonda ve gerçek bir internet sağlayıcısının engelinde denenmedi.

## Geliştirme

JDK 21 ve Android SDK 36 gerekir.

```bash
./gradlew testDebugUnitTest   # birim testleri
./gradlew assembleRelease     # APK üretir
```

| Dosya | Görevi |
|---|---|
| `core/Engine.kt`, `Tls.kt`, `Http.kt` | İlk isteği nasıl böleceğine karar veren motor |
| `core/Tunnel.kt`, `TcpFlow.kt`, `UdpFlow.kt` | VPN arabiriminden gelen TCP ve UDP bağlantıları |
| `core/Distance.kt` | Sahte paketin sunucuya varmayacağını ölçer |
| `core/Settings.kt` | Yöntemler ve seçenekler |
| `vpn/` | VPN servisi, açılışta başlatma, ayar kaydı |
| `ui/` | Pencere, grafikler ve tablo |
| `tests/` | Motoru gerçek Linux çekirdeğinde DPI benzetimine karşı deneyen betikler |

İmzalı paket için `imza.properties` dosyası gerekir (`dosya`, `ad`, `parola`). Dosya yoksa imzasız APK üretilir.

`tests/` betikleri ağ ayarlarını değiştirir; yalnızca sanal makinede çalıştırın. DPI benzetimi
[PardusDPI deposundadır](https://github.com/AhmetKasimTekfidan/PardusDPI/blob/main/tests/dpi_sim.py).

## Teşekkür

Yöntemlerin kaynağı, ValdikSS ve katkıcılarının [GoodbyeDPI](https://github.com/ValdikSS/GoodbyeDPI)
projesidir. AndroiDNS bağımsız bir projedir; GoodbyeDPI ve Pardus ile resmî bir bağı yoktur.
