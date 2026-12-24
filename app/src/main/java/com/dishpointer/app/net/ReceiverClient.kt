package com.dishpointer.app.net

import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class Reply(val status: Int, val body: String)

/** اتصال واحد مع الرسيفر. دواله تحجب الخيط، فاستدعها من خيط خلفي. */
class ReceiverClient(private val host: String, private val port: Int = Protocol.PORT) {
    private val socket = Socket()
    private lateinit var input: DataInputStream
    private val waiting = ConcurrentHashMap<Int, LinkedBlockingQueue<Reply>>()
    @Volatile var alive = false
        private set
    var json = true
        private set
    var model = ""
        private set

    fun connect() {
        try {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, port), 4000)
            socket.soTimeout = 5000
            input = DataInputStream(socket.getInputStream())
            write(Protocol.login(UUID.randomUUID().toString()))
            val raw = ByteArray(Protocol.LOGIN_SIZE).also { input.readFully(it) }
            val info = Protocol.decodeInfo(raw) ?: throw IOException("رد دخول غير معروف: البروتوكول مختلف")
            if (info.full) throw IOException("الرسيفر ممتلئ: أغلق تطبيقات التحكم الأخرى")
            json = info.json
            model = info.model
            socket.soTimeout = 0
            alive = true
        } catch (e: IOException) { close(); throw e }
        thread(isDaemon = true) { readLoop() }
        thread(isDaemon = true) {           // إبقاء الاتصال حياً
            while (alive) { Thread.sleep(10_000); if (alive) runCatching { send(26) } }
        }
    }

    private fun readLoop() {
        try {
            val head = ByteArray(16)
            while (alive) {
                input.readFully(head)
                if (String(head, 0, 4) != "GCDH") throw IOException("ترويسة غير متوقعة")
                val len = Protocol.le32(head, 4)
                if (len < 0 || len > 4_000_000) throw IOException("طول غير صالح")
                val body = ByteArray(len).also { input.readFully(it) }
                waiting[Protocol.le32(head, 8)]?.offer(Reply(Protocol.le32(head, 12), Protocol.inflate(body)))
            }
        } catch (_: Exception) { } finally { close() }
    }

    @Synchronized private fun write(body: String) {
        socket.getOutputStream().apply { write(Protocol.frame(body)); flush() }
    }

    fun send(type: Int, extra: String = "") = write(Protocol.request(type, json, extra))

    /** يرسل وينتظر الرد بنفس رقم الطلب. null = لم يرد. */
    fun ask(type: Int, extra: String = "", timeoutMs: Long = 2000): Reply? {
        if (!alive) throw IOException("انقطع الاتصال")
        val q = waiting.getOrPut(type) { LinkedBlockingQueue() }
        synchronized(q) {
            q.clear()
            send(type, extra)
            return q.poll(timeoutMs, TimeUnit.MILLISECONDS)
        }
    }

    fun channels(): List<Channel> {
        val all = mutableListOf<Channel>()
        var from = 0
        while (from < 8000) {
            val r = ask(0, ",\"FromIndex\":\"$from\",\"ToIndex\":\"${from + 99}\"", 4000) ?: break
            val page = Parse.channels(r.body)
            all += page
            if (page.size < 100) break
            from += 100
        }
        return all
    }

    private fun safe(s: String) = s.filter { it.isLetterOrDigit() }
    fun tune(c: Channel) = send(1000, ",\"array\":[{\"TvState\":\"${safe(c.radio)}\",\"ProgramId\":\"${safe(c.id)}\"}]")
    fun key(code: Int) = send(1040, ",\"array\":[{\"KeyValue\":\"$code\"}]")

    fun close() { alive = false; runCatching { socket.close() } }
}
