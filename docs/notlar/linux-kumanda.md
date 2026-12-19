# Linux kumanda (bilgisayar sürümü) — ayrıntılar

Bilgisayardaki TV Kumanda üzerinde çalışırken okunur. Kod ayrı depoda: `~/Projeler/tv-kumanda-linux` (orada da kısa
bir `CLAUDE.md` var).

## GÜNCEL DURUM (20 Aralık 2026) — önce burayı oku

- **Yalnızca yerelde.** Serif GitHub deposu istemedi; push yok, sürüm yok. Kurulum `./kur.sh` ile
  `~/.local/share/tv-kumanda` + uygulama menüsünde "TV Kumanda" (kaldırma: `./kur.sh kaldir`).
- **Çalışıyor (Serif'in Philips'inde denendi):** ağda bulma (50PUS8807/62, 192.168.1.143), eşleştirme ve bağlantı
  (ayar dosyasında eşleşme + pin + MAC kayıtlı). Ekran görüntüleriyle kontrol edildi: kumanda, TV paneli, alttan
  pencereler, yazma ekranı, eşleştirme.
- **Gerçek TV'de henüz denenmeyenler:** tuşların tek tek çalışması, ses çubuğu (fark kadar tuş), yazma (canlı, Türkçe),
  sesli arama (bilgisayar mikrofonu), Wi-Fi ile uyandırma, eşleştirmedeki yeni "Eşleştiriliyor…" göstergesi.
- **ADB eklendi (20 Aralık, Serif'in planı: 1. ve 2. adım):** isteğe bağlı ADB bağlantısı, uygulama satırı, kumandada
  4 araç kutusu, Araçlar sayfası (21 araç). Derlendi, testler geçti, önizleme resimleriyle bakıldı, `./kur.sh` ile kuruldu.
  **Gerçek TV'de hiç denenmedi** (ilk bağlantıda TV'de izin sorusu çıkacağı için Serif'siz denenmedi).
  Serif TV'de denedi, 3. adıma geçildi.
- **Hızlı mod ve fare eklendi (20 Aralık, 3. adım):** gerçek uygulama simgeleri ve adları, ⌄ → "Fare (ADB)", Ayarlar'da
  fare hızı. Derlendi, testler geçti, kuruldu; **gerçek TV'de denenmedi.** Sırada: Serif TV'de deneyecek (uygulama
  satırında gerçek simgeler, fare: imleç / tık / kaydırma, fare hızı yeterli mi), sonra TV'de şu an çalan.
- **Paylaşma fikri (20 Aralık, Serif sordu, karar verilmedi):** Serif "uygulama baya güçlü oldu, Linux'ta paylaşmak iyi
  mi" dedi. Önerim: şimdilik yerelde; önce gerçek TV'de deneme ve düzeltmeler, telefon uygulaması herkese açılınca
  GitHub'a koyup birlikte duyurmak (AUR kolay, Flathub sonra). Açık sorular: arayüz dili (telefonla birlikte karar),
  iki depodaki kopya kodun bakımı. Yayından önce depoda gizli bilgi taraması yapılacak. Serif "koy" demeden GitHub yok.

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

## ADB (20 Aralık 2026)

- **Neden kolay oldu:** telefondaki ADB kütüphanesi (`dadb`, akış denetimli kopya) Android'e bağlı değil; olduğu gibi
  `src/main/kotlin/dadb`'ye kopyalandı (okio 2.10.0 bağımlılığı). `TvSocket.create` Linux'ta `Platform.kt`'de.
- **Yapı:** kumanda tuşları yine Standart bağlantıdan (Türkçe harf orada); ADB yanında ayrı bir bağlantı, yalnızca
  araçlar, uygulama satırı ve dosyalar için. TV başına açılır/kapanır (`adb_<ip>` ayarı), anahtar TV panelinde seçili
  TV'nin altında ve ⚙️ Ayarlar'da. Standart bağlanınca ADB de kendiliğinden bağlanır. ADB anahtarı
  `~/.config/tv-kumanda/adbkey` (telefondakinden ayrı: TV bu bilgisayarı ayrıca onaylar). 2,5 sn'de bağlanamazsa
  "TV'deki izin sorusunu onayla" yazar.
- **Dosyalar:** `Adb.kt` (AdbLink: TvRemote'un hızlı modsuz hâli), `TvFiles.kt` (telefondakinin Uri yerine File
  hâli; indirme İndirilenler/TV Kumanda, `xdg-user-dir`), `TvTools.kt` (telefondaki TvTools + TvAdvanced birleşik),
  `SysInfo.kt` / `PerfStats.kt` (birebir kopya, testleriyle), `AdbUi.kt` (uygulama satırı, düzenleme, araç satırı,
  ADB anahtarı), `Tools.kt` (Araçlar sayfası, ortak parçalar), `FileTools.kt`, `SystemTools.kt` (araç sayfaları).
- **Hızlı mod (3. adım):** telefonda TV'ye uygulamanın kendi APK'sı gönderilip `KeyServer` çalıştırılıyor. Bilgisayarda
  Android SDK yok, yardımcı derlenemiyor; bu yüzden telefon uygulamasının **yayınlanmış v0.185 APK'sı** (GitHub sürümü,
  2,2 MB, Serif'in onayıyla) `src/main/resources/yardimci/tvkumanda-0.185.apk` olarak uygulamanın içinde. TV'de
  `/data/local/tmp/tvk-linux-0185.apk` (telefonunkiler `tvkumanda-*.apk`; ad farklı ki ikisi birbirinin dosyasını
  silmesin, aynı anda bağlı olabilsin). Yardımcı başlamazsa eski yol: baş harfli kutular, adlar paket adından, fare yok.
  **Telefonda `KeyServer.java` değişirse** buradaki APK'yı yeni sürümle değiştir, `HELPER_APK`/`SERVER_PATH`'teki
  sürüm numarasını artır (TV eski kopyayı silip yenisini alır).
- Uygulama listesi önbelleği (`apps_<ip>.txt`) yardımcının ham satırları: simgeler de saklanır, açılışta anında görünür.
- **Fare (`MouseUi.kt`):** ⌄ → "Fare (ADB)" yön dairesinin yerine fare yüzeyi koyar (o oturumluk, hatırlanmaz). Bilgisayar
  faresi alanın üstünde gezince göreceli hareket (`m dx dy`, kesirler biriktirilir), sol tuş basılı tut/bırak (`d`/`u`,
  tık ve sürükleme ikisi de), sağ tuş Geri, tekerlek `w ±1`. Alandan çıkınca basılı tuş bırakılır. Gönderim telefondaki
  `MouseQueue` ile (birikenler birleşir, kuyruk oluşmaz; birebir kopya, testiyle). Hız Ayarlar'da 5 kademe
  (`mouse_speed`). "30 kare" isteği yanlış anlaşılmıştı (Serif başka bir şey için söylemiş): saniyede 30 gönderim sınırı yok.
- **Araçlar sayfası:** pencerenin tamamını kaplar (⌄ menüsü → Araçlar, Daha fazla → Araçlar, Ctrl + A). Kumandadaki
  4 kutu aracı doğrudan açar; geri tuşu (ya da Esc) kumandaya döner. ADB isteyen araç ADB yokken açılmaz, sayfada
  ADB anahtarı gösterilir. Uyku zamanlayıcısı ve Panodan yaz ADB istemez.
- **Telefondan farklar:** ekran görüntüsü Resimler/TV Kumanda'ya; uyku zamanlayıcısı bilgisayarda çalışır (uygulama
  açık kalmalı), ADB varsa "uyu" tuşu (223), yoksa güç tuşu; yeniden başlatmadan sonra TV açılınca kendiliğinden
  bağlanır (~3 dk bekler); silme ve kaldırma gibi işlerde iki adımlı onay. Alınmayanlar: ekran kaydı, yansıtma,
  hoparlör, ekran süresi sınırı (TV'de nöbetçi APK ister), zamanlı açma, Ağ ve test araçları, linkten indirme.
- Dosya seçimi AWT `FileDialog` (KDE'de GTK penceresi).

## Dikkat (dersler)

- **ProGuard'lı küçültülmüş sürüm ağda bulmayı bozuyor** (createReleaseDistributable). `kur.sh` küçültülmemiş sürümü
  kurar (~165 MB). Küçültme istenirse önce JmDNS için keep kuralları denenmeli. Dispatchers.Main için
  `kotlinx-coroutines-swing` bağımlılığı şart (yoksa bağlantı sonucu pencereye hiç ulaşmıyordu).
- Terminalde çıkan "pure virtual method called" satırı sistemden geliyor, zararsız.
- **Denerken pencere açıp kapatma:** Serif aynı anda pencereyi kullanıyor olabilir (19 Aralık'ta eşleştirmesi yarıda
  kesildi). Ekranları görmek için pencere açmadan: `./gradlew test -Ponizleme=/klasör` (UiPreviewTest, resim çizer).
- Derleme yerelde: Java 17 kurulu, `./gradlew run` ile dene, `./gradlew test` ile testler.
