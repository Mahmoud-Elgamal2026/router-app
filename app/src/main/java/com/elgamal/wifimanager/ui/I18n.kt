@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.elgamal.wifimanager.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

/** true = Arabic. The app switches language by itself without touching the phone's language. */
val LocalAr = staticCompositionLocalOf { true }

@Composable
@ReadOnlyComposable
fun t(ar: String, en: String): String = if (LocalAr.current) ar else en
