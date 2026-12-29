package com.loomix.yejian

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.loomix.yejian.ui.App

fun main(args: Array<String>) = application {
    val state = rememberWindowState(width = 1280.dp, height = 840.dp)
    Window(
        onCloseRequest = ::exitApplication,
        title = "页见 PageLens",
        state = state,
    ) {
        App(initialPath = args.firstOrNull())
    }
}
