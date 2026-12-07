package team.sopa.boar.ui

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import team.sopa.boar.engine.models.CatalogAsset
import team.sopa.boar.engine.models.PackDescription
import team.sopa.boar.ui.theme.Boar

/**
 * A knowledge pack's description on its card (adam, Dec 7): in the user's language; over 120 characters it shows cut at
 * a word with "… more", a tap shows it whole with "less" to fold it back. A shorter one shows whole, with no link.
 */
@Composable
fun PackDescriptionText(asset: CatalogAsset, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val full = assetDescription(asset)
    val cut = PackDescription.cut(full)
    if (cut == null) {
        Text(full, style = style, color = color, modifier = modifier)
        return
    }
    var open by rememberSaveable(asset.id) { mutableStateOf(false) }
    val more = t("native.packs.more")
    val less = t("native.packs.less")
    val link = SpanStyle(color = Boar.colors.textAccentCyan, fontWeight = FontWeight.Bold)
    val text = buildAnnotatedString {
        if (open) {
            append(full)
            append(" ")
            withStyle(link) { append(less) }
        } else {
            append(cut)
            append("… ")
            withStyle(link) { append(more) }
        }
    }
    Text(text, style = style, color = color,
        modifier = modifier.clickable(onClickLabel = if (open) less else more) { open = !open })
}
