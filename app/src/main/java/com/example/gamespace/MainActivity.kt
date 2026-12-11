package com.example.gamespace

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var engine: GameEngine
    private var tick by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = GameEngine(this)
        setContent { Screen(engine, tick) }
    }

    override fun onResume() {
        super.onResume()
        stopService(Intent(this, FloatingToolbarService::class.java)) // cierra la barra al volver
        engine.finishSession()   // al volver del juego: restaura ajustes y suma minutos
        tick++
    }
}

// Paleta rojo y negro (cambia estos valores para probar otro color de acento)
private val Black = Color(0xFF050505)
private val Panel = Color(0xFF150A0E)
private val Hot = Color(0xFFFF1F3D)
private val Deep = Color(0xFF4A0814)
private val Muted = Color(0xFFB59AA0)

// Esquinas cortadas, como los menús de juegos
private val Cut = GenericShape { size, _ ->
    val c = 28f
    moveTo(c, 0f); lineTo(size.width, 0f); lineTo(size.width, size.height - c)
    lineTo(size.width - c, size.height); lineTo(0f, size.height); lineTo(0f, c); close()
}

private fun neon(color: Color = Color.White) =
    TextStyle(color = color, shadow = Shadow(Hot, Offset.Zero, 22f))

// ---------- Utilidades del sistema ----------

private data class Status(val battery: Int, val temp: Float, val ramFree: Int)

private fun readStatus(ctx: Context): Status {
    val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
    val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val temp = (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
    val mi = ActivityManager.MemoryInfo()
    (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
    return Status(level * 100 / scale.coerceAtLeast(1), temp, (mi.availMem * 100 / mi.totalMem.coerceAtLeast(1)).toInt())
}

// hz = 0 significa automático. Depende de que Lenovo respete estas claves.
private fun setRefresh(ctx: Context, hz: Int): Boolean {
    val lo = if (hz == 0) 60f else hz.toFloat()
    val hi = if (hz == 0) 144f else hz.toFloat()
    return runCatching {
        Settings.System.putFloat(ctx.contentResolver, "min_refresh_rate", lo)
        Settings.System.putFloat(ctx.contentResolver, "peak_refresh_rate", hi)
    }.isSuccess
}

private fun readBrightness(ctx: Context): Float =
    runCatching { Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS) }
        .getOrDefault(128).toFloat()

private fun setBrightness(ctx: Context, v: Int) {
    runCatching {
        Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, v.coerceIn(10, 255))
    }
}

private fun startToolbar(ctx: Context) {
    ContextCompat.startForegroundService(ctx, Intent(ctx, FloatingToolbarService::class.java))
}

// ---------- Componentes ----------

@Composable
fun GButton(text: String, modifier: Modifier = Modifier, selected: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.clip(Cut)
            .background(Brush.linearGradient(if (selected) listOf(Hot, Deep) else listOf(Panel, Panel)))
            .border(1.dp, if (selected) Hot else Deep, Cut)
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontWeight = FontWeight.Bold,
            fontStyle = FontStyle.Italic, textAlign = TextAlign.Center)
    }
}

@Composable
private fun SectionTitle(t: String) =
    Text(t, color = Hot, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)

@Composable
private fun StatCard(label: String, value: String, fraction: Float, modifier: Modifier = Modifier) {
    Column(modifier.clip(Cut).background(Panel).padding(12.dp)) {
        Text(label, color = Muted, fontSize = 12.sp)
        Text(value, color = Color.White, fontWeight = FontWeight.Black, fontSize = 22.sp,
            fontStyle = FontStyle.Italic)
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).background(Deep)) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(Hot))
        }
    }
}

@Composable
private fun GameIcon(pkg: String, size: Dp) {
    val ctx = LocalContext.current
    val bmp = remember(pkg) {
        runCatching { ctx.packageManager.getApplicationIcon(pkg).toBitmap().asImageBitmap() }.getOrNull()
    }
    if (bmp != null) {
        Image(bmp, null, Modifier.size(size).clip(RoundedCornerShape(14.dp)))
    } else {
        Box(Modifier.size(size).clip(RoundedCornerShape(14.dp)).background(Deep))
    }
}

@Composable
private fun GameCard(label: String, pkg: String, minutes: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(Cut).background(Panel).border(1.dp, Deep, Cut)
            .clickable(onClick = onClick).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        GameIcon(pkg, 56.dp)
        Spacer(Modifier.height(8.dp))
        Text(label, color = Color.White, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(minutes, color = Muted, fontSize = 12.sp)
    }
}

@Composable
fun SwitchRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(Cut).background(Panel).padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Color.White)
        Switch(
            checked = value, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Hot, checkedThumbColor = Color.White,
                uncheckedTrackColor = Black, uncheckedThumbColor = Muted, uncheckedBorderColor = Deep
            )
        )
    }
}

@Composable
fun Screen(engine: GameEngine, tick: Int) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(Mode.BALANCED) }
    var dnd by remember { mutableStateOf(true) }
    var bright by remember { mutableStateOf(false) }
    var toolbar by remember { mutableStateOf(true) }
    var hz by remember { mutableStateOf(0) }
    var msg by remember { mutableStateOf("") }
    val apps = remember { engine.launchableApps() }
    val canWrite = remember(tick) { engine.canWriteSettings() }
    val canDnd = remember(tick) { engine.canDnd() }
    val canOverlay = remember(tick) { Settings.canDrawOverlays(ctx) }
    var level by remember(tick) { mutableStateOf(readBrightness(ctx)) }

    // Estado en vivo
    var status by remember { mutableStateOf(readStatus(ctx)) }
    LaunchedEffect(Unit) { while (true) { status = readStatus(ctx); delay(2000) } }

    val t = rememberInfiniteTransition(label = "linea")
    val x by t.animateFloat(0f, 800f, infiniteRepeatable(tween(3000, easing = LinearEasing)), label = "x")

    fun play(pkg: String) {
        scope.launch {
            msg = engine.boost(mode, dnd, bright, pkg)
            if (toolbar && canOverlay) startToolbar(ctx)
            engine.launch(pkg)
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Hot)) {
        Column(Modifier.fillMaxSize().background(Black).statusBarsPadding()) {
            Box(
                Modifier.fillMaxWidth().height(3.dp).background(
                    Brush.horizontalGradient(listOf(Deep, Hot, Deep), startX = x, endX = x + 800f, tileMode = TileMode.Repeated)
                )
            )
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Text("GAME SPACE", style = neon().copy(fontSize = 32.sp,
                        fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic, letterSpacing = 2.sp))
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatCard("Batería", "${status.battery}%", status.battery / 100f, Modifier.weight(1f))
                        StatCard("Temperatura", "${"%.1f".format(status.temp)}°", (status.temp - 25f) / 25f, Modifier.weight(1f))
                        StatCard("RAM libre", "${status.ramFree}%", status.ramFree / 100f, Modifier.weight(1f))
                    }
                }
                if (!canWrite) item {
                    GButton("Permitir modificar ajustes (refresco y brillo)", Modifier.fillMaxWidth(), false) {
                        ctx.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}")))
                    }
                }
                if (!canDnd) item {
                    GButton("Permitir No molestar", Modifier.fillMaxWidth(), false) {
                        ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                    }
                }
                if (!canOverlay) item {
                    GButton("Permitir barra flotante sobre los juegos", Modifier.fillMaxWidth(), false) {
                        ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
                    }
                }

                item { SectionTitle("MIS JUEGOS") }
                if (apps.isEmpty()) item { Text("No encontré apps para lanzar.", color = Muted) }
                items(apps.chunked(2)) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { a ->
                            GameCard(a.label, a.pkg, "${engine.minutes(a.pkg)} min", Modifier.weight(1f)) { play(a.pkg) }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }

                item { SectionTitle("RENDIMIENTO") }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Mode.values().forEach { m ->
                            GButton(m.label, Modifier.weight(1f), mode == m) { mode = m }
                        }
                    }
                }
                item { SectionTitle("PANTALLA") }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "Auto", 60 to "60 Hz", 120 to "120 Hz", 144 to "144 Hz").forEach { (v, label) ->
                            GButton(label, Modifier.weight(1f), hz == v) {
                                if (!canWrite) { msg = "Primero permite modificar ajustes." }
                                else {
                                    hz = v
                                    msg = if (setRefresh(ctx, v)) "Refresco: $label" else "Este sistema no aceptó el cambio de refresco."
                                }
                            }
                        }
                    }
                }
                if (canWrite) item {
                    Column(Modifier.fillMaxWidth().clip(Cut).background(Panel).padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text("Brillo", color = Muted, fontSize = 12.sp)
                        Slider(
                            value = level, valueRange = 10f..255f,
                            onValueChange = { level = it; setBrightness(ctx, it.toInt()) },
                            colors = SliderDefaults.colors(thumbColor = Hot, activeTrackColor = Hot, inactiveTrackColor = Deep)
                        )
                    }
                }
                item { SwitchRow("No molestar", dnd) { dnd = it } }
                item { SwitchRow("Bloquear brillo automático", bright) { bright = it } }
                item { SwitchRow("Barra flotante en el juego", toolbar) { toolbar = it } }
                item {
                    GButton("BOOST", Modifier.fillMaxWidth()) {
                        scope.launch { msg = engine.boost(mode, dnd, bright, null) }
                    }
                }
                if (msg.isNotEmpty()) item {
                    Box(Modifier.fillMaxWidth().clip(Cut).border(1.dp, Deep, Cut).padding(14.dp)) {
                        Text(msg, color = Color.White)
                    }
                }
            }
        }
    }
}
