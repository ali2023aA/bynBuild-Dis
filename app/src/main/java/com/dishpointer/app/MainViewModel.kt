package com.dishpointer.app

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dishpointer.app.net.*
import kotlinx.coroutines.*

enum class Screen { DEVICES, SIGNAL, CHANNELS, REMOTE, CHECK }

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("p", Context.MODE_PRIVATE)
    private var client: ReceiverClient? = null
    private var poll: Job? = null
    private var beep: Job? = null
    private var tone: ToneGenerator? = null

    var screen by mutableStateOf(Screen.DEVICES)
    var ip by mutableStateOf(prefs.getString("ip", "") ?: "")
    var status by mutableStateOf("غير متصل")
    var connected by mutableStateOf(false)
    var demo by mutableStateOf(false)
    var found by mutableStateOf(mapOf<String, String>())
    var signal by mutableStateOf(Signal(null, null))
    var peak by mutableIntStateOf(0)
    var rate by mutableIntStateOf(0)
    var sound by mutableStateOf(false)
    var channels by mutableStateOf(listOf<Channel>())
    var current by mutableStateOf<Channel?>(null)
    var log by mutableStateOf("")

    /** يجبر التطبيق على استخدام الوايفاي حتى لو كانت نقطة الوصول بلا إنترنت. */
    private fun useWifi(): Boolean {
        val cm = getApplication<Application>().getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        val wifi = cm.allNetworks.firstOrNull {
            cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        // إن كان الهاتف هو نقطة الوصول فلا توجد شبكة وايفاي، فنلغي الربط
        cm.bindProcessToNetwork(wifi)
        return wifi != null
    }

    fun search() = viewModelScope.launch {
        status = "يبحث عن الرسيفر..."
        useWifi()
        val wm = getApplication<Application>().getSystemService(WifiManager::class.java)
        val lock = wm.createMulticastLock("discovery").apply { acquire() }
        try {
            found = withContext(Dispatchers.IO) { Discovery.find() }
            status = if (found.isEmpty()) "لم يُعثر عليه. أدخل IP يدوياً" else "وُجد ${found.size}"
        } catch (e: Exception) { status = "فشل البحث: ${e.message}" }
        finally { lock.release() }
    }

    fun connect(host: String = ip) = viewModelScope.launch {
        disconnect()
        ip = host.trim()
        status = "يتصل..."
        useWifi()
        try {
            val c = ReceiverClient(ip)
            withContext(Dispatchers.IO) { c.connect() }
            client = c
            connected = true
            status = "متصل: ${c.model}"
            prefs.edit().putString("ip", ip).apply()
            screen = Screen.SIGNAL
            startPolling()
        } catch (e: Exception) { status = "فشل الاتصال: ${e.message}" }
    }

    fun startDemo() {
        disconnect(); demo = true; status = "وضع تجريبي (أرقام وهمية)"; screen = Screen.SIGNAL; startPolling()
    }

    private fun disconnect() {
        poll?.cancel(); client?.close(); client = null
        connected = false; demo = false; channels = emptyList(); current = null
        signal = Signal(null, null); peak = 0; rate = 0
    }

    fun startPolling() {
        poll?.cancel()
        if (!connected && !demo) return
        poll = viewModelScope.launch {
            var misses = 0
            while (isActive) {
                val start = System.currentTimeMillis()
                val s = if (demo) {
                    delay(100); Signal((95..97).random(), (82..86).random(), "12.${(0..9).random()}", "0")
                } else {
                    try {
                        withContext(Dispatchers.IO) { client!!.ask(403, timeoutMs = 1500) }
                            ?.let { if (it.status == 0) Parse.signal(it.body) else null }
                    } catch (e: Exception) { connected = false; status = "انقطع الاتصال"; signal = Signal(null, null); break }
                }
                if (s == null || (s.strength == null && s.quality == null)) {
                    // لا نعرض قراءة قديمة على أنها حية
                    if (++misses >= 2) { signal = Signal(null, null); rate = 0 }
                } else {
                    misses = 0; signal = s; peak = maxOf(peak, s.quality ?: 0)
                }
                delay(120)
                if (misses == 0) rate = (1000 / (System.currentTimeMillis() - start).coerceAtLeast(1)).toInt()
            }
        }
    }

    fun stopPolling() { poll?.cancel(); beep?.cancel() }

    /** صفير أسرع كلما ارتفعت الجودة، لضبط الطبق دون النظر للشاشة. */
    fun toggleSound() { sound = !sound; if (sound) startBeep() else beep?.cancel() }
    fun startBeep() {
        beep?.cancel()
        if (!sound) return
        if (tone == null) tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 80) }.getOrNull()
        beep = viewModelScope.launch {
            while (isActive) {
                val q = signal.quality ?: 0
                if (q > 0) tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 60)
                delay((900 - q * 8).coerceIn(100, 900).toLong())
            }
        }
    }

    private fun io(block: (ReceiverClient) -> Unit) = viewModelScope.launch(Dispatchers.IO) {
        val c = client ?: return@launch
        try { block(c) } catch (e: Exception) { withContext(Dispatchers.Main) { status = "خطأ: ${e.message}" } }
    }

    fun loadChannels() {
        if (demo) { channels = listOf(Channel("1", "قناة تجريبية", "0")); return }
        if (client?.json == false) { status = "قائمة القنوات غير مدعومة في وضع XML"; return }
        status = "يحمّل القنوات..."
        io { c -> val list = c.channels(); viewModelScope.launch { channels = list; status = "${list.size} قناة" } }
    }

    fun tune(ch: Channel) {
        current = ch; peak = 0; signal = Signal(null, null); screen = Screen.SIGNAL
        io { it.tune(ch) }
    }

    fun key(code: Int) {
        if (client?.json == false) { status = "الريموت غير مدعوم في وضع XML"; return }
        io { it.key(code) }
    }

    /** أوامر قراءة فقط، لفحص ما يدعمه رسيفرك. */
    fun check() {
        log = "يفحص...\n"
        io { c ->
            val out = StringBuilder("الموديل: ${c.model}\nالصيغة: ${if (c.json) "JSON" else "XML"}\n")
            for (t in listOf(15, 3, 22, 24, 403)) {
                val r = c.ask(t)
                out.append("\n[$t] ").append(r?.let { "status=${it.status}\n${it.body.take(600)}" } ?: "لا رد").append('\n')
            }
            // لا ننشر الرقم التسلسلي عند المشاركة
            val clean = out.toString().replace(Regex("(SerialNumber\\D{0,4})\\d+"), "$1***")
            viewModelScope.launch { log = clean }
        }
    }

    override fun onCleared() { disconnect(); tone?.release() }
}
