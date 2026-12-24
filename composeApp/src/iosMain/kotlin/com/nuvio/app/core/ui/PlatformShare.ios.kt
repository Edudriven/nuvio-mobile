package com.nuvio.app.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene

@Composable
internal actual fun rememberPlatformTextSharer(): (text: String, title: String?) -> Unit {
    return remember {
        { text, _ ->
            val root = findTopViewController()
            if (root != null) {
                val controller = UIActivityViewController(
                    activityItems = listOf(text),
                    applicationActivities = null,
                )
                controller.popoverPresentationController?.sourceView = root.view
                root.presentViewController(
                    viewControllerToPresent = controller,
                    animated = true,
                    completion = null,
                )
            }
        }
    }
}

private fun findTopViewController(): UIViewController? {
    val scenes = UIApplication.sharedApplication.connectedScenes
    val window = scenes
        .filterIsInstance<UIWindowScene>()
        .flatMap { it.windows.filterIsInstance<UIWindow>() }
        .firstOrNull { it.isKeyWindow() }
        ?: UIApplication.sharedApplication.keyWindow
    var top = window?.rootViewController
    while (top?.presentedViewController != null) {
        top = top.presentedViewController
    }
    return top
}
