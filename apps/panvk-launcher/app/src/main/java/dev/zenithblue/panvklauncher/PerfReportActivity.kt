// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToLong

/** Performance report of one recorded session (summary numbers + frametime / GPU / CPU / RAM / temp graphs). */
class PerfReportActivity : ComponentActivity() {
    companion object {
        fun open(ctx: Context, id: String? = null, game: String? = null) {
            ctx.startActivity(Intent(ctx, PerfReportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("id", id).putExtra("game", game))
        }
    }

    class Data(val sum: JSONObject, val frametimeMs: DoubleArray, val gpuLoad: DoubleArray, val cpu: DoubleArray, val ram: DoubleArray, val temp: DoubleArray)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent?.getStringExtra("id"); val game = intent?.getStringExtra("game")
        setContent {
            PanvkTheme(mode = UiPrefs.theme(this), dynamic = UiPrefs.dynamic(this)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Screen(id, game) }
            }
        }
    }

    @Composable
    private fun Screen(want: String?, game: String?) {
        val ctx = LocalContext.current
        val ids = remember { PerfRecorder.list(ctx) }
        var cur by remember { mutableStateOf(want ?: PerfRecorder.lastFor(ctx, game)) }
        var menu by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Lang.s(R.string.perf_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                Button(onClick = { finish() }, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.common_close)) }
            }
            val id = cur
            if (id == null) {
                Text(if (PerfRecorder.recording(ctx)) Lang.s(R.string.perf_none) else Lang.s(
                    R.string.perf_recording_off, Words(R.string.settings_title), Words(R.string.settings_tab_logs), Words(R.string.settings_recording_title),
                    Words(R.string.recording_perf), Words(R.string.recording_gaming)
                ))
                return@Column
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { share(ctx, id) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.perf_export)) }
                Box(Modifier.weight(1f)) {
                    OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(Lang.line(listOf(id)), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        ids.forEach { s -> DropdownMenuItem(text = { Text(Lang.line(listOf(s))) }, onClick = { cur = s; menu = false }) }
                    }
                }
            }
            val data by produceState<Data?>(null, id) { value = withContext(Dispatchers.IO) { load(ctx, id) } }
            val d = data
            if (d == null) Text(Lang.s(R.string.perf_loading)) else Report(d)
        }
    }

    private fun load(ctx: Context, id: String): Data {
        val dir = PerfRecorder.dir(ctx)
        val sum = PerfRecorder.summary(ctx, id)
        val st = File(dir, "$id.csv").takeIf { it.isFile }?.useLines { PerfMath.parseDxvk(it.toList().asSequence()) }
        val sys = File(dir, "$id-sys.csv").takeIf { it.isFile }?.useLines { PerfMath.parseSys(it.toList().asSequence()) } ?: emptyMap()
        val on = sys["procs"]?.let { p -> p.indices.filter { p[it] > 0 } } ?: emptyList()
        fun col(n: String) = PerfMath.downsampleMax(on.mapNotNull { sys[n]?.getOrNull(it) }.map { if (it.isNaN()) 0.0 else it }.toDoubleArray(), 400)
        return Data(
            sum,
            PerfMath.downsampleMax(st?.frameUs?.map { it / 1000.0 }?.toDoubleArray() ?: DoubleArray(0), 600),
            st?.rows?.map { it.gpuLoad.toDouble() }?.toDoubleArray() ?: DoubleArray(0),
            col("game_cpu_pct"), col("game_rss_mb"), col("batt_temp_c")
        )
    }

    private fun share(ctx: Context, id: String) {
        Toast.makeText(ctx, Lang.s(R.string.common_preparing_zip), Toast.LENGTH_SHORT).show()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val zip = withContext(Dispatchers.IO) { PerfRecorder.zip(ctx, id) }
                val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", zip)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "application/zip"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "PanPlay performance: $id") // English, like the report
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                ctx.startActivity(Intent.createChooser(send, Lang.s(R.string.perf_share_title)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (t: Throwable) {
                Toast.makeText(ctx, Lang.s(R.string.common_share_failed, "$t"), Toast.LENGTH_LONG).show()
            }
        }
    }

    @Composable
    private fun ColumnScope.Report(d: Data) {
        val s = d.sum
        fun has(k: String) = s.has(k) && !s.isNull(k)
        fun n(k: String, fmt: String = "%.1f"): String? = if (has(k)) Lang.number(fmt, s.optDouble(k)) else null
        fun n(k: String, @StringRes unit: Int): String? = if (has(k)) "${Words(unit, s.optDouble(k).roundToLong())}" else null
        // Two values flow like the words of their name, so in Arabic the first one is on the right too. One value with a unit does not turn around.
        val rows = listOf(
            Lang.s(R.string.sessions_game) to s.optString("game"),
            Lang.s(R.string.run_duration) to n("durationSec", R.string.time_seconds),
            Lang.s(R.string.perf_avg_fps) to n("avgFps"), Lang.s(R.string.perf_low1) to n("low1Fps"), Lang.s(R.string.perf_low01) to n("low01Fps"),
            Lang.s(R.string.perf_min_max_fps) to if (s.has("minFps")) Lang.line(listOf("${n("minFps")}", "${n("maxFps")}"), " / ") else null,
            Lang.s(R.string.perf_frametime, "p50", "p95", "p99") to
                if (s.has("frametimeP50Ms")) Lang.s(R.string.perf_frametime_value, n("frametimeP50Ms"), n("frametimeP95Ms"), n("frametimeP99Ms")) else null,
            Lang.s(R.string.perf_stutters) to if (s.has("stutters")) s.optInt("stutters").toString() else null,
            Lang.s(R.string.perf_gpu_load) to if (s.has("gpuLoadAvg")) Lang.s(R.string.perf_percent_value, n("gpuLoadAvg", "%.0f"), n("gpuLoadMax", "%.0f")) else null,
            Lang.s(R.string.perf_game_cpu) to if (s.has("gameCpuAvg")) Lang.s(R.string.perf_cpu_value, n("gameCpuAvg"), n("gameCpuMax"), n("gameCoresAvg")) else null,
            Lang.s(R.string.perf_ram_peak) to n("ramPeakMb", R.string.unit_mb),
            Lang.s(R.string.perf_ram_free) to n("memAvailMinMb", R.string.unit_mb),
            Lang.s(R.string.perf_swap_peak) to n("swapPeakMb", R.string.unit_mb),
            fileReadsRow(s),
            Lang.s(R.string.perf_vram_peak) to n("vidmemPeakMb", R.string.unit_mb),
            Lang.s(R.string.perf_battery_temp) to if (s.has("battTempAvgC")) Lang.s(R.string.perf_temperature_value, n("battTempAvgC"), n("battTempMaxC")) else null,
            Lang.s(R.string.perf_power) to n("powerAvgMw", R.string.perf_milliwatt),
            Lang.s(R.string.perf_freq) to
                if (s.has("cpuFreqAvgMhz")) Lang.s(R.string.perf_mhz_value, n("cpuFreqAvgMhz", "%.0f"), n("gpuFreqAvgMhz", "%.0f") ?: Lang.s(R.string.perf_unknown)) else null,
            Lang.s(R.string.run_driver) to (s.optString("driver") + " " + s.optString("driverVersion")).trim(),
            Lang.s(R.string.perf_emulator) to Box64Presets.emulatorText(s.optString("emulator")), Lang.s(R.string.game_resolution) to s.optString("resolution"),
            Lang.s(R.string.fps_limit) to if (s.optInt("fpsLimit") > 0) s.optInt("fpsLimit").toString() else Lang.s(R.string.perf_no_limit),
            "DXVK" to s.optString("dxvk"), Lang.s(R.string.sessions_part_device) to s.optString("device")
        )
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!s.optBoolean("dxvkStats"))
                Text(Lang.s(R.string.perf_no_frames),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    rows.forEach { (k, v) -> if (!v.isNullOrBlank()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(k, Modifier.weight(0.45f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(Lang.value(v), Modifier.weight(0.55f), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    } }
                }
            }
            Chart(R.string.perf_chart_frametime, d.frametimeMs, Color(0xFF4FC3F7))
            Chart(R.string.perf_chart_gpu, d.gpuLoad, Color(0xFF81C784), fixedMax = 100.0)
            Chart(R.string.perf_chart_cpu, d.cpu, Color(0xFFFFB74D))
            Chart(R.string.perf_chart_ram, d.ram, Color(0xFFBA68C8))
            Chart(R.string.perf_chart_temp, d.temp, Color(0xFFE57373))
        }
    }

    /** The time goes from left to right in every language: a canvas does not turn around. */
    @Composable
    private fun Chart(@StringRes title: Int, v: DoubleArray, color: Color, fixedMax: Double? = null) {
        if (v.size < 2) return
        val grid = MaterialTheme.colorScheme.outlineVariant
        val max = fixedMax ?: (v.max().coerceAtLeast(1e-6) * 1.1)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.padding(10.dp)) {
                Text(
                    Lang.line(listOf(
                        Lang.s(title),
                        Lang.line(listOf(Lang.s(R.string.perf_chart_avg, Lang.number("%.1f", v.average())), Lang.s(R.string.perf_chart_max, Lang.number("%.1f", v.max()))), "  ")
                    ), "   "),
                    style = MaterialTheme.typography.labelMedium
                )
                Canvas(Modifier.fillMaxWidth().height(110.dp).padding(top = 6.dp)) {
                    for (i in 0..2) drawLine(grid, Offset(0f, size.height * i / 2), Offset(size.width, size.height * i / 2), 1f)
                    val path = Path()
                    v.forEachIndexed { i, y ->
                        val px = size.width * i / (v.size - 1)
                        val py = size.height * (1f - (y / max).toFloat().coerceIn(0f, 1f))
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    drawPath(path, color, style = Stroke(width = 2f))
                }
            }
        }
    }
}
