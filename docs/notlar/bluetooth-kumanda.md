# Bluetooth kumanda modu — ayrıntılar

Araçlar → Deneysel → "Bluetooth kumanda" üzerinde çalışırken okunur.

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
- Eşleşme: 2 dk boyunca 15 sn'de bir sırayla "Xiaomi RC" ve "MI RC" adıyla, bağlanabilir yayın (HID UUID +
  üretici alanı 0x0100 boş). Ad, telefonun Bluetooth adı değiştirilerek verilir (normal uygulama başka yol bulamaz);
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

## Denenecekler / sonra
- Serif'in Honor telefonu + Mi TV Stick'te ilk deneme (v0.180). Olmazsa: teşhis kaydına bak ("BT kumanda:" satırları).
- Olmazsa sıradaki fikirler: eşleşmeyi telefondan başlatmak (Stick'i tarayıp `createBond`), klasik HID
  (`BluetoothHidDevice`) yedeği, fare (imleç) raporu.
