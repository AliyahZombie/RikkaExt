package me.rerere.ui.components

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.drawToBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

private val MAX_HEIGHT = 10000.dp
private val MAX_WIDTH = 10000.dp

val LocalExportContext = staticCompositionLocalOf { false }

/**
 * Draws an arbitrary composable into a bitmap
 * mainScope has to be Dispatcher.Main because it has to perform
 * layout and measurement calculations on the UI thread.
 */
class BitmapComposer(private val mainScope: CoroutineScope) {
    /**
     * Renders an arbitrary Composable View into a Bitmap.
     *
     * @param activity The host activity that is needed to attach the composable content to the view hierarchy.
     * @param width Optional width of the bitmap in device-independent pixels. Try to provide
     * a width or height value for better results.
     * @param height Optional height of the bitmap in device-independent pixels. Try to provide
     * a width or height value for better results.
     * @param screenDensity target density used to measure, lay out, and render the bitmap content.
     * @param content An arbitrary composable content to render.
     * @return A Bitmap representing the rendered Composable content.
     */
    suspend fun composableToBitmap(
        activity: Activity,
        width: Dp? = null,
        height: Dp? = null,
        screenDensity: Density,
        content: @Composable () -> Unit
    ): Bitmap = suspendCancellableCoroutine { continuation ->
        mainScope.launch {
            if (!continuation.isActive) return@launch

            // Step 1: Interpret the pixels while taking into account the target density
            val contentWidthInPixels = (screenDensity.density * (width ?: MAX_WIDTH).value).roundToInt()
            val contentHeightInPixels = (screenDensity.density * (height ?: MAX_HEIGHT).value).roundToInt()

            // 低 DPI 设备（如方形手表）上按目标密度提供 LocalResources，让位图资源也加载高分桶；
            // 保持 LocalContext 为 Activity，避免内部组件依赖 ActivityResultRegistryOwner 等宿主能力时崩溃。
            val targetDensityDpi = (screenDensity.density * DisplayMetrics.DENSITY_DEFAULT)
                .roundToInt()
                .coerceAtLeast(DisplayMetrics.DENSITY_LOW)
            val currentConfig = activity.resources.configuration
            val exportResources = if (
                targetDensityDpi != currentConfig.densityDpi ||
                screenDensity.fontScale != currentConfig.fontScale
            ) {
                val exportConfig = Configuration(currentConfig).apply {
                    densityDpi = targetDensityDpi
                    fontScale = screenDensity.fontScale
                }
                activity.createConfigurationContext(exportConfig).resources
            } else {
                activity.resources
            }

            // Step 2: Create a container to hold the ComposeView temporarily
            val composeViewContainer = FrameLayout(activity).apply {
                layoutParams = ViewGroup.LayoutParams(contentWidthInPixels, contentHeightInPixels)
                visibility = View.INVISIBLE // Keep it invisible
            }

            // Step 3: Create and configure the ComposeView using the activity
            val composeView = ComposeView(activity).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setContent {
                    CompositionLocalProvider(
                        LocalExportContext provides true,
                        LocalDensity provides screenDensity,
                        LocalResources provides exportResources,
                    ) {
                        content()
                    }
                }
            }

            // add the composable view to the container
            composeViewContainer.addView(composeView)

            // Step 4: Attach container to the root decor view
            val decorView = activity.window.decorView as ViewGroup
            decorView.addView(composeViewContainer) // since the container is invisible, we are OK.

            // Step 5: Create measure specifications for the ComposeView
            // If height or width is not provided, use AT_MOST to let the content decide the height
            val widthMeasureSpecs = if (width == null) {
                View.MeasureSpec.AT_MOST // or View.MeasureSpec.UNSPECIFIED
                // UNSPECIFIED width may not work with horizontally scrollable content - use caution.
            } else {
                View.MeasureSpec.EXACTLY
            }

            val heightMeasureSpecs = if (height == null) {
                View.MeasureSpec.AT_MOST // or View.MeasureSpec.UNSPECIFIED
                // UNSPECIFIED height may not work with vertically scrollable content - use caution.
            } else {
                View.MeasureSpec.EXACTLY
            }

            // Step 5: Wait for the ComposeView to be drawn and capture the bitmap
            val handler = Handler(Looper.getMainLooper())
            var captureRunnable: Runnable? = null
            val initialLayoutRunnable = Runnable {
                if (!continuation.isActive) return@Runnable
                // ask for the container view to measure itself
                composeViewContainer.measure(
                    View.MeasureSpec.makeMeasureSpec(
                        contentWidthInPixels,
                        widthMeasureSpecs
                    ),
                    View.MeasureSpec.makeMeasureSpec(
                        contentHeightInPixels,
                        heightMeasureSpecs
                    )
                )

                // now request a layout at origin
                composeViewContainer.layout(0, 0, contentWidthInPixels, contentHeightInPixels)

                // Wait for async components to complete rendering before capturing bitmap
                val capture = Runnable {
                    if (!continuation.isActive) return@Runnable
                    try {
                        // Re-measure after async components have loaded to get proper height
                        composeViewContainer.measure(
                            View.MeasureSpec.makeMeasureSpec(
                                contentWidthInPixels,
                                widthMeasureSpecs
                            ),
                            View.MeasureSpec.makeMeasureSpec(
                                contentHeightInPixels,
                                heightMeasureSpecs
                            )
                        )

                        // Re-layout with the actual measured dimensions
                        val actualWidth = composeViewContainer.measuredWidth
                        val actualHeight = composeViewContainer.measuredHeight
                        composeViewContainer.layout(0, 0, actualWidth, actualHeight)

                        val bitmap = composeView.drawToBitmap() // layout finished, draw to bitmap
                        if (continuation.isActive) {
                            continuation.resume(bitmap) // notify the caller with the bitmap
                        } else {
                            bitmap.recycle()
                        }
                    } catch (t: Throwable) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(t)
                        }
                    } finally {
                        // Step 6: Clean up - remove the container
                        decorView.removeView(composeViewContainer)
                    }
                }
                captureRunnable = capture
                handler.postDelayed(capture, 100) // delay to allow ComposeView to finish rendering
            }

            continuation.invokeOnCancellation {
                handler.removeCallbacks(initialLayoutRunnable)
                captureRunnable?.let(handler::removeCallbacks)
                handler.post { decorView.removeView(composeViewContainer) }
            }
            handler.post(initialLayoutRunnable)
        }
    }
}
