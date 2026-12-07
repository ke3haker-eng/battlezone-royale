package com.battlezone.royale.net

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class HotspotServer(private val port: Int = 8765) {

    private var serverSocket: ServerSocket? = null
    @Volatile
    private var running = false
    private val clients = CopyOnWriteArrayList<ClientHandler>()

    fun start(): String {
        if (running) return getLocalIpAddress()
        running = true
        thread(isDaemon = true, name = "HotspotWsServer") {
            try {
                serverSocket = ServerSocket(port)
                while (running) {
                    val socket = serverSocket?.accept() ?: break
                    val handler = ClientHandler(socket)
                    clients.add(handler)
                    handler.start()
                }
            } catch (_: Exception) {
            }
        }
        return getLocalIpAddress()
    }

    fun stop() {
        running = false
        clients.forEach { it.close() }
        clients.clear()
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
    }

    fun isRunning(): Boolean = running

    fun getClientCount(): Int = clients.size

    fun getLocalIpAddress(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            var fallback = "192.168.43.1"
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (iface.name.contains("ap", true) || iface.name.contains("wlan", true) || ip.startsWith("192.168.43.")) {
                            return ip
                        }
                        fallback = ip
                    }
                }
            }
            return fallback
        } catch (_: Exception) {
            return "192.168.43.1"
        }
    }

    private fun broadcast(sender: ClientHandler, text: String) {
        for (client in clients) {
            if (client !== sender) {
                client.sendText(text)
            }
        }
    }

    private inner class ClientHandler(private val socket: Socket) {
        private val input = BufferedInputStream(socket.getInputStream())
        private val output: OutputStream = socket.getOutputStream()
        private val writeLock = Any()

        fun start() {
            thread(isDaemon = true) {
                try {
                    if (!performHandshake()) {
                        close()
                        return@thread
                    }
                    while (running && !socket.isClosed) {
                        val msg = readTextFrame(input) ?: break
                        broadcast(this, msg)
                    }
                } catch (_: Exception) {
                } finally {
                    clients.remove(this)
                    close()
                }
            }
        }

        private fun performHandshake(): Boolean {
            val sb = StringBuilder()
            var prev = 0
            while (true) {
                val b = input.read()
                if (b == -1) return false
                sb.append(b.toChar())
                if (sb.endsWith("\r\n\r\n")) break
                prev = b
            }
            val headers = sb.toString().split("\r\n")
            val keyLine = headers.firstOrNull { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
                ?: return false
            val clientKey = keyLine.substringAfter(":").trim()
            val magic = clientKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
            val sha1 = MessageDigest.getInstance("SHA-1").digest(magic.toByteArray(Charsets.UTF_8))
            val acceptKey = Base64.getEncoder().encodeToString(sha1)

            val response = (
                "HTTP/1.1 101 Switching Protocols\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n" +
                    "Sec-WebSocket-Accept: $acceptKey\r\n\r\n"
                ).toByteArray(Charsets.UTF_8)
            synchronized(writeLock) {
                output.write(response)
                output.flush()
            }
            return true
        }

        fun sendText(text: String) {
            try {
                val payload = text.toByteArray(Charsets.UTF_8)
                val frame = ByteArrayOutputStream()
                frame.write(0x81) // FIN + text opcode
                when {
                    payload.size <= 125 -> frame.write(payload.size)
                    payload.size <= 65535 -> {
                        frame.write(126)
                        frame.write((payload.size shr 8) and 0xFF)
                        frame.write(payload.size and 0xFF)
                    }
                    else -> {
                        frame.write(127)
                        val len = payload.size.toLong()
                        for (i in 7 downTo 0) {
                            frame.write(((len shr (i * 8)) and 0xFF).toInt())
                        }
                    }
                }
                frame.write(payload)
                synchronized(writeLock) {
                    output.write(frame.toByteArray())
                    output.flush()
                }
            } catch (_: Exception) {
                close()
            }
        }

        private fun readTextFrame(ins: InputStream): String? {
            val b1 = ins.read()
            if (b1 == -1) return null
            val opcode = b1 and 0x0F
            if (opcode == 0x8) return null // Close frame

            val b2 = ins.read()
            if (b2 == -1) return null
            val masked = (b2 and 0x80) != 0
            var length = (b2 and 0x7F).toLong()
            if (length == 126L) {
                length = (((ins.read() and 0xFF) shl 8) or (ins.read() and 0xFF)).toLong()
            } else if (length == 127L) {
                length = 0L
                for (i in 0 until 8) {
                    length = (length shl 8) or (ins.read() and 0xFF).toLong()
                }
            }
            val mask = if (masked) ByteArray(4) { ins.read().toByte() } else null
            val data = ByteArray(length.toInt())
            var readTotal = 0
            while (readTotal < data.size) {
                val r = ins.read(data, readTotal, data.size - readTotal)
                if (r == -1) return null
                readTotal += r
            }
            if (mask != null) {
                for (i in data.indices) {
                    data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
                }
            }
            if (opcode == 0x9) {
                // Pong
                return ""
            }
            return String(data, Charsets.UTF_8)
        }

        fun close() {
            try { socket.close() } catch (_: Exception) {}
        }
    }
}
