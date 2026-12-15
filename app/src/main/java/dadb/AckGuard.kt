package dadb

import java.net.SocketException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * TV Kumanda eki (özgün dadb'de yok): TV'nin "aldım" (OKAY) cevabı için üst sınır.
 *
 * TV uyuyunca ya da ağdan sessizce düşünce telefon bunu öğrenemez; özgün kod OKAY'i (ya da dolan gönderme tamponunu)
 * sonsuza kadar bekliyor ve bu sırada tuttuğu kilitler bütün uygulamayı donduruyordu. Süre dolunca [onDead] soketi
 * dışarıdan kapatır; soketi bekleyen herkes hata alıp çıkar.
 *
 * Yalnızca OKAY beklemelerinde kullanılır: komut çıktısı (WRTE) beklenirken uzun sessizlik normaldir (ör. "pm install").
 */
internal class AckGuard(private val timeoutMs: Long, private val onDead: () -> Unit) {

    fun <T> guard(block: () -> T): T {
        if (timeoutMs <= 0) return block()
        val kill = timer.schedule({ runCatching(onDead) }, timeoutMs, TimeUnit.MILLISECONDS)
        try {
            return block()
        } finally {
            kill.cancel(false)
        }
    }

    private companion object {
        val timer = ScheduledThreadPoolExecutor(1) { r -> Thread(r, "adb-sure").apply { isDaemon = true } }
            .apply { removeOnCancelPolicy = true }
    }
}

/** Bağlantının tamamı koptu (tek bir akış değil). */
internal class AdbConnectionLost(cause: Throwable?) : SocketException("Socket closed (ADB bağlantısı koptu)") {
    init { if (cause != null) initCause(cause) }
}
