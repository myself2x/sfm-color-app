package kr.sfm.color.ui

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kr.sfm.color.camera.CameraController
import kr.sfm.color.camera.Roi

/** Live camera view, shown upright in portrait with the sensor's full field of view. */
@Composable
fun CameraPreview(
    camera: CameraController,
    modifier: Modifier = Modifier,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val size = camera.info.previewSize
    val ratio = size.height.toFloat() / size.width.toFloat() // portrait width / height
    Box(modifier.fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(14.dp))) {
        AndroidView(
            factory = { ctx ->
                // TextureView: in a portrait app the camera frame is drawn upright and fills the view
                // exactly when the view has the frame's (rotated) aspect ratio, so screen = sensor area.
                TextureView(ctx).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        private var surface: Surface? = null
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                            st.setDefaultBufferSize(size.width, size.height)
                            val sf = Surface(st)
                            surface = sf
                            camera.attachPreview(sf)
                        }

                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                            st.setDefaultBufferSize(size.width, size.height)
                        }

                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            camera.detachPreview()
                            surface?.release()
                            surface = null
                            return true
                        }

                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        overlay()
    }
}

/** Corner-bracket boxes for measurement areas, with tap / double-tap / pinch editing of the first one. */
@Composable
fun RoiOverlay(
    rois: List<Roi>,
    editable: Boolean,
    onChange: (Roi) -> Unit = {},
    color: Color = C.roi,
) {
    val current = rememberUpdatedState(rois)
    var mod = Modifier.fillMaxSize()
    if (editable) {
        mod = mod
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { p ->
                        val r = current.value.first()
                        onChange(r.copy(u = (p.x / size.width).toDouble(), v = (p.y / size.height).toDouble()))
                    },
                    onDoubleTap = {
                        val r = current.value.first()
                        onChange(r.copy(u = 0.5, v = 0.5))
                    },
                )
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, _, zoom, _ ->
                    if (zoom != 1f) {
                        val r = current.value.first()
                        onChange(r.copy(size = r.size * zoom))
                    }
                }
            }
    }
    Canvas(mod) {
        rois.forEach { drawBrackets(it, color) }
    }
}

fun DrawScope.drawBrackets(r: Roi, color: Color, label: String? = null) {
    val side = (r.size * size.width).toFloat()
    val cx = (r.u * size.width).toFloat()
    val cy = (r.v * size.height).toFloat()
    val left = cx - side / 2; val top = cy - side / 2
    val arm = side * 0.22f
    val w = 3.dp.toPx()
    fun l(a: Offset, b: Offset) = drawLine(color, a, b, strokeWidth = w, cap = StrokeCap.Round)
    l(Offset(left, top), Offset(left + arm, top)); l(Offset(left, top), Offset(left, top + arm))
    l(Offset(left + side, top), Offset(left + side - arm, top)); l(Offset(left + side, top), Offset(left + side, top + arm))
    l(Offset(left, top + side), Offset(left + arm, top + side)); l(Offset(left, top + side), Offset(left, top + side - arm))
    l(Offset(left + side, top + side), Offset(left + side - arm, top + side)); l(Offset(left + side, top + side), Offset(left + side, top + side - arm))
    drawLine(color.copy(alpha = 0.8f), Offset(cx - 7f, cy), Offset(cx + 7f, cy), strokeWidth = 2f)
    drawLine(color.copy(alpha = 0.8f), Offset(cx, cy - 7f), Offset(cx, cy + 7f), strokeWidth = 2f)
}

