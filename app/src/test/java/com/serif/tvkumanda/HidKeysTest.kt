package com.serif.tvkumanda

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Bluetooth kumanda modu: tuş ve harf → HID rapor baytları. */
class HidKeysTest {
    private fun kb(mod: Int, code: Int) = byteArrayOf(mod.toByte(), 0, code.toByte(), 0, 0, 0, 0, 0)

    @Test fun lowerAndUpper() {
        assertArrayEquals(kb(0, 0x04), HidKeys.press('a')!!.down)
        assertArrayEquals(kb(2, 0x1D), HidKeys.press('Z')!!.down)
        assertEquals(HidKeys.KEYBOARD_ID, HidKeys.press('a')!!.reportId)
    }

    @Test fun digitsAndShiftedDigits() {
        assertArrayEquals(kb(0, 0x1E), HidKeys.press('1')!!.down)
        assertArrayEquals(kb(0, 0x27), HidKeys.press('0')!!.down)
        assertArrayEquals(kb(2, 0x1F), HidKeys.press('@')!!.down)
        assertArrayEquals(kb(2, 0x27), HidKeys.press(')')!!.down)
    }

    @Test fun symbols() {
        assertArrayEquals(kb(0, 0x2D), HidKeys.press('-')!!.down)
        assertArrayEquals(kb(2, 0x2D), HidKeys.press('_')!!.down)
        assertArrayEquals(kb(2, 0x34), HidKeys.press('"')!!.down)
        assertArrayEquals(kb(0, 0x38), HidKeys.press('/')!!.down)
        assertArrayEquals(kb(0, 0x2C), HidKeys.press(' ')!!.down)
    }

    @Test fun releaseIsEmpty() = assertArrayEquals(ByteArray(8), HidKeys.press('q')!!.up)

    @Test fun turkishLettersNotTyped() {
        assertNull(HidKeys.press('ş'))
        assertEquals(listOf('ş', 'ı'), HidKeys.unsupported("aşkışş1"))
    }

    @Test fun consumerKeys() {
        val home = HidKeys.press(HidKeys.Key.HOME)
        assertEquals(HidKeys.CONSUMER_ID, home.reportId)
        assertArrayEquals(byteArrayOf(0x23, 0x02), home.down)
        assertArrayEquals(byteArrayOf(0, 0), home.up)
        assertArrayEquals(byteArrayOf(0xE9.toByte(), 0), HidKeys.press(HidKeys.Key.VOL_UP).down)
    }

    @Test fun arrowsGoThroughKeyboard() {
        val up = HidKeys.press(HidKeys.Key.UP)
        assertEquals(HidKeys.KEYBOARD_ID, up.reportId)
        assertArrayEquals(kb(0, 0x52), up.down)
    }

    @Test fun reportMapIsBalanced() {
        val m = HidKeys.REPORT_MAP
        // İki koleksiyon açılır, ikisi de kapanır; harita kapanışla biter
        assertEquals(2, m.indices.count { it + 1 < m.size && m[it] == 0xA1.toByte() && m[it + 1] == 0x01.toByte() })
        assertEquals(0xC0.toByte(), m.last())
    }
}
