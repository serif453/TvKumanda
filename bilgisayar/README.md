# BT Kumanda (Linux bilgisayar)

Kumandası kayıp, Wi-Fi'a da bağlı olmayan bir **Mi TV Stick**'i (büyük ihtimalle Mi Box'ı da) Linux bilgisayardan
Bluetooth kumanda gibi yönetmek için tek dosyalık küçük bir program. Bilgisayar gerçek bir "Xiaomi RC" kumandası gibi
görünür; kumandasız Stick onu kumanda eşleştirme ekranında kendisi bulup sormadan eşleşir. Stick Wi-Fi'a bağlandıktan
sonra asıl iş TV Kumanda uygulamasına geçer.

> Deneysel. Yalnızca Serif'in bilgisayarında (CachyOS, KDE, BlueZ 5.88, Realtek 0bda:c123) ve bir Mi TV Stick'te
> denendi. Başka cihaz ya da bilgisayarda denediysen sonucunu bildirmen çok işe yarar.

## Kurulum (Linux): tek satır

Terminali aç, şunu yapıştır:

```bash
wget -qO- https://raw.githubusercontent.com/serif453/TvKumanda/main/bilgisayar/kur.sh | bash
```

Betik ([kur.sh](kur.sh)) programı `~/.local/share/tvkumanda/` altına indirir, eksik paketleri (önce sorarak,
`sudo` ile) kurar, uygulama menüsüne ve `bt-kumanda` komutuna ekler, programı açar. Kaldırmak için:

```bash
wget -qO- https://raw.githubusercontent.com/serif453/TvKumanda/main/bilgisayar/kur.sh | bash -s -- --kaldir
```

İnternetten gelen betiği çalıştırmadan önce okumak istersen önce indirip bak: `wget …/kur.sh`, sonra `bash kur.sh`.

Program açılınca: **Bağlan** → kendi oturum şifren sorulur. Stick'te kumanda eşleştirme ekranı açıksa birkaç
saniyede eşleşir ve durum yeşil "Bağlı — tuşlar gidiyor" olur. Kurulu bir Stick'te: Ayarlar → Uzaktan kumandalar ve
aksesuarlar → Aksesuar ekle → **Xiaomi RC**.

## Elle (kurmadan) çalıştırma

1. Dosyayı indir: [bt-kumanda.py](https://raw.githubusercontent.com/serif453/TvKumanda/main/bilgisayar/bt-kumanda.py)
   (sayfa açılırsa sağ tık → Farklı kaydet).
2. Terminalde:
   ```bash
   python3 ~/İndirilenler/bt-kumanda.py
   ```
   (İngilizce sistemde klasör `~/Downloads`.) Eksik paket varsa program kurulum komutunu yazar, ör.
   `sudo apt install python3-dbus`; onu bir kez çalıştırıp tekrar dene.
3. Pencerede **Bağlan** → kendi oturum şifren sorulur.
4. Stick'te kumanda eşleştirme ekranı açıksa birkaç saniyede eşleşir ve durum yeşil "Bağlı — tuşlar gidiyor" olur.
   Kurulu bir Stick'te: Ayarlar → Uzaktan kumandalar ve aksesuarlar → Aksesuar ekle → **Xiaomi RC**.
5. İstersen "Ayarlar ve kayıt" → **Uygulama menüsüne ekle**: sonraki seferler menüden açılır.

Gerekenler (masaüstü dağıtımlarında genelde hazır): Python 3, python-gobject + GTK 3, python-dbus, BlueZ, pkexec
(polkit) ve BLE "çevre birimi" olabilen bir Bluetooth çipi (2015 sonrası çiplerin çoğu).

## Bilgisayarın Windows ise: Ubuntu canlı USB ile (henüz denenmedi)

1. Başka bir bilgisayarda [Ubuntu Desktop](https://ubuntu.com/download/desktop) indir, boş bir USB belleğe yaz
   (Windows'ta [Rufus](https://rufus.ie) ile). USB'deki her şey silinir.
2. Bilgisayarı USB'den aç (açılışta F12 / F10 / Esc ile önyükleme menüsü), **Ubuntu'yu dene**. Windows'a dokunulmaz.
3. Ubuntu'da terminali aç (Ctrl+Alt+T), yukarıdaki tek satırlık kurulum komutunu yapıştır.
4. **Bağlan** (canlı USB'de şifre yok; sorulursa boş bırakıp Enter). Stick eşleşir, kurulumu yap, Wi-Fi'a bağla.
5. Bilgisayarı kapat, USB'yi çıkar. Canlı USB'de hiçbir şey kalıcı değil; gerek de yok.

## Kullanım

- **Tuşlar:** ekrandan ya da klavyeden: oklar, Enter = OK, Backspace/Esc = Geri, H = Ana ekran, +/− = Ses,
  M = Sessiz, Boşluk = Oynat.
- **Stick adresi gerekmez:** adres boşsa ilk eşleşen cihaz kaydedilir. Başka bir Stick için "Ayarlar ve kayıt" →
  **Başka cihaz eşleştir**.
- **Eşleşme yayını** (3 dk, "Xiaomi RC"): kayıtlı cihaz yoksa, Stick takıldıysa ya da Bağlan'a ikinci kez basılırsa
  açılır. Eşleşmiş Stick yeniden bağlanırken gerekmez.
- **Uyku:** bilgisayar uykudan uyanınca (Bluetooth hizmeti yeniden başlar) pencere kendisi yeniden bağlanır; şifre
  bir kez daha sorulur.
- **Kapatırken** Bluetooth'u normale döndürmeyi sorar (çalışırken yalnızca BLE açık; kulaklık, hoparlör çalışmaz).
- Yazı yazılamaz (Mi kumandasında klavye yok). Wi-Fi şifresini TV'deki ekran klavyesinde oklarla gir.

**Tuşlar gitmiyor, "Bağlanıyor…"da kalıp kopuyor ya da TV'de eşleşme animasyonu var:** Stick yeniden eşleşmek
istiyor. Bağlan'a bas (eşleşme yayını açılır); Stick'te açık bir ayar ekranı varsa Geri ile çık; olmazsa Xiaomi
RC'yi Unut, sonra Aksesuar ekle → Xiaomi RC.

Ham kayıt: `~/.cache/bt_kumanda.log`. Ayarlar: `~/.config/tvkumanda/bt-kumanda.json`.

## Nasıl çalışıyor

Tek dosya, üç mod (pencere diğer ikisini kendisi çağırır):

- **Pencere** (`python3 bt-kumanda.py`, GTK 3): sunucuyu alt süreç olarak çalıştırır, tuşları ona yazar, durumu
  gösterir.
- **Sunucu** (`bt-kumanda.py sunucu`, root gerekmez): kendi küçük GATT (ATT) sunucumuz. ATT kanalını bluetoothd'den
  sonra dinler (çekirdek kanalı en son dinleyene verir), koda gömülü sade kumanda tablosunu (pil, cihaz bilgisi, tek
  tuş raporu) sunar, abonelik kutularını (CCCD) hep açık gösterir, tuşları HID tüketici raporu olarak bildirir. Neden:
  Stick tuş raporuna yalnızca ilk eşleşmede abone olur; sonra her bağlantıda abonelik kutusunu okuyup "açık" bekler,
  BlueZ'in kendi GATT sunucusu ise bunu yeniden başlayınca unutur. Eşleşme, şifreleme ve anahtarlar bluetoothd'de
  kalır. `--profil` ile gerçek bir Xiaomi RC'den alınmış `xiaomi-rc-profile.json` da kullanılabilir.
- **Yardımcı** (`bt-kumanda.py hazirla …`, pkexec ile root): çekirdeğin Bluetooth yönetim kanalına (mgmt) doğrudan
  konuşur, ek araç gerekmez. Yalnızca BLE + çipin gerçek adresi; gerektiğinde gerçek Mi kumandasına benzeyen
  "sınırlı keşfedilebilir" eşleşme yayını; `geri` ile normale döndürür. Bir kez `/etc/bluetooth/main.conf`'a
  `JustWorksRepairing = confirm` yazar: Stick yeniden eşleşmek isterse bluetoothd reddetmez, ajana sorar (sunucu
  yalnızca kayıtlı Stick'i onaylar). `hazirla bilgi` root istemez.

Ayrıntılı geçmiş ve nedenler: [docs/notlar/bluetooth-kumanda.md](../docs/notlar/bluetooth-kumanda.md).

## Denenen cihazlar

| TV kutusu | Bilgisayar | Bluetooth çipi | Sistem | Sonuç | Tarih |
|---|---|---|---|---|---|
| Xiaomi Mi TV Stick (MiTVStick) | Lenovo ThinkPad E14 Gen 3 | Realtek RTL8822CE (Bluetooth 5.1, USB 0bda:c123) | CachyOS, KDE Plasma 6.8, çekirdek 7.3, BlueZ 5.88 | ✓ Fabrika ayarlarındaki Stick kurulum sihirbazından **ilk denemede** (Bağlan'dan 10 sn sonra) eşleşti, kurulum bu programla tamamlandı. (USB güç tasarrufu düzeltmesinden önce birkaç deneme sürüyordu, aşağıda.) | 6 Aralık 2026 |

**Bilinen durum (USB Bluetooth çipleri, özellikle Realtek):** Stick eşleşme isteğini bağlantıyla neredeyse aynı
anda gönderiyor. Çipin USB güç tasarrufu açıkken (boşta uykuya geçerken) bu ilk paket bazen Linux'a "bağlantı
kuruldu" haberinden önce varıyor ve atılıyordu (fabrika ayarı testinde 4 denemenin 3'ü). Program artık Bağlan'da
çipin USB güç tasarrufunu kapatıyor, "normale döndür"de eski haline getiriyor; bu yapılınca paket kaybı olmadı
(3 yeniden eşleşme denemesi ve fabrika ayarındaki Stick'le ilk denemede eşleşme). Yine de takılırsa program 6 sn sonra bağlantıyı koparıp Stick'in yeniden denemesini sağlıyor.

## Sonucunu bildir

Başka bir TV kutusunda (Mi TV Stick 4K, Mi Box S, Mi Box 4…) ya da başka bir bilgisayarda denediysen, çalışsa da
çalışmasa da, bir [issue aç](https://github.com/serif453/TvKumanda/issues/new) ve şunları yaz:

- TV kutusunun modeli (ve biliyorsan Android sürümü)
- Bilgisayarın modeli ve dağıtım (ör. Ubuntu 24.04)
- Bluetooth çipi: terminalde `lsusb | grep -i bluetooth` ya da `lspci | grep -i network` çıktısı
- Ne oldu (eşleşti mi, kaçıncı denemede, tuşlar gitti mi)
- Varsa kayıt dosyası: `~/.cache/bt_kumanda.log`

Sonuçlar yukarıdaki tabloya eklenir.

## Lisans

GPL-3.0 (TV Kumanda ile aynı).
