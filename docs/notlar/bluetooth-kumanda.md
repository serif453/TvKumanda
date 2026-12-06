# Bluetooth kumanda modu — ayrıntılar

Araçlar → Deneysel → "Bluetooth kumanda" üzerinde çalışırken okunur.

## GÜNCEL DURUM (7 Aralık 2026 gece) — önce burayı oku

- **Telefondaki araç** (Araçlar → Bluetooth kumanda): kumandası olmayan Mi Stick'e kendiliğinden eşleşemiyor
  (Android uygulaması gerçek kumandanın yayınını ve NoInputNoOutput'u veremez). "Aksesuar ekle"ye ulaşılabilen
  cihazlarda çalışır. Değişmedi.
- **Linux bilgisayar aracı = çözüm, ayrı depoda:** `serif453/mi-box-mi-tv-stick-linux-remote`
  (yerelde `~/Projeler/mi-box-mi-tv-stick-linux-remote`; tek dosya `bt-kumanda.py` + `kur.sh` + README + `docs/images/`).
  Fabrika ayarlarındaki Mi TV Stick kurulum sihirbazından ilk denemede (10 sn) eşleşti, kurulum bu araçla yapıldı.
  Kurulum: `wget -qO- https://raw.githubusercontent.com/serif453/mi-box-mi-tv-stick-linux-remote/main/kur.sh | bash`.
  Serif'in bilgisayarında kurulu (`~/.local/share/tvkumanda/`, menüde BT Kumanda). İngilizce/Türkçe arayüz.
  Bu depoda `bilgisayar/` yalnızca yönlendirme.
- **Açık işler (Serif'in sırası değil, öneri):**
  1. Sosyal önizleme görselini Serif yükleyecek (GitHub → Settings → Social preview → `docs/images/social-preview.png`).
  2. XDA (Mi TV Stick bölümü) ve Reddit (r/AndroidTV, r/Xiaomi, r/linux) için İngilizce duyuru taslakları (gönderen Serif).
  3. Ubuntu canlı USB tarifi denenmedi (paketler hazır mı, pkexec şifresiz mi).
  4. Başka cihazlar: Mi TV Stick 4K, Mi Box S/4; özellikle Intel çipli bir bilgisayar.
  5. İsteğe bağlı `bt-kumanda rapor` modu (issue için sistem bilgisi).
  6. Çekirdek hatası (ACL bilinmeyen bağlantı → atılıyor) linux-bluetooth listesine btmon kaydıyla bildirilebilir.
- Sistem durumu: Serif'in `/etc/bluetooth/main.conf`'unda `JustWorksRepairing = confirm` var (program yazdı);
  sabahki `DeviceID = false` yedeğe dönüldüğü için gitti. Yedek: `/etc/bluetooth/main.conf.mibox-pnp-backup`.
- Yedek Mi kumandaları (XMRM-006) 8 Aralık'ta geliyor.

## Neden
- 6 Aralık 2026, Serif: Mi TV Stick'in kumandası kayıp, Stick Wi-Fi'a bağlı değil, HDMI-CEC kapalı. Kumanda
  eşleşmesi kumandada Home+Menu (bazı modellerde Home+Apps) ile başlıyor; Stick'te "kumanda eşleştir" ekranı
  kendiliğinden gelmiyor. İstek: telefon Bluetooth kumanda gibi davransın.
- Yol haritası olgunlaştırma olsa da Serif onayladı (gerçek bir sorunu çözüyor, küçük ekleme).

## Nasıl çalışıyor
- `BleRemote.kt`: telefon BLE çevre birimi (GATT sunucu) olur: HID over GATT (0x1812), cihaz bilgisi (0x180A, PnP
  orijinal Mi kumandasının değeri 01 1727 B932 09D7), pil (0x180F). Telefonun "HID cihazı" profiline
  (`BluetoothHidDevice`; bazı üreticiler kapatıyor) bağlı değil, yalnızca BLE yayın + GATT sunucu ister.
- `HidKeys.kt` (saf, `HidKeysTest`): rapor 1 tüketici tuşları (Home 0x223, Geri 0x224, Menü 0x40, ses, oynat),
  rapor 2 klavye (yön tuşları 0x4F–0x52, Enter = OK, yazma). ABD klavye düzeni; Türkçe harfler yazılamaz, arayüz uyarır.
- Eşleşme: 2 dk boyunca 15 sn'de bir sırayla "MI RC" ve "Xiaomi RC" adıyla, bağlanabilir yayın. Ana sinyal: HID UUID +
  üretici alanı `FF 00 00` (kimlik 0x0000, boş); ad tarama yanıtında (v0.181). v0.180'de yanlışlıkla `FF 00 01`
  (güç tuşunun uyandırma sinyali) ve ad ana sinyaldeydi. Ad, telefonun Bluetooth adı değiştirilerek verilir (normal uygulama başka yol bulamaz);
  kullanıcının adı `bt_remote` tercihlerinde saklanır, eşleşme bitince / durdurulunca / bağlantıdan 30 sn sonra /
  uygulama açılışında (`MainActivity.onCreate`) geri konur.
- Bağlanan cihaz, Rapor haritasını okuyunca ya da rapor bildirimini açınca "sahip" sayılır (saat gibi başka BLE
  cihazları karışmasın). Eşleşmiş cihazın adresi saklanır; "Eşleşmiş cihaza bağlan" 1 dk adsız yayın + doğrudan bağlanma.
- Tuşlar tek sırayla gider: her bildirim `onNotificationSent` onayını (en çok 300 ms) bekler.
- Pencere kapansa da bağlantı sürer; "Kapat" her şeyi kapatır.

## Araştırma (kaynaklar)
- Google'ın kumanda hizmeti (`com.google.android.tv.remote.service`) Mi Box S'te "Xiaomi RC" adını tarayarak eşleştirir
  (Gathin23/cleanyourtv, Mi Box S Android 12 örneği; kumanda VID/PID 2717:32b9).
- Mi TV Stick kumandası Home+Apps basılı tutulunca "Xiaomi RC" olarak görünür (Nura Wiki, xiaomi-aquaman).
- Orijinal kumandanın yayını (szakalkp-cyber/xiaomi-mibox-bt-remote, PROTOCOL.md): bayrak 05 (sınırlı keşfedilebilir),
  `03 FF 00 01`, kısa ad "MI RC", HID 1812, sınıf 000504, TX 0; yeniden bağlanmada `FF 00 00`. GAP adı "Xiaomi RC".
- Normal Android uygulaması sınırlı-keşfedilebilir bayrağını, sabit adresi, 0x0D/0xFE alanlarını ayarlayamaz
  (MDSHRIRAM/mi-tv-remote notları). Bu yüzden yayın birebir değil, en yakını.
- Bu projelerin hiçbirinde lisans yok: kod alınmadı, yalnızca protokol bilgisi kullanıldı.
- Kumandasız (Aksesuar ekle menüsü olmadan) kendiliğinden eşleşmeyi doğrulayan kaynak bulunamadı: ilk deneme bizimki.

## Denemeler (6 Aralık 2026, Serif: Honor BKQ-AN10, Android 17)
- v0.180 Mi Stick: hiçbir bağlanma denemesi gelmedi (kayıtta yalnızca "eşleşme başladı / kapatıldı").
- v0.180 Philips: "Aksesuar ekle" listesinde telefon görünüyor (yayın ve ad çalışıyor).
- MDSHRIRAM/mi-tv-remote (yayın `FF 00 00`, ad tarama yanıtında "MI RC"): Philips ve Mi Stick kodlu eşleşme ekranı
  açıyor. Telefondan başlatılan klasik eşleşmede (v1.3.0 "Find your TV") Stick listede "MiTVStick" olarak görünüyor,
  ama Stick'te "Eşleştir" onayı gerekiyor → kumanda yok → telefonda "PIN veya anahtar kodu yanlış".
- Neden: eşleşme türü cihazların "ekran/tuş var mı" (IO yeteneği) cevabına göre seçilir; telefon "ekranım var" der,
  normal uygulama bunu değiştiremez. Gerçek kumanda "yok" der → Stick sormadan eşleşir. Google kumanda hizmetinin
  kendi tanıdığı adlarda onayı kendisinin verip vermediği bilinmiyor; v0.181 bunu dener ve kayda eşleşme türünü yazar.
- Stick'te HDMI-CEC kapalı (Philips'te EasyLink açık, Stick ARC girişinde) → Philips kumandası Stick'e ulaşmıyor.

- v0.181 Mi Stick (04:35, tam 2 dk): yayın her 15 sn'de doğru adla başladı ("MI RC" / "Xiaomi RC"), ama hiçbir cihaz
  bağlanmadı, eşleşme isteği de gelmedi. **Sonuç:** Stick'in arka plandaki kendiliğinden eşleşmesi telefonun yayınına
  tepki vermiyor (muhtemelen gerçek kumandanın sınırlı-keşfedilebilir bayrağı / sabit adresi gerekiyor; normal
  uygulama veremez). Bu yol kapandı; Serif'e eski Wi-Fi'ı geri getirme ya da yedek kumanda önerildi.
- Linux bilgisayar (CachyOS, BlueZ, szakalkp-cyber/xiaomi-mibox-bt-remote, 6 Aralık 05:00): Stick klasik Bluetooth'ta
  `MiTVStick` olarak görünür. Bilgisayar "Xiaomi RC" yayınlarken Stick kendiliğinden bağlanmadı (kısa deneme).
  Bilgisayardan eşleşme: KeyboardDisplay ile kodlu onay; **NoInputNoOutput ile kodsuz ama yine "Eşleştirilsin mi?"
  onayı** (`AuthenticationCanceled`). Android, dışarıdan gelen kodsuz eşleşmede de onay ister; onaysız eşleşme
  ancak Stick'in kendisi eşleşmeyi başlatırsa (kendiliğinden eşleşme) olur. Gerçek kumandanın eşleşme yayınını
  birebir (sınırlı-keşfedilebilir bayrak, sınıf 000504) ham HCI ile göndermek denenmedi; yedek kumanda geliyor.
- **Ham HCI ile birebir eşleşme yayını (05:10) — EŞLEŞTİ, ONAYSIZ.** `mi_esles.py` (sohbette verildi, depoda yok):
  eski tip bağlanabilir ADV_IND, bilgisayarın kendi adresi; veri `02 01 05 | 03 FF 00 0x | 06 08 "MI RC" | 03 02 12 18 |
  04 0D 04 05 00 | 02 0A 00` (kaydedilen uyandırma sinyalinden FE alanı çıkarılmış; A=FF 00 00, B=FF 00 01,
  C=ad "Xiaomi RC"), tarama yanıtı "Xiaomi RC", 40 sn'de bir çeşit değişir. xiaomi_rc.py (NoInputNoOutput ajanı) ayrı
  pencerede açıktı. Stick eşleşmeyi kendisi başlattı, onay sormadı, kurulumda ülke ekranına geçti. Hangi çeşidin
  tuttuğu not edilmedi (ilk turun içinde).
  - Ama tuşlar gitmedi: btmon'da Stick hiç `Write Request` (bildirim aboneliği) yapmıyor, `Handle Value Notification`
    0; Stick bağlanınca HID servisine dokunmuyor (görülen birkaç okuma büyük ihtimalle bilgisayarın kendi istemcisi).
    Rol: bilgisayar Peripheral (doğru). Program arada birkaç kez yeniden başlatıldı; temiz yeniden eşleşme denemesinde
    (bilgisayarda bond silindi) Stick eski bağıyla bağlandı, yeni eşleşme olmadı. Sonraki fikirler: Stick'te bond
    silinmeden temiz eşleşme mümkün değil; gerçek kumanda gelince btmon ile gerçek eşleşme + HID kurulumu kaydedilip
    karşılaştırılacak (Stick'in HID'i neden açmadığı).
  - Yeni kimlik denemesi (06:00): `fix_bluez_pnp.py --apply` (BlueZ'in kendi DIS'i kapalı), `btmgmt bredr off` +
    `static-addr C0:4B:31:5A:7E:21` (yalnızca BLE, yeni kimlik). Ham HCI ile rastgele adres verince SMP "Confirm value
    failed" (kernel adresi bilmiyor). `btmgmt add-adv -c -l -d 03ff000006084d4920524303021218040d040500020a00
    -s 0a095869616f6d69205243 1` ile (kernel yönetir, `-l` sınırlı keşfedilebilir bayrağı) eşleşme tamamlandı
    (`Bonded: True`), ama Stick sonra kopup bağlanmayı sürdürdü, tuşlar yine gitmedi. Devam: btmon ile eşleşme sonrası
    Stick'in GATT trafiği (HID keşfi / CCCD yazımı var mı) ve gerçek kumandanın kaydıyla karşılaştırma.
  - Son tur (06:15): yeni adres (…7E:22) ve eski adres (…7E:21) ile 60/120 sn kayıt: Stick hiç bağlanmadı (kayıt boş).
    Tahmin: Stick'te …7E:21 eşleşmiş kumanda olarak duruyor → yeni kumanda aramıyor; ya da Stick uykuya geçti.
  - **Yeni güçlü tahmin (HID neden açılmıyor):** gerçek kumandanın profilinde Google ATVV servisi
    `ab5e0001-5a21-4f05-bc7d-af01f617b664` var ve Box onun bildirimlerini açmış (CCCD 0100). Google kumanda hizmeti
    eşleşmeden sonra bu servise "get caps" yazıyor olabilir (Write Command, ab5e0002); emülatör bu yazmaları
    reddediyor ("Niezaimplementowane polecenie") → cevapsız kalan Stick bağlantıyı kesip yeniden deniyor (görülen
    döngü). Sonraki denemede btmon'da `Write Command` + ab5e handle'ları aranmalı; gerekirse ATVV caps cevabı
    taklit edilmeli (Google ATVV belgesi).
  - **Projenin kendi test notları (HARDWARE_TESTS.md) aynı sorunu yaşamış:** emülatör yeniden başlatılınca Android'in
    HID Host'u yavaş/başarısız yeniden bağlanmış; çözüm için Bluetooth yeniden başlatma ve ADB ile **açık HID profil
    bağlantısı** gerekmiş ("one-time profile connect after installing/restarting the bridge"). Bizde Stick'te Wi-Fi/ADB
    olmadığı için bu adım yapılamadı; emülatörü birkaç kez yeniden başlatmamız da durumu kötüleştirmiş olabilir.
    Kumanda gelip Stick Wi-Fi'a bağlanınca: emülatör tek süreçte açık kalsın, gerekirse ADB ile HID profil bağlantısı. Not: CachyOS'ta varsayılan kabuk fish; bash komutları için önce `bash`.
- Araç yine de "Aksesuar ekle"ye ulaşılabilen cihazlarda Wi-Fi'sız kumanda olarak kalıyor (Philips'te tuşlar henüz denenmedi).

## Denenecekler / sonra
- Serif'in Honor telefonu + Mi TV Stick'te ilk deneme (v0.180). Olmazsa: teşhis kaydına bak ("BT kumanda:" satırları).
- Olmazsa sıradaki fikirler: eşleşmeyi telefondan başlatmak (Stick'i tarayıp `createBond`), klasik HID
  (`BluetoothHidDevice`) yedeği, fare (imleç) raporu.

## BT Kumanda penceresi + kendi GATT sunucumuz (6 Aralık 15:40) — bilgisayar yeniden başlasa da çalışıyor

Kod: `bilgisayar/bt-kumanda.py` (tek dosya: pencere + sunucu + pkexec yardımcı; ilk hali üç ayrı dosyaydı), `README.md`.
`bilgisayar/**` Android derlemesini tetiklemez (`build.yml` paths-ignore).

- **Asıl sorun (emülatörle):** Stick (Android) tuş raporlarına yalnızca o kumandayla **ilk** eşleşmede abone olur
  (8 CCCD yazımı). Sonraki her bağlantıda yalnızca tüketici raporunun CCCD'sini (0x003c) okur, "01 00" bekler;
  "00 00" görürse yeniden abone olmaz, tuşları da dinlemez. BlueZ CCCD durumunu yalnızca bellekte tutar
  (diske yalnızca Service Changed CCC'si yazılır), emülatör/bluetoothd yeniden başlayınca "00 00" der.
  Stick'te "Unut" bile bu ezberi silmedi (14:42'de taze eşleşmeden sonra da 0x003c'yi okudu, yazmadı).
- **İkinci tuzak:** BlueZ dış GATT uygulamasına her kayıtta bir sonraki boş numarayı verir; emülatör yeniden
  başladıkça HID 0x002c'den 0x0400'lere kaydı, Stick'in ezberlediği 0x003c "Invalid Handle" oldu.
- **Denenip çöpe atılan:** ham HCI ile ATT bildirimi göndermek (paket Stick'e ulaştı, Android CCCD kapalı diye yok
  saydı; üstelik çipin paket sayacını bozup "Read Remote Features" takılmasına yol açtı → çip kapat/aç gerekti).
  Bu yüzden `bt_gonder.py` silindi; çekirdeği atlayan gönderim bir daha yapılmamalı.
- **Çözüm, `bt_sunucu.py` (root gerekmez):** ATT kanalını (L2CAP LE, CID 4) bluetoothd'den **sonra** dinler —
  çekirdek sabit kanalı listedeki ilk (en son açılan) dinleyiciye verir, bluetoothd'ninki atlanır. Tabloyu
  13:53'teki ile birebir kurar: 0x0001–0x0014 bluetoothd'nin kendi servisleri (GAP, GATT, BLE-MIDI), 0x0015'ten
  itibaren profil (`xiaomi-rc-profile.json`) BlueZ kuralıyla (bildirim, değer, CCCD, diğer tanımlayıcılar);
  13:53 kaydıyla 141 öznitelik karşılaştırıldı, fark 0. CCCD okuması hep "01 00"; tuşlar normal bildirim.
  Eşleşme/şifreleme/anahtarlar bluetoothd'de kalır; sunucu D-Bus'tan NoInputNoOutput ajanı (yalnızca hedef
  Stick) + "Xiaomi RC" yeniden bağlanma yayını kaydeder.
- **Kabul edilince şifreleme iste** (`BT_SECURITY` MEDIUM): Stick çevre birimden Security Request bekliyor;
  gelmezse sessiz kalıyor, çekirdek boştaki bağlantıyı 2 sn'de kesiyor, birkaç denemeden sonra Stick anahtarı
  bozuk sayıp yeniden eşleşmeye kalkıyor.
- **`JustWorksRepairing = confirm`** (`bt_hazirla.sh` bir kez yazar, bluetoothd'yi yeniden başlatır): varsayılan
  `never`, eşleşmiş Stick'in yeniden eşleşmesini sormadan reddediyordu ("Passkey entry failed").
- **Doğrulanan (Serif):** sunucuyla taze eşleşme → tuşlar; sunucu yeniden başlatma + `systemctl restart bluetooth`
  + bredr off sonrası Stick kendiliğinden bağlandı → tuşlar gitti; pencereyle Aksesuar ekle → tuşlar.
- **Bilinen sınırlar:** Stick "baştan eşleşme" moduna düşerse eşleşme isteğini bağlantıyla aynı anda atıyor,
  Realtek çip bu ilk paketi kaçırabiliyor → Stick'te Aksesuar ekle → Xiaomi RC ile elle eşleştirmek en güvenlisi.
  bluetoothd sunucu açıkken yeniden başlarsa kanal yine ona geçer (pencere yardımcıdan gelen bu adımda sunucuyu
  yeniler; dışarıdan yeniden başlatmayı sunucu henüz fark etmiyor). Pencere kapatıp açma ve gerçek bilgisayar
  yeniden başlatması pencereyle ayrıca denenmedi (sunucu + bluetoothd yeniden başlatma terminalde denendi).
- 18:13 gerçek durum: bilgisayar uykudan uyanınca bluetoothd yeniden başladı (bredr yine açık, yayın düştü, ATT
  kanalı yine bluetoothd'de); sunucu açık göründü ama çalışmadı. Pencerede Durdur → Bağlan ile toparlandı, Stick
  kendisi bağlandı, tuşlar gitti (Serif doğruladı).
- **Uyku sonrası yenileme (18:30, yapıldı):** sunucu D-Bus'ta `org.bluez` sahibinin kaybolmasını
  (NameOwnerChanged) görünce `BLUEZ_YENIDEN` yazıp 3 koduyla çıkar; pencere 3 sn sonra Bağlan'ı kendisi yapar
  (pkexec şifresi bir kez daha sorulur). Sunucu açılışta adaptörü 20 sn'ye kadar bekler. Serif `systemctl restart
  bluetooth` ile denedi: Stick 6 sn'de geri bağlandı, tuşlar gitti.
  - Ek tuzak: uykudan uyanınca USB çip yeniden tanınıp **hci0 → hci1** oldu; `btmgmt` varsayılan 0'a gittiği için
    "Invalid Index" (BLE'ye alma ve eşleşme yayını başarısız, tuşlar yine gitti çünkü sunucu adaptörü D-Bus'tan
    buluyor). `bt_hazirla.sh` artık birincil denetleyicinin numarasını `btmgmt info`'dan bulup `--index` veriyor.
  - Stick bağlıyken yalnızca yayın başarısız olursa pencere kırmızı değil yeşil + uyarı gösterir.
- **Otomatik cihaz bulma (19:05, yapıldı):** `--hedef` boşsa sunucu "eşleşme modu"nda: ajan ilk eşleşen cihazı
  kabul edip `YENI_HEDEF` yazar; eşleşmiş bir cihaz bağlanıp konuşursa (eşleşme olmadan) o da kaydedilir. Pencere
  adresi `QSettings`'e yazar, adı `bluetoothctl info` Alias'tan gösterir; "Başka cihaz eşleştir" kaydı unutur ve eski
  bağlantıyı koparır (eşleşme kayıtları kalır). Serif denedi: koparma sonrası Stick 2 tur "bağlanıp 30 sn konuşmadan
  kopma" döngüsüne girdi, Stick'te açık ayar ekranından Geri ile çıkınca yeniden eşleşti (`JustWorksRepairing =
  confirm` yolu ilk kez gerçekten çalıştı), MiTVStick kaydedildi, 8 abonelik geldi.
  - Pencere bu döngüyü (2 kez konuşmadan kopma) görünce "Stick yeniden eşleşmek istiyor" ipucu gösterir.
- **Gömülü sade profil (19:18, yapıldı, varsayılan):** `bt_sunucu.gomulu_profil()`: pil (%100), cihaz bilgisi (9
  özellik, kendi değerlerimiz, PnP 0x02/1D6B/0246 = BlueZ'in varsayılanı; `--xiaomi-kimlik` ile 2717:32B9), tuş
  servisi (HID bilgisi, kontrol noktası, protokol modu, **kendi yazdığımız** rapor tanımı: Consumer Control, Report
  ID 1, 3 × 16 bit dizi; HOGP açılış klavyesi giriş/çıkış; tuş raporu). 61 öznitelik (0x0001–0x003d). Numaralar
  gerçek kumandanın standart HOGP sırasıyla aynı olduğu için bu Stick'in ezberiyle uyumlu: tuş raporu 0x003b, CCCD
  0x003c, pil CCCD 0x0018, açılış klavyesi CCCD 0x0037. Xiaomi'ye özel E0 raporu (Stick yeniden bağlanırken 0x0064'ü
  okuyordu) yok; sorun çıkarmadı. Profil dosyası artık isteğe bağlı (pencerede boş = gömülü).
  - Serif denedi: pencere kapatıp açınca Stick yine "yeniden eşleşme" takılmasına girdi; Stick'te "Unut" seçeneği
    çıkmadı, Stick doğrudan **animasyonlu kumanda eşleştirme ekranını** açtı (kumandasız Stick'in gördüğü ekran).
    Bağlan (3 dk yayın) → 11 sn'de onaysız eşleşti, 0x0037 + 0x003c aboneliği, tuşlar gitti. Durdur → Bağlan:
    Stick aynı saniyede eşleşmeden bağlandı, tuşlar gitti. Yani en kötü senaryo dış dosya olmadan çalışıyor.
- **btmgmt bağımlılığı kalktı (19:30):** `bt_hazirla.sh` yerine `bt_hazirla.py`: çekirdeğin mgmt kanalına
  (`socket(AF_BLUETOOTH, SOCK_RAW, BTPROTO_HCI)`, `bind((0xFFFF, HCI_CHANNEL_CONTROL=3))`) doğrudan komut: Read Index
  List 0x0003, Read Info 0x0004 (geçerli ayarlar ofset 13), Set Powered 0x0005, Set SSP 0x000B, Set BR/EDR 0x002A,
  Set Static Address 0x002B, Add/Remove Advertising 0x003E/0x003F (bayrak 0x01 bağlanabilir | 0x04 sınırlı
  keşfedilebilir, süre 180). Okuma komutları root istemez (`bt_hazirla.py bilgi`), yazma komutları "izin yok" (0x14).
  Çekirdek hata kodları Türkçe mesaja çevriliyor. **Tuzak:** BR/EDR kapatılınca çekirdek SSP'yi de kapatıyor, açınca
  geri açmıyor → `geri` SSP'yi elle açar (yoksa kulaklık gibi klasik cihazların güvenli eşleşmesi bozulur).
- **Eşleştirme animasyonuna düşme ve eşleşme yayını kuralı (19:45):** Stick, tuş servisi sunmayan bir bilgisayara
  (sunucu kapalı, ama bir yayın açık) bağlanırsa "kumandam bozuldu" deyip eşleştirme animasyonuna düşüyor ve
  "yeniden eşleşme" takılmasına giriyor. İki kaynak bulundu: (a) her Bağlan'da açılan 3 dk mgmt eşleşme yayını, sunucu
  kapandıktan sonra da açık kalıyordu; (b) "normale döndür"de yardımcı sunucudan önce çalışınca, çip açılırken
  bluetoothd sunucunun D-Bus yayınını yeniden açtı, Stick bağlandı, sonra sunucu kapandı. Çözüm: eşleşme yayını
  yalnızca gerektiğinde (kayıtlı cihaz yok, Stick takıldı ya da sunucu açıkken tekrar Bağlan); eşleşmiş Stick
  sunucunun kendi D-Bus yayınıyla bağlanıyor (o yayın sunucuyla birlikte kalkar). "Normale döndür": önce sunucu,
  sonra yardımcı. Serif denedi: Bağlan → anında; normale döndür (ssp br/edr, animasyon yok) → Bağlan → aynı saniyede.
  Ayrıca Stick animasyon ekranındayken yalnızca sunucunun D-Bus yayınıyla (mgmt eşleşme yayını olmadan) eşleşti.
  Kalan küçük risk: eşleşme yayınının açık olduğu 3 dk içinde "normale döndür"e basılırsa şifre sorulurken Stick
  sunucusuz bilgisayara bağlanabilir.
- **Tek dosya (19:57, yapıldı):** `bilgisayar/bt-kumanda.py` = pencere (GTK 3, PyQt6 yerine; Ubuntu canlı USB'de
  hazır gelsin diye) + `sunucu` + `hazirla` modları. pkexec `sys.executable bt-kumanda.py hazirla …` çağırır (root
  kullanıcı klasöründeki dosyayı okuyabilir; AppImage'ta FUSE yüzünden okuyamazdı). dbus/gi isteğe bağlı yükleniyor;
  eksikse dağıtıma göre (apt/dnf/pacman/zypper) kurulum komutu yazılıyor. Ayarlar `~/.config/tvkumanda/bt-kumanda.json`
  (eski QSettings'ten devralınır). "Uygulama menüsüne ekle" `.desktop` yazar. Tablolar eski sunucuyla birebir aynı
  (gömülü ve Xiaomi profili); Serif denedi: Bağlan, oklar, normale döndür (ssp), Bağlan. Eski üç dosya silindi.
  README'de indirme linki (raw.githubusercontent) ve Ubuntu canlı USB tarifi (denenmedi).
- **Tek satırlık kurulum (20:10, yapıldı):** `bilgisayar/kur.sh` (`wget -qO- …/kur.sh | bash`; Ubuntu'da curl
  varsayılan yok). Programı `~/.local/share/tvkumanda/` altına indirir, `bt-kumanda.py denetle` ile eksikleri (dbus,
  gi, GTK 3, pkexec, bluez) ve dağıtıma göre komutu alır, onay sorup kurar, `bt-kumanda.py menu` ile menüye ve
  `~/.local/bin/bt-kumanda`'ya ekler, açar. `--kaldir`. `| bash` ile stdin betiğin kendisi olduğu için sorular ve
  paket yöneticisi `/dev/tty`'den beslenir (açılamazsa /dev/null). Geçici ev klasöründe ve sahte eksik paketle
  denendi; Serif'in bilgisayarında gerçek tek satırla (GitHub'dan) kuruldu, açıldı, Stick bağlandı (20:09). Ubuntu
  canlı USB'de ve eksik paketli gerçek bir dağıtımda henüz denenmedi.
- **Komple kaldırıp yeniden kurma (20:21, Serif denedi):** GitHub'dan `--kaldir`, ayarlar/kayıt/bilgisayardaki eşleşme
  silindi, `main.conf` sabahki yedeğe döndü (DeviceID ve JustWorksRepairing satırları gitti), Stick'te Xiaomi RC
  unutuldu; tek satırla kuruldu → Bağlan: `main.conf` yeniden yazıldı, eşleşme modu, yayın; ilk denemede Stick 30 sn
  sessiz kalıp koptu (kayıp eşleşme paketi), Aksesuar ekle'ye girince (animasyon açıldı) eşleşti, MiTVStick kaydedildi,
  tuşlar gitti. `DeviceID = false` gerekmiyor (cihaz bilgisini kendi sunucumuz veriyor).
- **Sessiz bağlantı süresi (20:25):** sunucu, Stick bağlanıp 6 sn içinde hiç konuşmazsa (`SESSIZ`) bağlantıyı bırakır;
  Stick 30 sn SMP zaman aşımını beklemeden yeniden dener. Normal bağlanmada Stick ilk saniyede konuşuyor (bugünkü
  tüm kayıtlar). Kayıp paket durumunda işe yarayıp yaramadığı henüz görülmedi.
- **Tek satırla güncelleme (20:25, Serif denedi):** pencere "normale döndür" ile kapatıldı, tek satır yeniden
  çalıştırıldı (dosya üstüne yazıldı, ayarlar kaldı), Bağlan: Stick kendiliğinden yeniden eşleşti (bluetoothd
  `JustWorksRepairing = confirm` ile ajana sordu, sunucu onayladı), Stick'te bir şey yapmadan tuşlar gitti.
- **FABRİKA AYARI TESTİ GEÇTİ (22:31, Serif):** bilgisayarda her şey silindi (program, ayarlar, eşleşme, `main.conf`
  yedeğe döndü), Stick TV Kumanda ile fabrika ayarlarına alındı. Stick açılınca HDMI-CEC Philips'i kapattı (fabrika
  ayarında Stick'te CEC açık geliyor; kumandasız kalınca TV kumandası da işe yarayabilir). Kurulum sihirbazının
  kumanda eşleştirme animasyonu açıkken tek satırla kurulan programda Bağlan: 3 deneme boşa gitti, 4.'de
  (22:31:35) eşleşti, MiTVStick kaydedildi, tuşlar gitti; Serif Stick'in kurulumunu (dil, Wi-Fi, hesap) ve ADB'yi
  bu programla tamamladı. Kayıt: `/tmp/bt_fabrika.snoop` (yeniden başlatınca gider).
  - **Neden birkaç deneme:** Stick eşleşme isteğini (SMP Pairing Request) bağlantıyla neredeyse aynı anda atıyor;
    Realtek çip "LE Connection Complete" olayını ve ACL paketini USB'nin farklı uç noktalarından iletiyor, paket
    bazen önce varıyor → çekirdek `ACL packet for unknown connection handle 24` deyip atıyor (3 kez görüldü),
    Stick 30 sn SMP zaman aşımı bekliyor. Kayıtta her başarısız denemede "Pairing Request" satırı "Connection
    Complete"ten önce. Bizim kodla düzeltilemez (çekirdek/çip sırası); yalnızca deneme sıklığı artırılabilir.
  - 6 sn'de soketi bırakmak işe yaramadı (bekleyen SMP bağlantıyı 30 sn tutuyor). Düzeltme (22:32): sessiz
    bağlantıda sunucu `Device1.Disconnect` ile bağlantıyı gerçekten koparıyor; Stick yeniden dener. Henüz bir kayıp
    paket durumunda görülmedi.
- **Kök neden bulundu: USB güç tasarrufu (22:49).** Ölçüm: başarısız denemelerde Pairing Request "LE Enhanced
  Connection Complete"ten ~2,5 ms önce geliyor; başarılıda 27 ms sonra. Çipin USB `power/control` = `auto`
  (2 sn boşta uyku). Eşleşme yayını sırasında host trafiği olmadığından USB uykuya geçiyor; Stick bağlanınca çip
  uyandırıyor, uyanırken bulk (ACL) uç noktası interrupt (olay) uç noktasından önce cevap verebiliyor. Çekirdekte
  `CONFIG_BT_HCIBTUSB_POLL_SYNC=y` var ama sırayı yalnızca USB uyanıkken koruyor. Düzeltme: yardımcı Bağlan'da
  `/sys/class/bluetooth/hciN/device/../power/control` = `on` (önceki değer `/run/tvkumanda-usb-guc`), `geri`'de
  eski değere döner. Deneme: bilgisayardaki eşleşme 3 kez silindi (Stick eski anahtarla gelir, 6 sn sessiz →
  koparılır, ikinci bağlantıda baştan eşleşir): 3/3 çekirdek hiç paket atmadı, 23–35 sn'de eşleşti ve abone oldu.
  Fabrika/kurulum ekranı senaryosunda ayrıca doğrulanmalı. Kalıcı düzeltme çekirdekte olmalı (bilinmeyen bağlantıya
  ait ACL'yi kısa süre bekletmek): linux-bluetooth listesine btmon kaydıyla bildirilebilir.
- **Doğrulandı: ikinci fabrika ayarı testi (22:57, Serif).** Aynı 10 adım, USB güç tasarrufu düzeltmesiyle: Stick
  kurulum sihirbazının kumanda animasyonundayken Bağlan'dan 10 sn sonra **ilk denemede** eşleşti (BAGLANIYOR →
  YENI_HEDEF → ESLESME → BAGLANDI aynı saniyede), çekirdek hiç paket atmadı, kurulum bu programla tamamlandı.
  Önceki testte (güç tasarrufu açık) 4 deneme / ~3 dk sürmüştü. "Normale döndür" güç tasarrufunu `auto`'ya geri
  aldı (doğrulandı). Kayıt: `/tmp/bt_fabrika2.snoop`.
- Pencere: süreç çıktısı `readline()` ile okununca aynı anda gelen ikinci satır bir sonraki veriye kadar bekliyordu
  (KOPTU 20 sn geç); artık ham okunup satırlara bölünüyor.
- **Ayrı depo (23:45):** `serif453/mi-box-mi-tv-stick-linux-remote` (herkese açık, GPL-3.0, İngilizce + Türkçe README,
  konu etiketleri). Ad Serif'in seçimi (aramada bulunsun). Kod oraya taşındı; burada `bilgisayar/kur.sh` yeni betiğe
  yönlendirir, `bilgisayar/README.md` yönlendirme.
- **İngilizce arayüz (7 Aralık, yeni depoda):** sistem diline göre Türkçe/İngilizce (`BTK_LANG=en|tr` ile zorlanır);
  metinler `t('tr', 'en')`. pkexec ortamı sildiği için dil yardımcıya `--dil` parametresiyle gider. İç mesaj adları
  sabit kaldı, yalnızca eşleşme onayı/iptali `ESLESME_OK` / `ESLESME_IPTAL` oldu. Kurulum betiği iki dilli
  (`--uninstall` de var), menüde İngilizce ad "Mi Box Remote". Serif İngilizce pencereyle gerçek Stick'te denedi:
  bağlandı, tuşlar gitti, kapatınca Bluetooth normale döndü.
- **Hedef (Serif, 6 Aralık akşam):** kumandası kayıp, Wi-Fi'sız bir Mi TV Stick / Mi Box sahibi programı indirip
  doğrudan bağlanabilsin. Sıra: (0) ~~uyku sonrası yenileme~~ yapıldı;
  (1) ~~otomatik cihaz bulma~~ yapıldı; (2) ~~gömülü sade profil~~ yapıldı; (3) ~~`btmgmt`
  bağımlılığını kaldırma~~ ve ~~tek dosya~~ yapıldı; (4) Windows/Mac için Ubuntu
  canlı USB tarifi; (5) başka cihaz/adaptörlerde deneme (XDA/Reddit), paylaşılabilir teşhis kaydı.
  Test fikri (Serif): Stick'i sıfırlamadan Xiaomi RC'yi unut + yeniden başlat; Wi-Fi'ı unutturma (ADB emniyet),
  HDMI-CEC'i açıp Philips kumandasıyla doğrula. Bu, fabrika ayarından farklı olarak Android'in HID ezberini silmez.
- Eski emülatör yolu (`temiz_deneme.sh`, `kumanda.sh`) yalnızca kayıt için duruyor; `kumanda.sh <boru>` sunucunun
  girişine de yazabilir.

## ÇALIŞTI (6 Aralık 13:55): bilgisayar Mi Stick'e kumanda oldu, tuşlar gidiyor

- **Asıl engel bulundu:** BlueZ (5.88) GATT sunucusunu çipin **gerçek (public) adresine** bağlar; `static-addr` yalnızca
  gerçek adresi olmayan çiplerde kullanılır (bluetoothd yeniden başlayınca da gerçek adrese döner). static-addr ile
  Stick eşleşiyordu ama eşleşmeden hemen sonraki "servislerin ne?" sorusu (`Read By Group Type Request`) **hiç
  cevaplanmadı**, çekirdek boşta kalan bağlantıyı 2-4 sn'de kendisi kesti ("Connection Terminated By Local Host").
  Sabahki "Stick HID'e dokunmuyor / kopup bağlanıyor" döngüsünün sebebi buydu, Stick ya da ATVV değil.
  Serif'in Realtek çipi (0bda:c123) gerçek adres değiştirmeyi desteklemiyor.
- **Tutan tarif:** gerçek adres 50:C2:E8:CA:E8:6A + `bredr off` (yalnızca BLE), `static-addr 00:00:00:00:00:00`,
  sade profil (180A/180F/1812; ATVV/OTA/a00a çıkarıldı, yedek `xiaomi-rc-profile.json.yedek`), emülatör önce, sonra
  `btmgmt add-adv -c -l ...`. Stick (05:10'da bu adresle eşleşmiş olmasına rağmen) yeniden eşleşti, HID raporlarının
  bildirimlerini açtı (12 Write Request), `down down up` Stick ekranında seçimi oynattı (Serif doğruladı).
  Betik: `bluetooth-kumanda-araclar/temiz_deneme.sh` (bluetoothd yeniden başlatma adımı yok, gerekmez);
  klavyeden kumanda: `kumanda.sh` (oklar, Enter, Backspace, h…). Kayıt: `~/bt-deneme-1353/`.
- Fiş çekme / eski kimliği boşa düşürme adımı gerekmedi.
- Küçük not: Stick çıkış raporuna (2a4d, 20 bayt) yazıyor, emülatör reddediyor; tuşları etkilemedi.
- **Telefona etkisi:** Android'de uygulama BLE çevre biriminde kendi adresini seçemez (rastgele adres), Stick'in
  telefon yayınına tepki vermemesi ayrı bir konu (sınırlı-keşfedilebilir bayrak). Bu sonuç telefon aracını doğrudan
  düzeltmez; ama "eşleşip tuşların gitmemesi" görülürse önce GATT cevabı veriliyor mu bakılmalı.
- Sırada: Stick'i kurulumdan geçirip Wi-Fi'a bağlamak (sonra Standart/ADB bağlantıyla TV Kumanda'dan yönetilir).

## Devam planı (6 Aralık öğlen; Serif başka hesaptan devam edecek) — ESKİ, yukarıdaki sonuçla aşıldı

**Durum (06:30):** Mi TV Stick ülke seçim ekranında (kurulum sihirbazı). Kumandası yok, Wi-Fi/ADB yok. Yedek XMRM-006
kumandalar ~8 Aralık'ta geliyor. Serif'in bilgisayarı: CachyOS + KDE, **varsayılan kabuk fish** (bash komutları için
önce `bash` yazdır; çok satırlı blokları ve `for`/`$( )` içerenleri hep bash'te çalıştır). Adaptör hci0, genel adres
50:C2:E8:CA:E8:6A. Stick: `B8:C6:AA:71:86:F1` (MiTVStick, klasik + BLE aynı adres). Proje klasörü:
`~/xiaomi-mibox-bt-remote` (szakalkp-cyber/xiaomi-mibox-bt-remote; `pilot.py`'de tuş kontrolü `if False:` olarak
yamalı). Serif'e geri alma komutları verildi (bredr on, `fix_bluez_pnp.py --restore`, yeniden başlatma); uyguladı mı
sorulmalı.

**Amaç:** Bilgisayarı sabit, tutarlı bir "Xiaomi RC" gibi göstermek (yedek kumandaların yaptığı gibi) ve tuşların
gerçekten Stick'e gitmesini sağlamak. Telefonla mümkün değil (sınırlı-keşfedilebilir bayrak ve NoInputNoOutput yok).

**Temiz emülasyon tarifi (sırayla, hiçbir adımda emülatörü yeniden başlatma):**
1. Kimlik numarası: `cd ~/xiaomi-mibox-bt-remote && sudo python3 fix_bluez_pnp.py --apply` (BlueZ'in kendi DIS'i kapanır).
2. Sade profil: `xiaomi-rc-profile.json`'dan ATVV (`ab5e0001-…`), Telink OTA (`00010203-…1912`) ve `0000a00a` servislerini
   çıkar (yedekleyip), yalnızca 180A / 180F / 1812 kalsın. Örnek:
   `python3 -c "import json;p='xiaomi-rc-profile.json';d=json.load(open(p));open(p+'.yedek','w').write(json.dumps(d));d['services']=[s for s in d['services'] if s['uuid'][4:8] in ('1800','1801','180a','180f','1812')];json.dump(d,open(p,'w'),indent=2)"`
3. Stick'i uyandır ve hafızasını temizle: Stick'in fişini çekip tak. Bilgisayarı eski kimliğe getir
   (`btmgmt power off; bredr off; static-addr C0:4B:31:5A:7E:21; power on`), emülatörü aç, `btmgmt add-adv -c -l -d
   03ff000006084d4920524303021218040d040500020a00 -s 0a095869616f6d69205243 1`. Stick eski kayıtla bağlanmaya
   çalışıp anahtar tutmayınca kaydı silmeli (kopup bağlanma). Sonra `btmgmt rm-adv 1`, emülatörü kapat.
4. Yeni ve kalıcı kimlik: `btmgmt power off; static-addr C0:4B:31:5A:7E:30; power on` (bredr kapalı kalır).
   `bluetoothctl remove B8:C6:AA:71:86:F1`.
5. **Önce** emülatör: `python3 xiaomi_rc.py --target B8:C6:AA:71:86:F1` (GOTOWE → bir daha dokunma).
6. **Sonra** eşleşme yayını: `sudo btmgmt add-adv -c -l -d 03ff000006084d4920524303021218040d040500020a00 -s
   0a095869616f6d69205243 1` + aynı anda btmon kaydı (`sudo btmon -w /tmp/x.snoop`). `Bonded: True` sonrası
   `sudo btmgmt rm-adv 1`. 30-60 sn bekle → emülatörde `status` / `down`.
7. Olmazsa btmon kaydında bak: `Write Request` (CCCD), `Write Command`, `Error Response`, `Disconnect … Reason`;
   ATT trafiğinin yönü (Stick → bilgisayar HID keşfi yapıyor mu). `btmon -r /tmp/x.snoop > ~/x.txt`.

**Kumanda gelince:** Gerçek kumandanın Stick'e eşleşmesini btmon ile kaydet (bilgisayar yalnızca dinler), bizim
kayıtla karşılaştır. Stick Wi-Fi'a bağlanınca ADB açılır; yazarın yaptığı gibi HID profil bağlantısı ADB ile de denenebilir.

**Bilinen tuzaklar:** btmon çıktısı `>` ile dosyaya yönlendirilince Ctrl+C'de boş kalır → `-w` kullan. Ham HCI ile
rastgele adres verince SMP "Confirm value failed" → yayını `btmgmt add-adv` ile yap. Emülatörün `status`'u cihaz
silinip yeniden eklenince bağlantıyı kaçırır (yeniden başlatınca düzelir ama Android'in HID bağlantısını bozar).
`mi_esles.py` (ham HCI sürümü): `docs/notlar/bluetooth-kumanda-araclar/mi_esles.py`.
