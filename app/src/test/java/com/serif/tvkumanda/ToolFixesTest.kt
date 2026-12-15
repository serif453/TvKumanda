package com.serif.tvkumanda

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Aynı adlı dosya, nöbetçi kimliği ve Cast oynatıcısının kapanması. */
class ToolFixesTest {

    @Test fun ayniAdliDosyaninUzerineYazilmaz() {
        assertEquals("film.mp4", TvFiles.freeName("film.mp4", listOf(".", "..", "dizi.mp4")))
        assertEquals("film (1).mp4", TvFiles.freeName("film.mp4", listOf("film.mp4")))
        assertEquals("film (3).mp4", TvFiles.freeName("film.mp4", listOf("film.mp4", "film (1).mp4", "Film (2).MP4")))
        assertEquals("FILM (1).mp4", TvFiles.freeName("FILM.mp4", listOf("film.mp4")))
        assertEquals("notlar (1)", TvFiles.freeName("notlar", listOf("notlar")))
        assertEquals(".gizli (1)", TvFiles.freeName(".gizli", listOf(".gizli")))
    }

    @Test fun nobetciNumarasiBaskaProgramaGecince() {
        assertTrue(TvWatcher.isWatcher("\napp_process\u0000/\u0000com.serif.tvkumanda.Watcher\u0000"))
        assertFalse(TvWatcher.isWatcher("\ncom.netflix.ninja\u0000"))
        assertFalse(TvWatcher.isWatcher("\napp_process\u0000/\u0000com.serif.tvkumanda.KeyServer\u0000"))
        assertFalse(TvWatcher.isWatcher("\n"))
    }

    private fun gone(json: String) = CastClient.appGone(JSONObject(json), "oturum-1")

    @Test fun castOynaticisininKapandigiAnlasilir() {
        assertFalse(gone("""{"status":{"applications":[{"appId":"CC1AD845","sessionId":"oturum-1"}],"volume":{"level":0.5}}}"""))
        assertTrue(gone("""{"status":{"applications":[{"appId":"233637DE","sessionId":"oturum-2"}]}}"""))
        assertTrue(gone("""{"status":{"volume":{"level":0.5}}}"""))
        assertFalse(gone("""{"type":"RECEIVER_STATUS"}"""))
    }

    @Test fun buyukFotografKucukAcilir() {
        assertEquals(1, imageSample(1920, 1080, 2048))
        assertEquals(1, imageSample(2560, 1440, 2048))
        assertEquals(2, imageSample(4000, 3000, 2048))
        assertEquals(8, imageSample(9000, 16320, 2048))
        assertEquals(1, imageSample(-1, -1, 2048))   // boyutu okunamayan dosya
    }

    @Test fun buyukDosyaBellegeAlinmaz() {
        assertEquals(1000, ByteArray(1000).inputStream().readAtMost(1000).size)
        assertTrue(runCatching { ByteArray(50_000).inputStream().readAtMost(40_000) }.exceptionOrNull() is java.io.IOException)
    }
}
