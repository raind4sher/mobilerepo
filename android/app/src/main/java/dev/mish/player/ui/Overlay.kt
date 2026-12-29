package dev.mish.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
fun OverlayDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF0D0D11))
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            content()
        }
    }
}

@Composable
fun DialogHeader(title: String, onClose: () -> Unit, actionLabel: String? = null, actionEnabled: Boolean = true, onAction: (() -> Unit)? = null) {
    val accent = LocalMishAccent.current
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, modifier = Modifier.align(Alignment.CenterStart))
        Text(
            if (actionLabel == null) "Done" else "Cancel",
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 15.sp,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = if (actionLabel == null) 0.dp else 68.dp)
                .then(Modifier)
                .clickableNoIndication { onClose() },
        )
        if (actionLabel != null && onAction != null) {
            Text(
                actionLabel,
                color = if (actionEnabled) accent else accent.copy(alpha = 0.4f),
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .clickableNoIndication(enabled = actionEnabled) { onAction() },
            )
        }
    }
}

fun Modifier.clickableNoIndication(enabled: Boolean = true, onClick: () -> Unit): Modifier =
    this.then(
        Modifier.clickable(enabled = enabled, indication = null, interactionSource = MutableInteractionSource()) { onClick() }
    )

@Composable
fun SheetCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .fillMaxWidth()
            .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) { content() }
}
