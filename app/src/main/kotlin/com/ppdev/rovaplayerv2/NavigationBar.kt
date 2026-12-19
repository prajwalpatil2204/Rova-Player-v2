package com.ppdev.rovaplayerv2

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.ppdev.rovaplayerv2.designsystem.*

internal enum class Tab(val icon: Int) {
    Home(RovaIcons.Home), Library(RovaIcons.Library), Search(RovaIcons.Search), Studio(RovaIcons.Studio),
}

@Composable
internal fun TabBar(selected: Tab, choose: (Tab) -> Unit, rail: Boolean) {
    if (rail) {
        Column(Modifier.width(88.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = 24.dp)
            .selectableGroup(), horizontalAlignment = Alignment.CenterHorizontally) {
            Tab.entries.forEach { TabItem(it, it == selected, Modifier.fillMaxWidth(), choose) }
        }
    } else {
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().selectableGroup().padding(bottom = 4.dp)) {
            Tab.entries.forEach { TabItem(it, it == selected, Modifier.weight(1f), choose) }
        }
    }
}

@Composable
private fun TabItem(tab: Tab, selected: Boolean, modifier: Modifier, choose: (Tab) -> Unit) {
    Column(modifier.heightIn(min = 72.dp).selectable(selected, role = Role.Tab, onClick = { choose(tab) }).padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(56.dp, 30.dp).background(if (selected) colors.surfaceContainerHighest else Color.Transparent, CircleShape),
            contentAlignment = Alignment.Center) {
            Glyph(tab.icon, tint = if (selected) colors.primary else colors.outline)
        }
        Text(tab.name, style = type.labelSmall, color = if (selected) colors.onSurface else colors.outline)
    }
}
