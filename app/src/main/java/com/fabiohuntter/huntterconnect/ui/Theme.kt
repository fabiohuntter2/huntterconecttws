package com.fabiohuntter.huntterconnect.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Identidade HUNTTER CONNECT: preto, azul-marinho, azul eletrico e ciano; paineis de vidro com borda iluminada. */
object H {
    val Black = Color(0xFF02050D)
    val Navy = Color(0xFF081634)
    val Electric = Color(0xFF1F6BFF)
    val Cyan = Color(0xFF2FD8FF)
    val Text = Color(0xFFF2F6FC)
    val Muted = Color(0xFFAEBED5)
    val Amber = Color(0xFFFFC24A)
    val Green = Color(0xFF4BE3A0)
    val Red = Color(0xFFFF7A85)

    val Background = Brush.verticalGradient(listOf(Color(0xFF0B1E46), Color(0xFF050B1A), Black))
    val Glass = Brush.linearGradient(listOf(Color(0xE6122A57), Color(0xD90A1530)))
    val Blue = Brush.horizontalGradient(listOf(Electric, Cyan))
    val Silver = Brush.verticalGradient(0f to Color.White, 0.48f to Color(0xFFC3CDDA), 0.6f to Color(0xFF7F8B9D), 1f to Color(0xFFE6ECF3))
}

@Composable
fun HuntterTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = H.Cyan, onPrimary = H.Black, primaryContainer = Color(0xFF14336E), onPrimaryContainer = H.Text,
        secondary = H.Electric, onSecondary = Color.White, secondaryContainer = Color(0xFF14336E), onSecondaryContainer = H.Text,
        background = H.Black, onBackground = H.Text, surface = H.Navy, onSurface = H.Text,
        surfaceVariant = Color(0xFF14284F), onSurfaceVariant = H.Muted, outline = Color(0xFF4A6796), outlineVariant = Color(0xFF27406F),
        surfaceContainer = Color(0xFF0C1B3D), surfaceContainerHigh = Color(0xFF0F2148), surfaceContainerHighest = Color(0xFF14284F),
        error = H.Red, onError = H.Black,
    ),
    content = content,
)

@Composable
fun Glass(modifier: Modifier = Modifier, highlight: Boolean = false, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(H.Glass)
            .border(1.dp, H.Cyan.copy(alpha = if (highlight) 0.8f else 0.28f), shape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(16.dp),
        content = content,
    )
}

@Composable
fun Badge(@DrawableRes icon: Int, tint: Color = H.Cyan) = Box(
    Modifier.size(42.dp).clip(CircleShape).background(Color(0xFF14336E)).border(1.dp, tint.copy(alpha = 0.5f), CircleShape),
    contentAlignment = Alignment.Center,
) { Icon(painterResource(icon), null, Modifier.size(22.dp), tint = tint) }

/** Linha com icone, titulo e descricao; [end] fica a direita. */
@Composable
fun Item(@DrawableRes icon: Int, title: String, detail: String?, tint: Color = H.Cyan, end: @Composable () -> Unit = {}) =
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Badge(icon, tint)
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!detail.isNullOrBlank()) Text(detail, color = H.Muted, fontSize = 13.sp, lineHeight = 18.sp)
        }
        end()
    }

@Composable
fun Title(title: String, detail: String) = Column(Modifier.padding(top = 8.dp, bottom = 4.dp)) {
    Text(title, Modifier.semantics { heading() }, fontSize = 27.sp, fontWeight = FontWeight.Black)
    Text(detail, color = H.Muted, fontSize = 14.sp)
}

@Composable
fun Section(title: String) = Text(title, Modifier.padding(top = 12.dp).semantics { heading() }, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = H.Text)

@Composable
fun Hint(text: String, color: Color = H.Muted) = Text(text, color = color, fontSize = 13.sp, lineHeight = 18.sp)

@Composable
fun Primary(text: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, modifier.heightIn(min = 48.dp), enabled) { ButtonContent(text, icon) }

@Composable
fun Secondary(text: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, enabled: Boolean = true, color: Color = H.Cyan, onClick: () -> Unit) =
    OutlinedButton(onClick, modifier.heightIn(min = 48.dp), enabled, border = BorderStroke(1.dp, color.copy(alpha = if (enabled) 0.6f else 0.2f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = color)) { ButtonContent(text, icon) }

@Composable
private fun ButtonContent(text: String, icon: Int?) {
    if (icon != null) Icon(painterResource(icon), null, Modifier.padding(end = 8.dp).size(18.dp))
    Text(text, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
fun Brand(size: Int = 36) = Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    val base = TextStyle(fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic, letterSpacing = 1.sp)
    Text("HUNTTER", style = base.copy(brush = H.Silver, fontSize = size.sp, lineHeight = size.sp))
    Text("CONNECT", style = base.copy(brush = H.Blue, fontSize = (size * 0.83f).sp, lineHeight = (size * 0.95f).sp))
}
