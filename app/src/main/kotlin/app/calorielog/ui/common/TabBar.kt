package app.calorielog.ui.common

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import app.calorielog.R

enum class Tab(@StringRes val label: Int, @DrawableRes val icon: Int) {
    LOG(R.string.tab_log, R.drawable.ic_tab_log),
    ANALYTICS(R.string.tab_analytics, R.drawable.ic_tab_analytics),
}

/** The bar under the two main screens. */
@Composable
fun TabBar(current: Tab, onLog: () -> Unit, onAnalytics: () -> Unit) {
    NavigationBar {
        Tab.entries.forEach { tab ->
            NavigationBarItem(
                selected = tab == current,
                onClick = { if (tab != current) if (tab == Tab.LOG) onLog() else onAnalytics() },
                icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                label = { Text(stringResource(tab.label)) },
            )
        }
    }
}
