package com.elad.faceblur.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.elad.faceblur.R
import com.elad.faceblur.i18n.t
import com.elad.faceblur.template.Platform

/** The group's distance from the stage's top edge and its height (the drawn guides leave this room). */
internal val SafeChooserTop = 4.dp
internal val SafeChooserHeight = 50.dp

private val Stadium = RoundedCornerShape(50)

/**
 * The guides' menu, as the web's (`SafeZoneBar`): one rounded dark group of equal round buttons (the
 * three platforms, the mirror switch, close) centred over the video's stage; the chosen platform is a
 * white circle. Closing it keeps the guides on. It is over the video, so dark glass with light icons
 * whatever the theme.
 *
 * The icons are the platforms' own logos, single-colour, from Simple Icons (CC0; trademarks of their
 * owners, used only to label the platform): res/drawable platform_tiktok.xml, platform_reels.xml and
 * platform_shorts.xml.
 */
@Composable
internal fun SafeZoneBar(
    platform: Platform,
    onPlatform: (Platform) -> Unit,
    mirrored: Boolean,
    onMirrored: (Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val zone = t("אזור בטוח")
    Row(
        modifier
            .testTag(Tags.SAFE_ZONE + ".chooser")
            .semantics { contentDescription = zone }
            .background(Color.Black.copy(alpha = 0.62f), Stadium)
            .border(1.dp, Color.White.copy(alpha = 0.22f), Stadium)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (p in Platform.entries) {
                val on = p == platform
                val name = platformName(p)
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .selectable(selected = on, role = Role.RadioButton) { onPlatform(p) }
                        .testTag(Tags.SAFE_ZONE + "." + p.name)
                        .padding(2.dp)
                        .background(if (on) Color.White else Color.Transparent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(platformIconRes(p)), name, Modifier.size(20.dp), tint = if (on) Color(0xFF111111) else Color.White.copy(alpha = 0.85f))
                }
            }
        }
        Box(Modifier.width(1.dp).height(20.dp).background(Color.White.copy(alpha = 0.22f)))
        SafeMirrorButton(mirrored, onMirrored)
        Box(
            Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClose).testTag(Tags.SAFE_ZONE + ".close"),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Close, t("סגור"), Modifier.size(20.dp), tint = Color.White.copy(alpha = 0.85f)) }
    }
}

/** The file of each platform's icon. */
private fun platformIconRes(p: Platform): Int = when (p) {
    Platform.TIKTOK -> R.drawable.platform_tiktok
    Platform.REELS -> R.drawable.platform_reels
    Platform.SHORTS -> R.drawable.platform_shorts
}
