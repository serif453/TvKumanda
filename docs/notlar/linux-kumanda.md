# Linux kumanda (bilgisayar sürümü) — ayrıntılar

Bilgisayardaki TV Kumanda üzerinde çalışırken okunur. Kod ayrı depoda: `~/Projeler/tv-kumanda-linux` (orada da kısa
bir `CLAUDE.md` var).

## GÜNCEL DURUM (19 Aralık 2026) — önce burayı oku

- **Yalnızca yerelde.** Serif GitHub deposu istemedi; push yok, sürüm yok. Kurulum `./kur.sh` ile
  `~/.local/share/tv-kumanda` + uygulama menüsünde "TV Kumanda" (kaldırma: `./kur.sh kaldir`).
- **Çalışıyor (Serif'in Philips'inde denendi):** ağda bulma (50PUS8807/62, 192.168.1.143), eşleştirme ve bağlantı
  (ayar dosyasında eşleşme + pin + MAC kayıtlı). Ekran görüntüleriyle kontrol edildi: kumanda, TV paneli, alttan
  pencereler, yazma ekranı, eşleştirme.
- **Gerçek TV'de henüz denenmeyenler:** tuşların tek tek çalışması, ses çubuğu (fark kadar tuş), yazma (canlı, Türkçe),
  sesli arama (bilgisayar mikrofonu), Wi-Fi ile uyandırma, eşleştirmedeki yeni "Eşleştiriliyor…" göstergesi.
- Sırada (Serif isterse): ADB (uygulama satırı, araçlar, fare), TV'de şu an çalan.

## Nasıl yapıldı, neden

- **Yol:** Önce HoangTran0410/tv-remote'un bilgisayar uygulamasına bakıldı. O uygulamanın arayüzü web sayfası
  (yerel sunucu + webview); bizimki Compose olduğu için alınmadı. Sonra scrcpy / Waydroid da önerildi; Serif "kendimiz
  yapalım" dedi. Seçilen: **Compose Desktop**, ayrı depo, **yalnızca Standart bağlantı** (ADB'nin hızlı modu TV'ye
  APK'mızı gönderiyor; bilgisayarda APK yok, o yüzden sonraya).
- **Telefondan kopyalanan saf kod:** `AtvRemote.kt`, `AtvProtocol.kt`, `VoiceDsp.kt` (+ testleri). Android'e bağlı
  küçük parçalar Linux'ta `Platform.kt`'de: `Keys`, `TvSocket` (düz soket), `Store` (SharedPreferences yerine
  .properties), anahtarlar `~/.config/tv-kumanda` içinde, yalnızca kullanıcı okuyabilir. **Bu üç dosyada telefonda bir
  düzeltme yapılırsa Linux'a da taşınmalı.**
- **Arayüz telefondakinin karşılığı (Serif'in isteği):** `Glass.kt` (GlassUi; Mor tema sabit, Inter yazı tipi
  resources/font), `Remote.kt` (GlassRemote: üst şerit, mor gövde, yön dairesi, kaydırma yüzeyi, ses çubuğu),
  `TvPanel.kt` (TvPicker: kayıtlı TV'ler, ağda bulunanlar, IP ile ekle, ⋮ Adlandır / Bağlantıyı kes / Unut),
  `Sheets.kt` (Medya, Numaralar, Daha fazla, Ayarlar, yazma ekranı, eşleştirme, Toast). Simgeli tuşlarda fare üstüne
  gelince ad çıkar.
- **Telefondan farklar:** ADB isteyen parçalar yok (uygulama satırı, Uyg. Yöneticisi / APK / Dosya satırı, fare, fn,
  oyun kolu); araç satırı olmadığı için yön dairesi o alanı kullanır. Daha fazla'da fn/oyun kolu yerine Menü,
  TV ayarları (176), TV'de ara (84). Medya penceresinde Kanal +/−.
- **Ağda bulma:** JmDNS (Apache 2.0), `_androidtvremote2._tcp.local.`, bilgisayarın her ev ağı bağlantısında ayrı
  (docker/VPN arayüzleri hariç). Güvenlik duvarı UDP 5353'ü engellerse bulamaz; IP ile ekleme var.
- **Uyandırma:** Standart bağlantı MAC vermez; bağlandıktan sonra `/proc/net/arp`'tan okunur. Güç tuşu TV kapalıysa
  uyandırır, sonra ~25 sn TV'nin açılmasını bekleyip bağlanır.
- **Sesli arama:** Java Sound `TargetDataLine` (16 / 48 / 44.1 / 8 kHz denenir), `VoiceDsp` ile 8 kHz'e; akış
  telefondaki `startVoiceStream` ile aynı (1,5 sn sessizlikte durur).
- **Bilgisayar klavyesi:** oklar, Enter Tamam, Esc/Geri silme Geri, H Ana ekran, +/− ses, M sessiz, Boşluk oynat,
  0–9, K yazma ekranı, Ctrl+T TV paneli. Yazı yazılan pencerelerde kısayollar kapalı.

## Dikkat (dersler)

- **ProGuard'lı küçültülmüş sürüm ağda bulmayı bozuyor** (createReleaseDistributable). `kur.sh` küçültülmemiş sürümü
  kurar (~165 MB). Küçültme istenirse önce JmDNS için keep kuralları denenmeli. Dispatchers.Main için
  `kotlinx-coroutines-swing` bağımlılığı şart (yoksa bağlantı sonucu pencereye hiç ulaşmıyordu).
- Terminalde çıkan "pure virtual method called" satırı sistemden geliyor, zararsız.
- **Denerken pencere açıp kapatma:** Serif aynı anda pencereyi kullanıyor olabilir (19 Aralık'ta eşleştirmesi yarıda
  kesildi). Ekranları görmek için pencere açmadan: `./gradlew test -Ponizleme=/klasör` (UiPreviewTest, resim çizer).
- Derleme yerelde: Java 17 kurulu, `./gradlew run` ile dene, `./gradlew test` ile testler.
