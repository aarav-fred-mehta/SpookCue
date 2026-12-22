package dev.spookcue.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.spookcue.R
import dev.spookcue.data.model.JumpScare
import dev.spookcue.ui.theme.CrimsonDark
import dev.spookcue.ui.theme.CrimsonLight
import dev.spookcue.ui.theme.LunarBorder
import dev.spookcue.ui.theme.LunarSlate
import dev.spookcue.ui.theme.LunarSlateDim
import dev.spookcue.ui.theme.LunarSlateMuted
import dev.spookcue.ui.theme.LunarSurface
import dev.spookcue.ui.theme.LunarWhite
import dev.spookcue.ui.theme.PureBlack
import dev.spookcue.ui.theme.TextPrimary
import dev.spookcue.ui.theme.TextSecondary
import dev.spookcue.ui.theme.TheaterAmber
import dev.spookcue.util.formatTimeMs

enum class ScareRowStyle {
    PREVIEW,
    SYNC_NEXT,
    SYNC_LIST
}

/**
 * Shared spoiler-safe jump-scare row used across the movie detail sheet and live sync screen.
 * Descriptions stay masked until tapped so viewers do not spoil upcoming scenes by accident.
 */
@Composable
fun ScareRow(
    scare: JumpScare,
    isRevealed: Boolean,
    style: ScareRowStyle,
    onToggleReveal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isMajor = scare.type.equals("major", ignoreCase = true)

    val containerColor: Color
    val containerBorder: Color
    val cornerRadius: Dp
    val horizPad: Dp
    val vertPad: Dp
    val timeBg: Color
    val timeBorder: BorderStroke?
    val timeColor: Color
    val timeFontSize: TextUnit
    val severityBg: Color
    val severityBorder: BorderStroke?
    val severityColor: Color
    val severityLabel: String
    val hiddenText: String
    val emptyDescText: String
    val hiddenColor: Color
    val revealedColor: Color
    val iconTint: Color
    val iconSize: Dp

    when (style) {
        ScareRowStyle.PREVIEW -> {
            containerColor = PureBlack
            containerBorder = LunarBorder.copy(alpha = 0.5f)
            cornerRadius = 6.dp
            horizPad = 10.dp
            vertPad = 8.dp
            timeBg = if (isMajor) CrimsonDark.copy(alpha = 0.45f) else LunarSurface
            timeBorder = BorderStroke(1.dp, if (isMajor) CrimsonLight.copy(alpha = 0.35f) else LunarBorder)
            timeColor = if (isMajor) TextPrimary else LunarSlate
            timeFontSize = 11.sp
            severityBg = if (isMajor) CrimsonDark.copy(alpha = 0.65f) else PureBlack
            severityBorder = null
            severityColor = if (isMajor) CrimsonLight else TextSecondary
            severityLabel = if (isMajor) "MAJOR" else "MINOR"
            hiddenText = "Tap to reveal description"
            emptyDescText = "No description"
            hiddenColor = LunarSlateMuted
            revealedColor = TextPrimary
            iconTint = LunarSlateMuted
            iconSize = 16.dp
        }
        ScareRowStyle.SYNC_NEXT -> {
            containerColor = LunarSurface
            containerBorder = if (isMajor) TheaterAmber.copy(alpha = 0.5f) else LunarBorder
            cornerRadius = 10.dp
            horizPad = 14.dp
            vertPad = 12.dp
            timeBg = LunarBorder
            timeBorder = null
            timeColor = if (isMajor) TheaterAmber else LunarSlate
            timeFontSize = 12.sp
            severityBg = if (isMajor) TheaterAmber.copy(alpha = 0.15f) else PureBlack
            severityBorder = BorderStroke(1.dp, if (isMajor) TheaterAmber.copy(alpha = 0.4f) else LunarBorder)
            severityColor = if (isMajor) TheaterAmber else LunarSlateDim
            severityLabel = if (isMajor) "MAJOR SCARE" else "MINOR SCARE"
            hiddenText = "Next scare (tap to reveal hint)"
            emptyDescText = "No description"
            hiddenColor = LunarSlateMuted
            revealedColor = LunarWhite
            iconTint = if (isRevealed) LunarSlate else LunarSlateDim
            iconSize = 18.dp
        }
        ScareRowStyle.SYNC_LIST -> {
            containerColor = LunarSurface
            containerBorder = LunarBorder
            cornerRadius = 8.dp
            horizPad = 12.dp
            vertPad = 10.dp
            timeBg = LunarBorder
            timeBorder = null
            timeColor = if (isMajor) TheaterAmber else LunarSlate
            timeFontSize = 11.sp
            severityBg = if (isMajor) TheaterAmber.copy(alpha = 0.15f) else PureBlack
            severityBorder = BorderStroke(1.dp, if (isMajor) TheaterAmber.copy(alpha = 0.4f) else LunarBorder)
            severityColor = if (isMajor) TheaterAmber else LunarSlateDim
            severityLabel = if (isMajor) "MAJOR" else "MINOR"
            hiddenText = "Hidden (tap to reveal)"
            emptyDescText = "No description available"
            hiddenColor = LunarSlateDim
            revealedColor = LunarWhite
            iconTint = if (isRevealed) LunarSlate else LunarSlateDim
            iconSize = 16.dp
        }
    }

    Row(
        modifier = modifier
            .background(containerColor, RoundedCornerShape(cornerRadius))
            .border(1.dp, containerBorder, RoundedCornerShape(cornerRadius))
            .clickable(onClick = onToggleReveal)
            .padding(horizontal = horizPad, vertical = vertPad),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            color = timeBg,
            shape = RoundedCornerShape(4.dp),
            border = timeBorder
        ) {
            Text(
                text = scare.resolvedTimeMs.formatTimeMs(),
                color = timeColor,
                fontSize = timeFontSize,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = if (style == ScareRowStyle.SYNC_NEXT) 7.dp else 6.dp, vertical = if (style == ScareRowStyle.SYNC_NEXT) 3.dp else 2.dp)
            )
        }

        Spacer(modifier = Modifier.width(if (style == ScareRowStyle.SYNC_NEXT) 10.dp else 8.dp))

        Surface(
            color = severityBg,
            shape = RoundedCornerShape(if (style == ScareRowStyle.SYNC_NEXT) 4.dp else 3.dp),
            border = severityBorder
        ) {
            Text(
                text = severityLabel,
                color = severityColor,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = if (style == ScareRowStyle.SYNC_NEXT) 6.dp else 5.dp, vertical = if (style == ScareRowStyle.SYNC_NEXT) 2.dp else 1.dp)
            )
        }

        Spacer(modifier = Modifier.width(if (style == ScareRowStyle.PREVIEW) 8.dp else 10.dp))

        Text(
            text = if (isRevealed) {
                scare.description.ifBlank { emptyDescText }
            } else {
                hiddenText
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (isRevealed) revealedColor else hiddenColor,
            maxLines = if (isRevealed) 3 else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        Spacer(modifier = Modifier.width(if (style == ScareRowStyle.SYNC_NEXT) 8.dp else 6.dp))

        Icon(
            painter = painterResource(
                id = if (isRevealed) R.drawable.ic_visibility_off else R.drawable.ic_visibility
            ),
            contentDescription = if (isRevealed) "Hide" else "Reveal",
            tint = iconTint,
            modifier = Modifier.size(iconSize)
        )
    }
}
