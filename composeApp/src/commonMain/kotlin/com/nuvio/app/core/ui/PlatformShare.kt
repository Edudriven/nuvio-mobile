package com.nuvio.app.core.ui

import androidx.compose.runtime.Composable

@Composable
internal expect fun rememberPlatformTextSharer(): (text: String, title: String?) -> Unit
