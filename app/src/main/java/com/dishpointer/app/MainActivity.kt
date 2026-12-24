package com.dishpointer.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Bg = Color(0xFF0B1416)
private val Panel = Color(0xFF14252A)
private val Accent = Color(0xFFF2B33D)
private val Good = Color(0xFF2FD3A0)
private val Bad = Color(0xFFFF6B5E)

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = Panel, onPrimary = Bg)) {
                    Surface(Modifier.fillMaxSize(), color = Bg) { App(vm) }
                }
            }
        }
    }
    override fun onStart() { super.onStart(); vm.startPolling(); vm.startBeep() }
    override fun onStop() { vm.stopPolling(); super.onStop() }
}

@Composable
fun App(vm: MainViewModel) {
    BackHandler(vm.screen != Screen.DEVICES) { vm.screen = Screen.DEVICES }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
        Text("موجّه الطبق", fontSize = 26.sp, fontWeight = FontWeight.Black, color = Accent)
        Text(vm.status, color = if (vm.connected) Good else Color.LightGray)
        Spacer(Modifier.height(12.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (vm.screen) {
                Screen.DEVICES -> Devices(vm)
                Screen.SIGNAL -> SignalScreen(vm)
                Screen.CHANNELS -> Channels(vm)
                Screen.REMOTE -> Remote(vm)
                Screen.CHECK -> Check(vm)
            }
        }
        if (vm.connected || vm.demo) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            listOf(Screen.SIGNAL to "الإشارة", Screen.CHANNELS to "القنوات", Screen.REMOTE to "الريموت", Screen.CHECK to "الفحص")
                .forEach { (s, t) ->
                    TextButton({ vm.screen = s }) { Text(t, color = if (vm.screen == s) Accent else Color.Gray) }
                }
        }
    }
}

@Composable
fun Devices(vm: MainViewModel) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text("اربط الهاتف بنفس شبكة الرسيفر ثم ابحث أو أدخل عنوان IP.")
    Button({ vm.search() }, Modifier.fillMaxWidth()) { Text("بحث تلقائي") }
    vm.found.forEach { (ip, model) ->
        OutlinedButton({ vm.connect(ip) }, Modifier.fillMaxWidth()) { Text("$model  •  $ip") }
    }
    OutlinedTextField(vm.ip, { vm.ip = it }, Modifier.fillMaxWidth(), label = { Text("عنوان IP") }, singleLine = true)
    Button({ vm.connect() }, Modifier.fillMaxWidth(), enabled = vm.ip.isNotBlank()) { Text("اتصال") }
    TextButton({ vm.startDemo() }) { Text("تجربة بدون رسيفر") }
}

@Composable
fun Meter(label: String, value: Int?, color: Color) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).padding(14.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(label, fontSize = 20.sp)
            Text(value?.let { "$it%" } ?: "—", fontSize = 64.sp, fontWeight = FontWeight.Black, color = color)
        }
        Box(Modifier.fillMaxWidth().height(26.dp).clip(RoundedCornerShape(13.dp)).background(Bg)) {
            Box(Modifier.fillMaxWidth((value ?: 0) / 100f).fillMaxHeight().background(color))
        }
    }
}

@Composable
fun Reading(label: String, value: String?, modifier: Modifier) =
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(Panel).padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Color.LightGray)
        // الأرقام من اليسار لليمين حتى لا تنقلب الإشارة السالبة
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Text(value ?: "—", fontSize = 30.sp, fontWeight = FontWeight.Bold)
        }
    }

@Composable
fun SignalScreen(vm: MainViewModel) = Column(
    Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)
) {
    val q = vm.signal.quality
    Text(vm.current?.name ?: "القناة الحالية على الرسيفر", fontSize = 18.sp)
    Meter("الجودة Q", q, if ((q ?: 0) >= 60) Good else Bad)
    Meter("القوة S", vm.signal.strength, Accent)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Reading("SNR (dB)", vm.signal.snr, Modifier.weight(1f))
        Reading("BER", vm.signal.ber, Modifier.weight(1f))
    }
    if (q != null && vm.signal.snr == null && vm.signal.ber == null)
        Text("رد الرسيفر لا يحتوي SNR أو BER بصيغة معروفة للتطبيق.", color = Color.Gray)
    Text("أعلى جودة: ${vm.peak}%   •   ${vm.rate} قراءة/ثانية")
    if (q == null) Text("لا توجد قراءة. افتح تبويب «الفحص» لمعرفة رد رسيفرك.", color = Bad)
    Button({ vm.toggleSound() }, Modifier.fillMaxWidth()) { Text(if (vm.sound) "إيقاف الصوت" else "تشغيل صوت الضبط") }
    OutlinedButton({ vm.peak = 0 }, Modifier.fillMaxWidth()) { Text("تصفير أعلى قيمة") }
}

@Composable
fun Channels(vm: MainViewModel) = Column {
    var search by remember { mutableStateOf("") }
    Text("اختر قناة على التردد الذي تريد ضبطه")
    Button({ vm.loadChannels() }, Modifier.fillMaxWidth()) { Text("تحميل القنوات") }
    OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), label = { Text("بحث") }, singleLine = true)
    LazyColumn {
        items(vm.channels.filter { it.name.contains(search, true) }) { c ->
            Text(c.name, Modifier.fillMaxWidth().clickable { vm.tune(c) }.padding(14.dp), fontSize = 18.sp)
            HorizontalDivider(color = Panel)
        }
    }
}

@Composable
fun Remote(vm: MainViewModel) {
    val rows = listOf(
        listOf("قائمة" to 6, "▲" to 1, "خروج" to 7),
        listOf("▶" to 4, "موافق" to 5, "◀" to 3),
        listOf("CH+" to 69, "▼" to 2, "صوت+" to 35),
        listOf("CH−" to 70, "كتم" to 23, "صوت−" to 36),
        listOf("EPG" to 32, "معلومات" to 57, "رجوع" to 29),
    )
    // الأسهم اتجاهية، فنثبت التخطيط من اليسار لليمين
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEachIndexed { i, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val cells = if (i == 1) listOf("◀" to 3, "موافق" to 5, "▶" to 4) else row
                    cells.forEach { (t, k) -> FilledTonalButton({ vm.key(k) }, Modifier.weight(1f).height(64.dp)) { Text(t) } }
                }
            }
        }
    }
}

@Composable
fun Check(vm: MainViewModel) = Column {
    Button({ vm.check() }, Modifier.fillMaxWidth(), enabled = vm.connected) { Text("فحص الرسيفر") }
    SelectionContainer(Modifier.verticalScroll(rememberScrollState())) { Text(vm.log, fontSize = 12.sp) }
}
