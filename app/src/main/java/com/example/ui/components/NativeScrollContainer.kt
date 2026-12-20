package com.example.ui.components

import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Wraps vertically scrollable Compose content inside a native Android [ScrollView] so that
 * platform ScrollCapture and OEM scrolling-screenshot engines (e.g. ColorOS) read exact
 * scroll bounds and offsets without duplicating or slicing Compose cards.
 */
@Composable
fun NativeScrollContainer(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val parentContext = rememberCompositionContext()
    val currentContent by rememberUpdatedState(content)

    AndroidView(
        modifier = modifier,
        factory = { context ->
            val innerComposeView = ComposeView(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    // Bind ScrollCapture / OEM long-screenshot strictly to the outer ScrollView
                    // rather than an inner ComposeView (e.g. horizontal chip strips).
                    scrollCaptureHint = View.SCROLL_CAPTURE_HINT_EXCLUDE
                }
                setViewCompositionStrategy(
                    ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool,
                )
                setParentCompositionContext(parentContext)
                setContent {
                    currentContent()
                }
            }

            ScrollView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                overScrollMode = View.OVER_SCROLL_NEVER
                isVerticalScrollBarEnabled = true
                isFillViewport = false
                clipToPadding = false
                descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    scrollCaptureHint = View.SCROLL_CAPTURE_HINT_INCLUDE
                }
                addView(innerComposeView)
            }
        },
        update = { scrollView ->
            val child = scrollView.getChildAt(0) as? ComposeView ?: return@AndroidView
            child.setParentCompositionContext(parentContext)
        },
        onRelease = { scrollView ->
            (scrollView.getChildAt(0) as? ComposeView)?.disposeComposition()
        },
    )
}
