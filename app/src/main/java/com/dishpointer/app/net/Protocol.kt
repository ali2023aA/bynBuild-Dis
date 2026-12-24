package com.dishpointer.app.net

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/** بروتوكول G-MScreen (غير رسمي، مستخلص بالهندسة العكسية). المنفذ TCP 20000. */
object Protocol {
    const val PORT = 20000
    const val DISCOVERY_PORT = 25860
    const val LOGIN_SIZE = 108

    fun frame(body: String): ByteArray {
        val b = body.toByteArray(Charsets.UTF_8)
        return "Start%07dEnd".format(java.util.Locale.US, b.size).toByteArray() + b
    }

    fun login(uuid: String) = "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>" +
        "<Command request=\"998\"><data>DishPointer</data><uuid>$uuid</uuid></Command>"

    /** JSON يجب أن يكون مضغوطاً بلا مسافات وكل القيم نصوص. */
    fun request(type: Int, json: Boolean, extra: String = ""): String =
        if (json) "{\"request\":\"$type\"$extra}"
        else "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><Command request=\"$type\" />"

    data class Info(val model: String, val json: Boolean, val full: Boolean, val platform: Int)

    /** رد الدخول: 108 بايت معكوسة ثم XOR مع 0x5B. */
    fun decodeInfo(raw: ByteArray): Info? {
        if (raw.size < LOGIN_SIZE) return null
        val p = ByteArray(LOGIN_SIZE) { (raw[LOGIN_SIZE - 1 - it].toInt() xor 0x5B).toByte() }
        if (String(p, 0, 12, Charsets.US_ASCII) != "39WwijOog54a") return null
        val model = String(p, 20, 32, Charsets.UTF_8).substringBefore('\u0000')
        val flags = p[84].toInt()
        return Info(model, flags and 0x40 != 0, flags and 0x01 != 0, p[72].toInt() and 0xFF)
    }

    fun le32(b: ByteArray, o: Int) = (0..3).fold(0) { a, i -> a or ((b[o + i].toInt() and 0xFF) shl (8 * i)) }

    fun inflate(data: ByteArray): String {
        if (data.isEmpty()) return ""
        if (data[0] != 0x78.toByte()) return String(data, Charsets.UTF_8)
        val inf = Inflater()
        try {
            inf.setInput(data)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0) break
                out.write(buf, 0, n)
                require(out.size() < 8_000_000) { "رد كبير جداً" }
            }
            return out.toString("UTF-8")
        } finally { inf.end() }
    }
}

data class Signal(val strength: Int?, val quality: Int?, val snr: String? = null, val ber: String? = null)
data class Channel(val id: String, val name: String, val radio: String)

object Parse {
    // أسماء الحقول غير موثقة، لذلك نبحث عن أي مفتاح يحوي strength أو quality (JSON أو XML)
    private fun number(body: String, key: String): Int? {
        val r = Regex("""[\w]*$key[\w]*(?:"\s*:\s*"?|\s*=\s*["']|>)\s*(\d{1,3})""", RegexOption.IGNORE_CASE)
        return r.find(body)?.groupValues?.get(1)?.toInt()?.takeIf { it in 0..100 }
    }
    // SNR و BER: تُعرض كما يرسلها الرسيفر، ولا تُحسب من الجودة أبداً
    private fun text(body: String, names: String): String? {
        val r = Regex("""(?<![A-Za-z])(?:signal_?)?(?:$names)(?:_?db)?(?:"\s*:\s*"?|\s*=\s*["']|>)\s*(-?\d+(?:\.\d+)?(?:e[-+]?\d+)?)""", RegexOption.IGNORE_CASE)
        return r.find(body)?.groupValues?.get(1)
    }
    fun signal(body: String) = Signal(
        number(body, "strength"), number(body, "quality"),
        text(body, "snr|cnr"), text(body, "ber|bit_?error_?rate")
    )

    private val obj = Regex("""\{(?:[^{}"]|"(?:\\.|[^"\\])*")*\}""")
    private fun field(o: String, k: String) =
        Regex(""""$k"\s*:\s*(?:"((?:\\.|[^"\\])*)"|(-?\d+))""").find(o)
            ?.let { it.groups[1]?.value ?: it.groups[2]?.value }

    fun channels(body: String): List<Channel> = obj.findAll(body).mapNotNull {
        val id = field(it.value, "ServiceID") ?: return@mapNotNull null
        val name = field(it.value, "ServiceName")?.replace("\\/", "/")?.replace("\\\"", "\"") ?: id
        Channel(id, name, field(it.value, "Radio") ?: "0")
    }.toList()
}
