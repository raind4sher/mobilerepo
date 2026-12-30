package dev.mish.player.ui

import android.Manifest
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.mish.player.CrashLog
import dev.mish.player.MishBaseTheme
import dev.mish.player.MishLayoutStyle
import dev.mish.player.data.MishGreeting
import dev.mish.player.data.ProfileStore
import dev.mish.player.player.PlayerViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private enum class Stage { INTRO, SETUP, MISH_ID, MAIN }

@Composable
fun MishRoot() {
    val vm: PlayerViewModel = viewModel()
    val settings = vm.settings
    val profile = vm.profile
    val themeStore = vm.themeStore

    val recordLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val context = LocalContext.current
    var crashReport by remember { mutableStateOf(CrashLog.read(context)) }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        recordLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    val activeTheme = themeStore.activeTheme
    val accent = remember(
        activeTheme.id, activeTheme.accentHex, vm.currentTrack?.id, vm.currentTrack?.artwork, settings.albumArtAccent
    ) {
        val themeAccent = Color(activeTheme.accentHex)
        if (settings.albumArtAccent) {
            artworkAccent(vm.currentTrack?.artwork)?.let { lerp(themeAccent, it, 0.65f) } ?: themeAccent
        } else themeAccent
    }
    val main = if (vm.isSpecialUnderscores) Color.Black else Color(activeTheme.mainHex)

    var stage by remember {
        mutableStateOf(
            when {
                !settings.setupComplete -> Stage.INTRO
                !profile.isSignedUp -> Stage.INTRO
                else -> Stage.INTRO
            }
        )
    }

    CompositionLocalProvider(LocalMishAccent provides accent, LocalMishMain provides main) {
        BatteryLockGate {
            Box(Modifier.fillMaxSize().background(Color(0xFF08080A))) {
                val report = crashReport
                if (report != null) {
                    CrashScreen(report) {
                        CrashLog.clear(context)
                        crashReport = null
                    }
                } else when (stage) {
                    Stage.INTRO -> MishLogoIntro {
                        stage = when {
                            !settings.setupComplete -> Stage.SETUP
                            !profile.isSignedUp -> Stage.MISH_ID
                            else -> Stage.MAIN
                        }
                    }

                    Stage.SETUP -> MishSetupWizard(vm) {
                        stage = if (profile.isSignedUp) Stage.MAIN else Stage.MISH_ID
                    }

                    Stage.MISH_ID -> MishIDSignUp(vm) {
                        stage = Stage.MAIN
                    }

                    Stage.MAIN -> MainScreen(vm)
                }
            }
        }
    }
}

// MARK: - Crash screen

@Composable
private fun CrashScreen(report: String, onDismiss: () -> Unit) {
    val accent = LocalMishAccent.current
    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF08080A))
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("mish crashed last time", fontFamily = MishFont, color = accent, fontSize = 22.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text("Send a screenshot of this to the dev", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(14.dp))
        Text(
            report,
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(18.dp))
        Box(
            Modifier
                .clip(CircleShape)
                .background(accent)
                .clickable { onDismiss() }
                .padding(horizontal = 26.dp, vertical = 12.dp)
        ) {
            Text("Continue", color = Color.Black, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }
        Spacer(Modifier.height(24.dp))
    }
}

// MARK: - Logo intro

@Composable
private fun MishLogoIntro(onFinished: () -> Unit) {
    val letters = listOf("m", "i", "s", "h")
    var landed by remember { mutableStateOf(List(4) { false }) }
    var pulse by remember { mutableStateOf(false) }
    var glow by remember { mutableStateOf(false) }
    var showEcho1 by remember { mutableStateOf(false) }
    var showEcho2 by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        for (i in letters.indices) {
            delay(if (i == 0) 300 else 120)
            landed = landed.toMutableList().also { it[i] = true }
        }
        delay(100)
        showEcho1 = true
        pulse = true
        glow = true
        launch {
            delay(80)
            pulse = false
            glow = false
        }
        delay(150)
        showEcho2 = true
        delay(1500)
        onFinished()
    }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val fontSize = minOf(maxWidth.value * 0.25f, 112f)
        Box(contentAlignment = Alignment.Center) {
            if (showEcho2) EchoLogo(letters, fontSize, 1.8f, 0.25f, 900)
            if (showEcho1) EchoLogo(letters, fontSize, 1.4f, 0.45f, 700)

            val scale by animateFloatAsState(if (pulse) 1.07f else 1f, label = "pulse")
            Box(
                Modifier.graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    letters.forEachIndexed { i, ch ->
                        val y by animateFloatAsState(
                            targetValue = if (landed[i]) 0f else -fontSize * 1.4f,
                            animationSpec = spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessMediumLow),
                            label = "drop$i",
                        )
                        val rot by animateFloatAsState(
                            targetValue = if (landed[i]) 0f else if (i % 2 == 0) -14f else 14f,
                            animationSpec = spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessMediumLow),
                            label = "rot$i",
                        )
                        val alpha by animateFloatAsState(if (landed[i]) 1f else 0f, label = "alpha$i")
                        Text(
                            ch,
                            fontFamily = MishFont,
                            fontSize = fontSize.sp,
                            color = if (glow) Color.White else Color.White.copy(alpha = 0.92f),
                            modifier = Modifier.graphicsLayer {
                                translationY = y
                                rotationZ = rot
                                this.alpha = alpha
                                scaleX = if (landed[i]) 1f else 1.25f
                                scaleY = if (landed[i]) 1f else 1.25f
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EchoLogo(letters: List<String>, fontSize: Float, endScale: Float, startOpacity: Float, durationMs: Int) {
    val scale = remember { Animatable(1f) }
    val alpha = remember { Animatable(startOpacity) }
    LaunchedEffect(Unit) {
        launch { scale.animateTo(endScale, tween(durationMs, easing = LinearOutSlowInEasing)) }
        alpha.animateTo(0f, tween(durationMs))
    }
    Row(
        Modifier.graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
            this.alpha = alpha.value
        }
    ) {
        letters.forEach { ch ->
            Text(ch, fontFamily = MishFont, fontSize = fontSize.sp, color = Color.White)
        }
    }
}

// MARK: - Shared building blocks

@Composable
fun MishAvatar(profile: ProfileStore, size: Dp) {
    val bitmap = profile.avatar
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.12f))
            .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            androidx.compose.foundation.Image(
                bitmap = bitmap.asImageBitmapCompat(),
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(Icons.Rounded.Person, contentDescription = null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(size * 0.5f))
        }
    }
}

private fun android.graphics.Bitmap.asImageBitmapCompat() = this.asImageBitmap()

@Composable
fun MishTextField(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, keyboardType: KeyboardType = KeyboardType.Text) {
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
        cursorBrush = SolidColor(LocalMishAccent.current),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
        modifier = modifier,
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Text(placeholder, color = Color.White.copy(alpha = 0.4f), fontSize = 15.sp)
                inner()
            }
        },
    )
}

@Composable
private fun StepHeader(title: String, subtitle: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(top = 24.dp)) {
        Text(title, fontFamily = MishFont, fontSize = 30.sp, color = LocalMishAccent.current, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(subtitle, color = Color.White.copy(alpha = 0.65f), fontSize = 14.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun WizardButton(title: String, enabled: Boolean = true, onClick: () -> Unit) {
    val accent = LocalMishAccent.current
    Box(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 18.dp)
            .clip(CircleShape)
            .background(if (enabled) accent else accent.copy(alpha = 0.3f))
            .clickable(enabled = enabled) { onClick() }
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(title, color = Color.Black, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
    }
}

// MARK: - Setup wizard

@Composable
fun MishSetupWizard(vm: PlayerViewModel, onFinished: () -> Unit) {
    val settings = vm.settings
    var step by remember { mutableStateOf(0) }
    val accent = LocalMishAccent.current

    Box(Modifier.fillMaxSize()) {
        Backdrop(settings.baseTheme, Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp)) {
            if (step < 3) {
                Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.Center) {
                    for (i in 0 until 3) {
                        Box(
                            Modifier
                                .padding(horizontal = 4.dp)
                                .height(8.dp)
                                .width(if (i == step) 22.dp else 8.dp)
                                .clip(CircleShape)
                                .background(if (i == step) accent else Color.White.copy(alpha = 0.25f))
                        )
                    }
                }
            }
            when (step) {
                0 -> FolderStep(vm = vm) { step = 1 }
                1 -> ThemeStep(vm) { step = 2 }
                2 -> LayoutStep(vm) { step = 3 }
                else -> SaveStep {
                    settings.setupComplete = true
                    onFinished()
                }
            }
        }
    }
}

@Composable
private fun FolderStep(vm: PlayerViewModel, onNext: () -> Unit) {
    val context = LocalContext.current
    val accent = LocalMishAccent.current
    var phase by remember { mutableStateOf(0) } // 0 idle, 1 indexing, 2 done
    var count by remember { mutableStateOf(0) }

    val pickFolder = rememberFolderPicker { uri, flags ->
        vm.addFolder(uri, flags)
        phase = 1
    }

    LaunchedEffect(phase) {
        if (phase == 1) {
            val start = System.currentTimeMillis()
            val found = kotlinx.coroutines.withTimeoutOrNull(20_000) {
                snapshotFlow { vm.tracks.size }.first { it > 0 }
            } ?: 0
            val elapsed = System.currentTimeMillis() - start
            if (elapsed < 2200) delay(2200 - elapsed)
            count = if (found > 0) found else vm.tracks.size
            phase = 2
        }
    }

    Column(Modifier.fillMaxSize()) {
        StepHeader("Where's your music?", "Pick the folder your songs live in. Mish will take it from there.")
        Spacer(Modifier.weight(1f))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            when (phase) {
                0 -> Icon(Icons.Rounded.Folder, contentDescription = null, tint = accent, modifier = Modifier.size(76.dp))
                1 -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    androidx.compose.material3.CircularProgressIndicator(color = accent, strokeWidth = 6.dp, modifier = Modifier.size(76.dp))
                    Spacer(Modifier.height(20.dp))
                    Text("INDEXING…", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                }
                else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = accent, modifier = Modifier.size(76.dp))
                    Spacer(Modifier.height(12.dp))
                    Text("$count song${if (count == 1) "" else "s"} found", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                }
            }
        }
        Spacer(Modifier.weight(1f))
        when (phase) {
            0 -> WizardButton("Choose music folder") { pickFolder() }
            1 -> WizardButton("Indexing…", enabled = false) {}
            else -> WizardButton("Continue") { onNext() }
        }
    }
    // keep context referenced for lint
    if (context == context) Unit
}

@Composable
private fun ThemeStep(vm: PlayerViewModel, onNext: () -> Unit) {
    val settings = vm.settings
    val accent = LocalMishAccent.current
    Column(Modifier.fillMaxSize()) {
        StepHeader("Pick your base", "You can change this later in settings.")
        Spacer(Modifier.height(16.dp))
        for (theme in MishBaseTheme.entries) {
            val selected = settings.baseTheme == theme
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.07f))
                    .border(2.dp, if (selected) accent else Color.Transparent, RoundedCornerShape(16.dp))
                    .clickable { settings.baseTheme = theme }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp))) {
                    Backdrop(theme, Modifier.fillMaxSize())
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(theme.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text(theme.blurb, color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                }
                if (selected) Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = accent)
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.07f))
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Match the song", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text("Use the album art's colors as the accent", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
            }
            androidx.compose.material3.Switch(checked = settings.albumArtAccent, onCheckedChange = { settings.albumArtAccent = it })
        }
        Spacer(Modifier.weight(1f))
        WizardButton("Continue") { onNext() }
    }
}

@Composable
private fun LayoutStep(vm: PlayerViewModel, onNext: () -> Unit) {
    val settings = vm.settings
    val accent = LocalMishAccent.current
    Column(Modifier.fillMaxSize()) {
        StepHeader("How should it look?", "Choose a player layout.")
        Spacer(Modifier.height(16.dp))
        for (style in MishLayoutStyle.entries) {
            val selected = settings.layout == style
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.07f))
                    .border(2.dp, if (selected) accent else Color.Transparent, RoundedCornerShape(18.dp))
                    .clickable { settings.layout = style }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(accent.copy(alpha = 0.35f))
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(style.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text(
                        when (style) {
                            MishLayoutStyle.CLASSIC -> "Big artwork, lyrics preview below"
                            MishLayoutStyle.VINYL -> "Spinning record you can drag to scrub"
                            MishLayoutStyle.MINIMAL -> "Compact header, controls first"
                        },
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 12.sp,
                    )
                }
                if (selected) Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = accent)
            }
        }
        Spacer(Modifier.weight(1f))
        WizardButton("Continue") { onNext() }
    }
}

@Composable
private fun SaveStep(onFinished: () -> Unit) {
    val accent = LocalMishAccent.current
    var appeared by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        if (appeared) 1f else 0.01f,
        spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessVeryLow),
        label = "disk",
    )
    val rotation by animateFloatAsState(if (appeared) 0f else -720f, spring(dampingRatio = 0.62f), label = "diskrot")
    val alpha by animateFloatAsState(if (appeared) 1f else 0f, tween(600), label = "diskalpha")

    LaunchedEffect(Unit) {
        appeared = true
        delay(1400)
        done = true
        delay(1300)
        onFinished()
    }

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(96.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        rotationZ = rotation
                        this.alpha = alpha
                    }
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent),
                contentAlignment = Alignment.Center,
            ) {
                Text("mish", fontFamily = MishFont, color = Color.Black, fontSize = 26.sp)
            }
            if (done) {
                Icon(
                    Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = Color(0xFF4CD964),
                    modifier = Modifier.size(34.dp).align(Alignment.BottomEnd).padding(start = 70.dp, top = 70.dp),
                )
            }
        }
        Spacer(Modifier.height(26.dp))
        Text(
            if (done) "Setup complete" else "Saving your setup…",
            fontFamily = MishFont,
            color = accent,
            fontSize = 25.sp,
        )
    }
}

// MARK: - mishID

@Composable
fun MishIDForm(profile: ProfileStore, first: String, onFirst: (String) -> Unit, user: String, onUser: (String) -> Unit) {
    val context = LocalContext.current
    val accent = LocalMishAccent.current
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            if (bytes != null) {
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp != null) profile.avatar = ProfileStore.downscaled(bmp)
            }
        }
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.clickable {
            pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }) {
            MishAvatar(profile, 112.dp)
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.CameraAlt, contentDescription = "Choose profile picture", tint = Color.Black, modifier = Modifier.size(15.dp))
            }
        }
        Spacer(Modifier.height(18.dp))
        MishTextField(first, onFirst, "First name")
        Spacer(Modifier.height(12.dp))
        MishTextField(
            user,
            { raw ->
                val cleaned = ProfileStore.cleanUsername(raw)
                onUser(cleaned)
            },
            "Username",
            keyboardType = KeyboardType.Ascii,
        )
    }
}

@Composable
fun MishIDSignUp(vm: PlayerViewModel, onContinue: () -> Unit) {
    val profile = vm.profile
    var first by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    val accent = LocalMishAccent.current
    val canContinue = first.trim().isNotEmpty() && user.isNotEmpty()

    Box(Modifier.fillMaxSize()) {
        Backdrop(vm.settings.baseTheme, Modifier.fillMaxSize())
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("create your mishID", fontFamily = MishFont, color = Color.White, fontSize = 28.sp)
            Spacer(Modifier.height(6.dp))
            Text("Just for this device. Nothing gets uploaded.", color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp)
            Spacer(Modifier.height(26.dp))
            MishIDForm(profile, first, { first = it }, user, { user = it })
            Spacer(Modifier.height(24.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(CircleShape)
                    .background(if (canContinue) accent else accent.copy(alpha = 0.35f))
                    .clickable(enabled = canContinue) {
                        profile.firstName = first.trim()
                        profile.username = user
                        onContinue()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text("Continue", color = Color.Black, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            }
        }
    }
}

@Composable
fun MishIDEditSheet(vm: PlayerViewModel, onDismiss: () -> Unit) {
    val profile = vm.profile
    var first by remember { mutableStateOf(profile.firstName) }
    var user by remember { mutableStateOf(profile.username) }
    val accent = LocalMishAccent.current
    val canSave = first.trim().isNotEmpty() && user.isNotEmpty()

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable { onDismiss() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                .background(Color(0xFF141418))
                .clickable(enabled = false) {}
                .navigationBarsPadding()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Your mishID", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Spacer(Modifier.height(18.dp))
            MishIDForm(profile, first, { first = it }, user, { user = it })
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.1f))
                        .clickable { onDismiss() },
                    contentAlignment = Alignment.Center,
                ) { Text("Cancel", color = Color.White) }
                Box(
                    Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(CircleShape)
                        .background(if (canSave) accent else accent.copy(alpha = 0.35f))
                        .clickable(enabled = canSave) {
                            profile.firstName = first.trim()
                            profile.username = user
                            onDismiss()
                        },
                    contentAlignment = Alignment.Center,
                ) { Text("Save", color = Color.Black, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

// unused helper kept for potential greeting use
@Composable
fun greetingFor(profile: ProfileStore): String = remember(profile.firstName) { MishGreeting.text(profile.firstName) }
