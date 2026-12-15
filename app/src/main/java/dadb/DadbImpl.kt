/*
 * Copyright (c) 2021 mobile.dev inc.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package dadb

import org.jetbrains.annotations.TestOnly
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.jvm.Throws


internal class DadbImpl @Throws(IllegalArgumentException::class) constructor(
        private val host: String,
        private val port: Int,
        private val keyPair: AdbKeyPair? = null,
        private val connectTimeout: Int = 0,
        private val socketTimeout: Int = 0,
        private val keepAlive: Boolean = false,
        ackTimeoutMs: Long = 0,
) : Dadb {

    init {

        if (port < 0) {
            throw IllegalArgumentException("port must be >= 0")
        }

        if (connectTimeout < 0) {
            throw IllegalArgumentException("connectTimeout must be >= 0")
        }

        if (socketTimeout < 0) {
            throw IllegalArgumentException("socketTimeout must be >= 0")
        }

    }


    @Volatile private var connection: Pair<AdbConnection, Socket>? = null

    /** Kurulmakta olan bağlantının soketi (TV'de izin onayı beklenirken de kesilebilsin). */
    @Volatile private var opening: Socket? = null
    @Volatile private var aborted = false
    private val ackGuard = AckGuard(ackTimeoutMs) { abort() }

    override val received: Long get() = connection?.first?.received ?: 0

    override fun abort() {
        aborted = true
        runCatching { opening?.close() }
        runCatching { connection?.second?.close() }
    }

    override fun open(destination: String) = connection().open(destination)

    override fun supportsFeature(feature: String): Boolean {
        return connection().supportsFeature(feature)
    }

    override fun close() {
        connection?.first?.close()
    }
    override fun toString() = "$host:$port"

    @TestOnly
    fun closeConnection() {
        connection?.second?.close()
    }

    @Synchronized
    private fun connection(): AdbConnection {
        if (aborted) throw AdbConnectionLost(null)
        var connection = connection
        if (connection == null || connection.second.isClosed) {
            connection = newConnection()
            this.connection = connection
        }
        return connection.first
    }

    private fun newConnection(): Pair<AdbConnection, Socket> {
        val socketAddress = InetSocketAddress(host, port)
        // TV Kumanda: ev ağı adreslerine Wi-Fi üzerinden gidilir (mobil veriye kaymasın)
        val socket = com.serif.tvkumanda.TvSocket.create(host)
        opening = socket
        try {
            if (aborted) throw AdbConnectionLost(null)
            socket.soTimeout = socketTimeout
            // TV Kumanda: küçük mesajlar (tuş, fare) biriktirilmeden hemen gitsin (Nagle kapalı)
            socket.tcpNoDelay = true
            socket.connect(socketAddress, connectTimeout)
            if (keepAlive) {
                socket.keepAlive = true
            }
            val pair = AdbConnection.connect(socket, keyPair, ackGuard) to socket
            connection = pair   // "opening" boşalmadan yazılır: abort() arada soketi kaçırmasın
            return pair
        } catch (t: Throwable) {
            runCatching { socket.close() }   // TV Kumanda: başarısız denemede soket açık kalıyordu
            throw t
        } finally {
            opening = null
        }
    }
}
