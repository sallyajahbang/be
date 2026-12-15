package com.sally.scratchlauncher.core

import androidx.compose.runtime.mutableStateOf
import com.sally.scratchlauncher.core.download.MojangVersion

/**
 * Process-lifetime holder for "which version is currently selected".
 * Deliberately simple (not a full ViewModel/DI setup) — fine for a
 * single-activity app at this stage; revisit if screens multiply.
 */
object SelectedVersionHolder {
    val selected = mutableStateOf<MojangVersion?>(null)
}
