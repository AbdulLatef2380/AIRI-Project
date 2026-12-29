package com.airi.assistant.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import com.airi.assistant.R

/** Bundled provider artwork for a connector id, or null when none is shipped. */
@DrawableRes
fun brandIconRes(connectorId: String): Int? = when {
    connectorId == "github" -> R.drawable.ic_integration_github
    connectorId == "telegram" -> R.drawable.ic_integration_telegram
    connectorId == "google" || connectorId.startsWith("google_") -> R.drawable.ic_integration_google
    else -> generatedBrandIconRes(connectorId)
}

/** Renders the bundled artwork untinted, so provider colors stay intact in both themes. */
@Composable
fun BrandIcon(@DrawableRes res: Int, contentDescription: String?, size: Dp, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(res),
        contentDescription = contentDescription,
        modifier = modifier.size(size).clip(CircleShape),
    )
}
