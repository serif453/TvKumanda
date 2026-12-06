#!/usr/bin/env python3
"""Mi kumandasının eşleşme sinyalini (Home+Menu) ham HCI ile birebir yayınlar.

xiaomi_rc.py ayrı pencerede çalışırken kullanılır: Stick bağlanırsa GATT/HID ve
"ekranım yok" (NoInputNoOutput) eşleşmesini o program karşılar.
Çalıştırma: sudo python3 mi_esles.py [--addr C0:11:22:33:44:55]   (Ctrl+C ile durur)
--addr: yayını bu "rastgele sabit" adresten yap (Stick'e hiç görmediği yeni bir kimlik).
"""
import argparse
import re
import socket
import struct
import time

NAME_SHORT = b'MI RC'
NAME_FULL = b'Xiaomi RC'


def ad(t, data):
    return bytes([len(data) + 1, t]) + data


FLAGS = ad(0x01, b'\x05')           # sınırlı keşfedilebilir (eşleşme modu) + yalnızca BLE
HID = ad(0x02, b'\x12\x18')         # HID hizmeti 0x1812 (kayıttaki gibi eksik liste)
CLASS = ad(0x0D, b'\x04\x05\x00')   # cihaz sınıfı 000504 (kumanda)
TX = ad(0x0A, b'\x00')

VARIANTS = [
    ('A: MI RC, FF 00 00', FLAGS + ad(0xFF, b'\x00\x00') + ad(0x08, NAME_SHORT) + HID + CLASS + TX),
    ('B: MI RC, FF 00 01', FLAGS + ad(0xFF, b'\x00\x01') + ad(0x08, NAME_SHORT) + HID + CLASS + TX),
    ('C: Xiaomi RC, FF 00 00', FLAGS + ad(0xFF, b'\x00\x00') + ad(0x09, NAME_FULL) + HID + CLASS + TX),
]
SCAN_RESPONSE = ad(0x09, NAME_FULL)
SLOT = 40        # her çeşit kaç saniye
ROUNDS = 3       # toplam tur


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--addr', help='rastgele sabit adres (ilk bayt C0-FF arası), ör. C0:11:22:33:44:55')
    args = ap.parse_args()
    own = b'\x00'
    rnd = None
    if args.addr:
        if not re.fullmatch(r'(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}', args.addr) or int(args.addr[:2], 16) < 0xC0:
            ap.error('adres AA:BB:CC:DD:EE:FF biçiminde ve ilk baytı C0-FF arası olmalı')
        own = b'\x01'
        rnd = bytes.fromhex(args.addr.replace(':', ''))[::-1]
    s = socket.socket(socket.AF_BLUETOOTH, socket.SOCK_RAW, socket.BTPROTO_HCI)
    s.bind((0,))
    s.setsockopt(socket.SOL_HCI, socket.HCI_FILTER, struct.pack('<IIIH2x', 1 << 4, (1 << 14) | (1 << 15), 0, 0))
    s.settimeout(3)

    def cmd(opcode, params, ok_fail=False):
        s.send(bytes([1]) + struct.pack('<HB', opcode, len(params)) + params)
        while True:
            e = s.recv(260)
            if len(e) >= 7 and e[1] == 14 and struct.unpack_from('<H', e, 4)[0] == opcode:
                if e[6] and not ok_fail:
                    raise RuntimeError(f'HCI {opcode:04x}: hata {e[6]:02x}')
                return
            if len(e) >= 7 and e[1] == 15 and struct.unpack_from('<H', e, 5)[0] == opcode and e[3]:
                if ok_fail:
                    return
                raise RuntimeError(f'HCI {opcode:04x}: hata {e[3]:02x}')

    def stop():
        cmd(0x2039, bytes.fromhex('000100000000'), ok_fail=True)
        cmd(0x203C, b'\x00', ok_fail=True)

    try:
        cmd(0x2039, bytes.fromhex('0000'), ok_fail=True)   # diğer yayınları durdur
        for r in range(ROUNDS):
            for name, payload in VARIANTS:
                assert len(payload) <= 31, name
                stop()
                # Eski tip bağlanabilir yayın (ADV_IND), bilgisayarın kendi adresi, 30 ms aralık
                params = bytes.fromhex('00130030000030000007') + own + b'\x00' + bytes(6) + bytes.fromhex('007f0100010000')
                cmd(0x2036, params)
                if rnd:
                    cmd(0x2035, b'\x00' + rnd)   # yayın setinin rastgele adresi
                cmd(0x2037, bytes([0, 3, 1, len(payload)]) + payload)
                cmd(0x2038, bytes([0, 3, 1, len(SCAN_RESPONSE)]) + SCAN_RESPONSE)
                cmd(0x2039, bytes.fromhex('010100000000'))
                print(f'[tur {r + 1}/{ROUNDS}] {name} yayında{" (" + args.addr + ")" if args.addr else ""} ({SLOT} sn)…  veri: {payload.hex()}', flush=True)
                time.sleep(SLOT)
        print('Bitti.', flush=True)
    except KeyboardInterrupt:
        print('Durduruldu.', flush=True)
    finally:
        try:
            stop()
        finally:
            s.close()


if __name__ == '__main__':
    main()
