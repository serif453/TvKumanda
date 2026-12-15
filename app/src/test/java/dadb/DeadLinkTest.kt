package dadb

import okio.sink
import okio.source
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Cevap vermeyen TV: uyuyan ya da ağdan sessizce düşen TV'de hiçbir iş sonsuza kadar takılmamalı;
 * uzun süre susan ama canlı TV'de ise bağlantı boşuna kesilmemeli.
 */
class DeadLinkTest {

    /** Küçük sahte TV. [onMessage] gelen her mesajda çağrılır; cevap vermezse TV "ölü" davranır. */
    private class FakeTv(val maxPayload: Int = 4096, val onMessage: FakeTv.(AdbMessage) -> Unit) {
        val server = ServerSocket(0)
        val sockets = CopyOnWriteArrayList<Socket>()
        private lateinit var writer: AdbWriter

        init {
            thread(isDaemon = true) {
                while (true) {
                    val s = runCatching { server.accept() }.getOrNull() ?: break
                    sockets += s
                    thread(isDaemon = true) { runCatching { serve(s) } }
                }
            }
        }

        private fun serve(s: Socket) {
            val reader = AdbReader(s.source())
            writer = AdbWriter(s.sink())
            while (true) {
                val m = reader.readMessage()
                if (m.command == Constants.CMD_CNXN) {
                    val hello = "device::features=shell_v2,cmd".toByteArray()
                    writer.write(Constants.CMD_CNXN, Constants.CONNECT_VERSION, maxPayload, hello, 0, hello.size)
                } else onMessage(m)
            }
        }

        fun okay(m: AdbMessage) = writer.writeOkay(7, m.arg0)
        fun data(m: AdbMessage, bytes: ByteArray) = writer.writeWrite(7, m.arg0, bytes, 0, bytes.size)
        fun close() { server.close(); sockets.forEach { it.close() } }
    }

    private var tv: FakeTv? = null

    private fun connect(ackMs: Long, maxPayload: Int = 4096, onMessage: FakeTv.(AdbMessage) -> Unit): Dadb {
        val t = FakeTv(maxPayload, onMessage).also { tv = it }
        return Dadb.create("127.0.0.1", t.server.localPort, null, connectTimeout = 2000, ackTimeoutMs = ackMs)
    }

    @After fun cleanup() { tv?.close() }

    /** [block] en geç 5 saniyede (hata vererek de olsa) bitmeli. */
    private fun finishes(block: () -> Unit): Throwable? {
        var error: Throwable? = null
        val t = thread(isDaemon = true) { error = runCatching(block).exceptionOrNull() }
        t.join(5000)
        assertFalse("iş takılı kaldı", t.isAlive)
        return error
    }

    @Test fun `onaylanmayan yazma sure dolunca hata verir`() {
        val d = connect(400) { m -> if (m.command == Constants.CMD_OPEN) okay(m) }
        val s = d.open("shell:x")
        val e = finishes { s.sink.writeUtf8("k 3\n").flush() }
        assertTrue("$e", e is java.io.IOException)
        // Bağlantı kalıcı olarak kesildi: sonraki iş hiç beklemez
        val t0 = System.nanoTime()
        assertTrue(finishes { d.shell("echo h") } is java.io.IOException)
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0) < 300)
    }

    @Test fun `onaylanmayan acma sure dolunca hata verir`() {
        val d = connect(400) { }
        assertTrue(finishes { d.open("shell:x") } is java.io.IOException)
    }

    private fun startStuck(d: Dadb, count: Int): List<Thread> {
        val streams = (1..count).map { d.open("shell:$it") }
        val threads = streams.map { s -> thread(isDaemon = true) { runCatching { s.source.readUtf8Line() } } }
        Thread.sleep(300)
        assertTrue(threads.all { it.isAlive })
        return threads
    }

    @Test fun `disaridan kesince bekleyen herkes uyanir`() {
        val d = connect(0) { m -> if (m.command == Constants.CMD_OPEN) okay(m) }
        val stuck = startStuck(d, 4)
        assertEquals(null, finishes { d.abort() })
        stuck.forEach { it.join(3000) }
        assertEquals(0, stuck.count { it.isAlive })
    }

    @Test fun `tv kapatinca bekleyen herkes uyanir`() {
        val d = connect(0) { m -> if (m.command == Constants.CMD_OPEN) okay(m) }
        val stuck = startStuck(d, 4)
        tv!!.close()
        stuck.forEach { it.join(3000) }
        assertEquals(0, stuck.count { it.isAlive })
    }

    @Test fun `izin onayi beklenirken de kesilebilir`() {
        // Selamlaşmaya hiç cevap vermeyen TV (ekranda izin sorusu bekliyor)
        val silent = ServerSocket(0)
        val d = Dadb.create("127.0.0.1", silent.localPort, null, connectTimeout = 2000, ackTimeoutMs = 0)
        val t = thread(isDaemon = true) { runCatching { d.shell("x") } }
        Thread.sleep(300)
        assertTrue(t.isAlive)
        d.abort()
        t.join(3000)
        assertFalse(t.isAlive)
        silent.close()
    }

    @Test fun `uzun suren sessiz komut kesilmez`() {
        val d = connect(300) { m ->
            if (m.command == Constants.CMD_OPEN) {
                okay(m)
                thread(isDaemon = true) {
                    Thread.sleep(1200)   // onay sınırının 4 katı sessizlik (ör. "pm install")
                    data(m, byteArrayOf(1, 2, 0, 0, 0, 'o'.code.toByte(), 'k'.code.toByte()))
                    data(m, byteArrayOf(3, 1, 0, 0, 0, 0))
                }
            }
        }
        val before = d.received
        assertEquals("ok", d.shell("pm install x").output)
        assertTrue(d.received > before)
    }

    @Test fun `parcalara bolunen yazma eksiksiz gider`() {
        val got = ByteArrayOutputStream()
        // 8192'ye bölünmeyen parça boyu: eskiden kalandan fazlası okunup hata veriyordu
        val d = connect(2000, maxPayload = 5000) { m ->
            when (m.command) {
                Constants.CMD_OPEN -> okay(m)
                Constants.CMD_WRTE -> { got.write(m.payload); okay(m) }
            }
        }
        val bytes = ByteArray(100_001) { (it * 31).toByte() }
        val s = d.open("shell:cat")
        assertEquals(null, finishes { s.sink.write(bytes); s.sink.flush() })
        assertArrayEquals(bytes, got.toByteArray())
    }
}
