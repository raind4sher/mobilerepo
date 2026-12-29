package dev.mish.player.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mish.player.BuildConfig
import dev.mish.player.discord.DiscordBridge
import dev.mish.player.player.PlayerViewModel

@Composable
fun AboutScreen(vm: PlayerViewModel) {
    val accent = LocalMishAccent.current
    var taps by remember { mutableIntStateOf(0) }
    var secret by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (secret) 1.08f else 1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessLow), label = "secretScale")

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "mish",
            fontFamily = MishFont,
            fontSize = 72.sp,
            color = accent,
            modifier = Modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clickable {
                    taps++
                    if (taps >= 7 && !secret) secret = true
                },
        )
        Spacer(Modifier.height(8.dp))
        Text("Version ${BuildConfig.VERSION_NAME} • Android port", color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp)
        Spacer(Modifier.height(10.dp))
        Text(
            "Library: ${vm.libraryStatus}\n" +
                "Folders: ${vm.roots.size} • Durable access: ${if (vm.hasDurableAccess) "yes" else "no"}",
            color = Color.White.copy(alpha = 0.4f),
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
        )
        if (vm.libraryLog.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                vm.libraryLog,
                color = Color.White.copy(alpha = 0.3f),
                fontSize = 9.sp,
                textAlign = TextAlign.Center,
            )
        }
        Text(
            "Discord: ${if (vm.discordEnabled) DiscordBridge.status else "off"}",
            color = Color.White.copy(alpha = 0.4f),
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
        if (DiscordBridge.logText.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                DiscordBridge.logText,
                color = Color.White.copy(alpha = 0.3f),
                fontSize = 9.sp,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(16.dp))
        Text("made with love by josh :3", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(
            "Ported from the iOS version (0.3 • build 160).",
            color = Color.White.copy(alpha = 0.45f),
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        AnimatedVisibility(visible = secret) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("you found it ♥", color = accent, fontSize = 15.sp)
                Text(
                    "SUPPORTERS",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    textDecoration = TextDecoration.Underline,
                    letterSpacing = 1.1.sp,
                )
                Supporter("first android tester: sunscores/@lateforthetrain_", "\"thank you for the healings healings 💝\"")
                Supporter("first partial iOS tester: Supa Sweeter/@superman776", "\"ur da goat. thx u\"")
                Supporter("first windows tester/everything tester: professorevilscores/@reemran", "\"THANK YOU FOR TRYING THE MORE BAREBONES VERSIONNN lol(but seriously ur the coolest)\"")
            }
        }
        Spacer(Modifier.height(60.dp))
    }
}

@Composable
private fun Supporter(title: String, subtitle: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
        Text(subtitle, color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp, textAlign = TextAlign.Center)
    }
}
