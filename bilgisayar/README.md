# BT Kumanda (Linux bilgisayar)

Kumandası kayıp, Wi-Fi'a da bağlı olmayan bir **Mi TV Stick**'i Linux bilgisayardan Bluetooth kumanda gibi yönetmek
için küçük bir pencere. Stick Wi-Fi'a bağlandıktan sonra asıl iş TV Kumanda uygulamasına geçer; bu pencere o ilk
adım (kurulum sihirbazı, Wi-Fi seçimi) ve kumandasız kalınan durumlar içindir. Bilgisayar yeniden başlasa da Stick
eşleşmiş "kumandasına" kendiliğinden bağlanır.

> Deneysel. Yalnızca Serif'in bilgisayarında (CachyOS, KDE, BlueZ 5.88, Realtek 0bda:c123) ve Mi TV Stick'te denendi.

## Gerekenler

- Linux, BlueZ (bluetoothd), `btmgmt`, `pkexec` (polkit) ve bir polkit şifre penceresi (KDE/GNOME'da hazır)
- Python 3, PyQt6, python-dbus, python-gobject
- Gerçek bir Xiaomi RC'nin servis profili: `xiaomi-rc-profile.json` (varsayılan
  `~/xiaomi-mibox-bt-remote/xiaomi-rc-profile.json`, 1800/1801/180A/180F/1812 servisleri). Bu dosya depoya
  alınmadı; pencerede "Ayarlar ve kayıt"tan seçilebilir.

## Kullanım

```bash
python3 bilgisayar/bt_kumanda.py
```

1. **Bağlan**: yönetici şifresi bir kez sorulur. Bluetooth yalnızca BLE'ye alınır, sunucu açılır ve 3 dakika eşleşme
   yayını yapılır.
   - **İlk kez:** Stick kurulum sihirbazındaysa kendisi bulur. Kurulu bir Stick'te: Ayarlar → Uzaktan kumandalar ve
     aksesuarlar → Aksesuar ekle → **Xiaomi RC**.
   - **Sonraki seferler:** eşleşmiş Stick birkaç saniye içinde kendisi bağlanır.
   Durum yeşil "Bağlı — tuşlar gidiyor" olunca hazır.
2. Tuşlar ekrandan ya da klavyeden: oklar, Enter = OK, Backspace/Esc = Geri, H = Ana ekran, +/− = Ses, M = Sessiz,
   Boşluk = Oynat.
3. Bilgisayar uykudan uyanınca (Bluetooth hizmeti yeniden başlar) pencere kendisi yeniden bağlanır; yönetici şifresi
   bir kez daha sorulur.
4. Pencere kapanırken Bluetooth'u normale döndürmeyi sorar (kulaklık, hoparlör yalnızca BLE'de çalışmaz).

Yazı yazılamaz: Mi kumandasında klavye yok. Wi-Fi şifresini TV'deki ekran klavyesinde oklarla gir.

**Stick adresi gerekmez:** ilk Bağlan'da adres boşsa pencere eşleşen ilk cihazı bulup kaydeder. Başka bir Stick için
"Ayarlar ve kayıt" → **Başka cihaz eşleştir**.

**Tuşlar gitmiyor, "Bağlanıyor…"da kalıp kopuyor ya da TV'de eşleşme animasyonu var:** Stick yeniden eşleşmek
istiyor. Stick'te açık bir ayar ekranı varsa Geri ile çık; olmazsa Xiaomi RC'yi Unut, sonra Aksesuar ekle →
Xiaomi RC.

## Nasıl çalışıyor

- `bt_sunucu.py`: kendi küçük GATT (ATT) sunucumuz. Stick'in ilk eşleşmede ezberlediği servis tablosunu aynı
  numaralarla sunar, abonelik kutularını (CCCD) hep açık gösterir, tuşları HID tüketici raporu olarak bildirir.
  BlueZ'in kendi GATT sunucusu abonelikleri yalnızca bellekte tutuyor; yeniden başlayınca Stick tuşları dinlemeyi
  bırakıyordu. Eşleşme, şifreleme ve anahtarlar bluetoothd'de kalır. Root gerekmez.
- `bt_kumanda.py` (PyQt6): sunucuyu alt süreç olarak çalıştırır, tuşları onun girişine yazar, durumu gösterir.
  Ham kayıt: `~/.cache/bt_kumanda.log`.
- `bt_hazirla.sh` (pkexec ile, root): `btmgmt` ile yalnızca BLE + **çipin gerçek adresi**; sunucu hazır olunca
  `btmgmt add-adv -c -l -t 180` ile gerçek Mi kumandasına benzeyen eşleşme yayını; `geri` ile normale döndürür.
  Bir kez `/etc/bluetooth/main.conf`'a `JustWorksRepairing = confirm` yazar: Stick yeniden eşleşmek isterse
  bluetoothd reddetmez, ajana sorar (sunucu yalnızca hedef Stick'i onaylar).

Ayrıntılı geçmiş ve nedenler: `docs/notlar/bluetooth-kumanda.md`.

## Lisans

GPL-3.0 (TV Kumanda ile aynı).
