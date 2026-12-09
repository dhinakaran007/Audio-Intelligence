package com.audi

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.audi.ui.disclaimer.DisclaimerScreen
import com.audi.ui.main.MainScreen

private const val PREFS_NAME = "audi_prefs"
private const val KEY_DISCALIMER_ACCEPTED = "discalimer_accepted"

@Composable
fun MainNavigation() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val startDestination = remember {
        if (prefs.getBoolean(KEY_DISCALIMER_ACCEPTED, false)) Main else Disclaimer
    }

    val backStack = rememberNavBackStack(startDestination)

    NavDisplay(
        backStack = backStack,
        onBack = { backStack.removeLastOrNull() },
        entryProvider =
            entryProvider {
                entry<Disclaimer> {
                    // MainScreen(onItemClick = { navKey -> backStack.add(navKey) })
                    DisclaimerScreen(
                        onAccept = {
                            prefs.edit { putBoolean(KEY_DISCALIMER_ACCEPTED, true) }
                            backStack.clear()
                            backStack.add(Main)
                        },
                    )
                }
                entry<Main> {
                    MainScreen(onItemClick = { navKey -> backStack.add(navKey) })
                }
            },
    )
}
