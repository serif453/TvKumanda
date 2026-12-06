package com.serif.tvkumanda

/**
 * Bluetooth kumanda modu (BLE HID) için saf kısım: TV'ye "ben bir kumanda + klavyeyim" diye anlatan
 * rapor haritası ve tuş / harf → rapor baytları. Android'e bağlı değil, birim testiyle denenir.
 *
 * Rapor 1 = tüketici tuşları (Ana ekran, Geri, ses…; 16 bitlik tek kod).
 * Rapor 2 = klavye (8 bayt: değiştirici, boş, 6 tuş). Yön tuşları ve yazma buradan gider.
 */
object HidKeys {
    const val CONSUMER_ID = 1
    const val KEYBOARD_ID = 2

    /** HID rapor haritası (HID Report Map, 0x2A4B). */
    val REPORT_MAP: ByteArray = bytes(
        // Tüketici tuşları
        0x05, 0x0C,       // Usage Page (Consumer)
        0x09, 0x01,       // Usage (Consumer Control)
        0xA1, 0x01,       // Collection (Application)
        0x85, CONSUMER_ID,
        0x15, 0x00,       //   Logical Min 0
        0x26, 0xFF, 0x03, //   Logical Max 0x3FF
        0x19, 0x00,       //   Usage Min 0
        0x2A, 0xFF, 0x03, //   Usage Max 0x3FF
        0x75, 0x10,       //   Report Size 16
        0x95, 0x01,       //   Report Count 1
        0x81, 0x00,       //   Input (Data, Array, Abs)
        0xC0,
        // Klavye
        0x05, 0x01,       // Usage Page (Generic Desktop)
        0x09, 0x06,       // Usage (Keyboard)
        0xA1, 0x01,       // Collection (Application)
        0x85, KEYBOARD_ID,
        0x05, 0x07,       //   Usage Page (Key Codes)
        0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01,
        0x75, 0x01, 0x95, 0x08, 0x81, 0x02, // 8 değiştirici bit (Shift, Ctrl…)
        0x95, 0x01, 0x75, 0x08, 0x81, 0x01, // boş bayt
        0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65,
        0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x81, 0x00, // 6 tuş
        0xC0
    )

    /** Kumandadaki tuşlar. */
    enum class Key(val consumer: Int = 0, val keyboard: Int = 0) {
        UP(keyboard = 0x52), DOWN(keyboard = 0x51), LEFT(keyboard = 0x50), RIGHT(keyboard = 0x4F),
        OK(keyboard = 0x28),          // Enter: Android'de onay tuşu sayılır
        BACKSPACE(keyboard = 0x2A),
        HOME(consumer = 0x0223), BACK(consumer = 0x0224), MENU(consumer = 0x0040),
        VOL_UP(consumer = 0x00E9), VOL_DOWN(consumer = 0x00EA), MUTE(consumer = 0x00E2),
        PLAY_PAUSE(consumer = 0x00CD)
    }

    /** Bir tuşa basış: (rapor no, basma baytları, bırakma baytları). */
    data class Press(val reportId: Int, val down: ByteArray, val up: ByteArray)

    fun press(key: Key): Press =
        if (key.consumer != 0) Press(CONSUMER_ID, consumer(key.consumer), consumer(0))
        else Press(KEYBOARD_ID, keyboard(0, key.keyboard), keyboard(0, 0))

    /** Harf → basış. ABD klavye düzeni; yazılamayan harfte (ş, ğ, ı, emoji…) null. */
    fun press(c: Char): Press? {
        val (mod, code) = usageFor(c) ?: return null
        return Press(KEYBOARD_ID, keyboard(mod, code), keyboard(0, 0))
    }

    /** Metinde yazılamayan harfler (sırasıyla, tekrarsız). */
    fun unsupported(text: String): List<Char> = text.filter { usageFor(it) == null }.toList().distinct()

    private const val SHIFT = 0x02

    private fun usageFor(c: Char): Pair<Int, Int>? = when (c) {
        in 'a'..'z' -> 0 to 0x04 + (c - 'a')
        in 'A'..'Z' -> SHIFT to 0x04 + (c - 'A')
        in '1'..'9' -> 0 to 0x1E + (c - '1')
        '0' -> 0 to 0x27
        '\n' -> 0 to 0x28
        '\t' -> 0 to 0x2B
        ' ' -> 0 to 0x2C
        else -> SYMBOLS[c]
    }

    private val SYMBOLS: Map<Char, Pair<Int, Int>> = buildMap {
        "!@#$%^&*()".forEachIndexed { i, ch -> put(ch, SHIFT to (if (i == 9) 0x27 else 0x1E + i)) }
        val plain = "-=[]\\;'`,./"
        val shifted = "_+{}|:\"~<>?"
        val codes = intArrayOf(0x2D, 0x2E, 0x2F, 0x30, 0x31, 0x33, 0x34, 0x35, 0x36, 0x37, 0x38)
        for (i in codes.indices) { put(plain[i], 0 to codes[i]); put(shifted[i], SHIFT to codes[i]) }
    }

    private fun consumer(usage: Int) = byteArrayOf((usage and 0xFF).toByte(), (usage shr 8 and 0xFF).toByte())
    private fun keyboard(mod: Int, code: Int) = byteArrayOf(mod.toByte(), 0, code.toByte(), 0, 0, 0, 0, 0)
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
}
