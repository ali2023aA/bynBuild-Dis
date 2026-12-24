import com.dishpointer.app.net.*
import java.io.*
import java.net.ServerSocket
import java.util.zip.DeflaterOutputStream
import kotlin.concurrent.thread

fun zip(s: String) = ByteArrayOutputStream().also { o -> DeflaterOutputStream(o).use { it.write(s.toByteArray()) } }.toByteArray()

fun main() {
    check(String(Protocol.frame("{\"request\":\"403\"}")) == "Start0000017End{\"request\":\"403\"}")
    val plain = ByteArray(108)
    "39WwijOog54a".toByteArray().copyInto(plain)
    "FAKE".toByteArray().copyInto(plain, 20)
    plain[84] = 0x40
    val login = ByteArray(108) { (plain[107 - it].toInt() xor 0x5B).toByte() }
    val server = ServerSocket(0)
    thread(isDaemon = true) {
        val s = server.accept()
        val i = DataInputStream(s.getInputStream()); val o = s.getOutputStream()
        fun read(): String {
            val h = ByteArray(15).also { i.readFully(it) }
            return String(ByteArray(String(h, 5, 7).toInt()).also { i.readFully(it) })
        }
        read(); o.write(login)
        while (true) {
            val r = runCatching { read() }.getOrNull() ?: break
            val type = Regex("\"request\":\"(\\d+)\"").find(r)!!.groupValues[1].toInt()
            val body = when (type) {
                403 -> zip("[{\"Strength\":\"97\",\"Quality\":85}]")
                0 -> zip("[{\"ServiceID\":\"0001\",\"ServiceName\":\"News {HD}\",\"Radio\":0}]")
                else -> ByteArray(0)
            }
            val h = java.nio.ByteBuffer.allocate(16).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            h.put("GCDH".toByteArray()).putInt(body.size).putInt(type).putInt(0)
            o.write(h.array()); o.write(body); o.flush()
        }
    }
    val c = ReceiverClient("127.0.0.1", server.localPort)
    c.connect()
    check(c.model == "FAKE" && c.json)
    check(Parse.signal(c.ask(403)!!.body) == Signal(97, 85))
    check(c.channels() == listOf(Channel("0001", "News {HD}", "0")))
    check(Parse.signal("<parm><Strength>70</Strength><Quality>55</Quality></parm>") == Signal(70, 55))
    check(Parse.signal("[{\"Data\":\"0\"}]") == Signal(null, null))
    check(Parse.signal("[{\"Strength\":97,\"Quality\":85,\"SNR\":\"12.4\",\"BER\":\"1.2E-5\"}]") == Signal(97, 85, "12.4", "1.2E-5"))
    check(Parse.signal("<parm><Snr>9</Snr><Ber>0</Ber></parm>") == Signal(null, null, "9", "0"))
    check(Parse.signal("[{\"SerialNumber\":\"123\"}]") == Signal(null, null))
    c.close()
    println("ALL TESTS PASSED")
}
