package com.niagara.clone

import android.graphics.drawable.Drawable

/** One launchable app shown in the list. */
data class AppInfo(
    val label: String,
    val pkg: String,
    val icon: Drawable
)
