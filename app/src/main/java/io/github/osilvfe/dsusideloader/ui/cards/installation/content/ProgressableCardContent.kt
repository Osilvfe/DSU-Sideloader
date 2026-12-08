package io.github.osilvfe.dsusideloader.ui.cards.installation.content

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.osilvfe.dsusideloader.ui.components.buttons.PrimaryButton
import io.github.osilvfe.dsusideloader.ui.components.buttons.SecondaryButton

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ProgressableCardContent(
    text: String,
    showProgressBar: Boolean = false,
    isIndeterminate: Boolean = false,
    progress: Float = 0F,
    textFirstButton: String = "",
    textSecondButton: String = "",
    onClickFirstButton: (() -> Unit)? = null,
    onClickSecondButton: (() -> Unit)? = null,
) {
    // Installation progress is parsed from logcat, which reports it in bursts. Animating the
    // value keeps the bar moving smoothly instead of jumping from one report to the next.
    val animatedProgress by animateFloatAsState(
        targetValue = if (progress.isFinite()) progress.coerceIn(0F, 1F) else 0F,
        animationSpec = tween(durationMillis = 600, easing = LinearEasing),
        label = "installationProgress",
    )

    Text(text = text)
    AnimatedVisibility(visible = showProgressBar) {
        val progressBarModifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 5.dp)
        if (isIndeterminate) {
            LinearWavyProgressIndicator(modifier = progressBarModifier)
        } else {
            LinearWavyProgressIndicator(
                modifier = progressBarModifier,
                progress = { animatedProgress },
            )
        }
    }
    Spacer(modifier = Modifier.padding(top = 4.dp))
    Row {
        Spacer(modifier = Modifier.weight(1F))
        if (onClickSecondButton != null) {
            SecondaryButton(
                text = textSecondButton,
                onClick = onClickSecondButton,
            )
        }
        if (onClickFirstButton != null && onClickSecondButton != null) {
            Spacer(modifier = Modifier.padding(end = 6.dp))
        }
        if (onClickFirstButton != null) {
            PrimaryButton(
                text = textFirstButton,
                onClick = onClickFirstButton,
            )
        }
    }
}
