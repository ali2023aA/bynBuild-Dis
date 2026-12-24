package com.dishpointer.app.net

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

object Discovery {
    /** يستمع لبث الرسيفر على UDP 25860 ويعيد (IP, الموديل). */
    fun find(millis: Long = 5000): Map<String, String> {
        val found = linkedMapOf<String, String>()
        DatagramSocket(null).use { s ->
            s.reuseAddress = true
            s.bind(InetSocketAddress(Protocol.DISCOVERY_PORT))
            s.soTimeout = 500
            val end = System.currentTimeMillis() + millis
            val buf = ByteArray(256)
            while (System.currentTimeMillis() < end) {
                try {
                    val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    val info = Protocol.decodeInfo(p.data.copyOf(p.length)) ?: continue
                    found[p.address.hostAddress ?: continue] = info.model
                } catch (_: SocketTimeoutException) { }
            }
        }
        return found
    }
}
