package dev.mish.player.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// TEMP: battery lock for one test build. Remove when the user says so.
private const val LOCK_AT_OR_BELOW = 50

@Composable
fun BatteryLockGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var percent by remember { mutableStateOf(readBatteryPercent(context)) }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                batteryPercent(intent)?.let { percent = it }
            }
        }
        val sticky = runCatching {
            context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        sticky?.let { batteryPercent(it) }?.let { percent = it }
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    val level = percent
    if (level != null && level <= LOCK_AT_OR_BELOW) {
        BatteryLockScreen(level)
    } else {
        content()
    }
}

private fun readBatteryPercent(context: Context): Int? {
    val intent = runCatching {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }.getOrNull()
    return intent?.let { batteryPercent(it) }
}

private fun batteryPercent(intent: Intent): Int? {
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    if (level < 0 || scale <= 0) return null
    return (level * 100) / scale
}

@Composable
private fun BatteryLockScreen(level: Int) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF1C0508), Color(0xFF08080A))))
            .safeDrawingPadding()
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            BatteryGlyph(level)
            Text(
                "GO CHARGE",
                fontFamily = MishFont,
                fontSize = 46.sp,
                lineHeight = 52.sp,
                color = Color(0xFFFF3B30),
                textAlign = TextAlign.Center,
            )
            Text(
                "$level%",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "mish is locked until your battery hits 51%.\nplug in and let it charge.",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 15.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun BatteryGlyph(level: Int, modifier: Modifier = Modifier) {
    val fill = level.coerceIn(0, 100) / 100f
    Row(
        modifier
            .width(160.dp)
            .height(78.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .border(3.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(14.dp))
                .padding(6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (fill > 0f) {
                Box(
                    Modifier
                        .fillMaxWidth(fill)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFFFF3B30))
                )
            }
        }
        Box(
            Modifier
                .width(8.dp)
                .height(28.dp)
                .clip(RoundedCornerShape(topEnd = 5.dp, bottomEnd = 5.dp))
                .background(Color.White.copy(alpha = 0.85f))
        )
    }
}
