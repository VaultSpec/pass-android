package com.vaultspec.pass.ui

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.vaultspec.pass.data.OneTimeCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Ways to get a one-time code setup: the camera, a screenshot, or the clipboard. Owned by the screen, not the sheet. */
class CodeScanner(val camera: () -> Unit, val image: () -> Unit, val paste: () -> Unit)

/**
 * [onResult] gets a usable setup; [onError] gets what to tell the user. Also shows the camera viewfinder while it's
 * open, so call it where a full-screen dialog can appear.
 */
@Composable
fun rememberCodeScanner(onResult: (String) -> Unit, onError: (String) -> Unit): CodeScanner {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val result by rememberUpdatedState(onResult)
    val error by rememberUpdatedState(onError)
    var cameraOpen by remember { mutableStateOf(false) }
    fun accept(text: String?) {
        val value = text?.trim().orEmpty()
        val problem = if (value.isEmpty()) "No QR code found." else OneTimeCode.problem(value)
        if (problem != null) error(problem) else result(value)
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.Default) { runCatching { decodeImage(context, uri) }.getOrNull() }
            if (text == null) error("No QR code found in that image.") else accept(text)
        }
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) cameraOpen = true
        else error("VaultSpec Pass needs the camera to scan QR codes. Allow it in Settings, or choose a screenshot instead.")
    }
    val scanner = remember {
        CodeScanner(
            camera = {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) cameraOpen = true
                else askCamera.launch(Manifest.permission.CAMERA)
            },
            image = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            paste = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                accept(clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString())
            },
        )
    }
    if (cameraOpen) {
        CameraScanDialog(
            onFound = { cameraOpen = false; accept(it) },
            onImage = { cameraOpen = false; scanner.image() },
            onClose = { cameraOpen = false },
        )
    }
    return scanner
}

@Composable
fun ScanCodeSheet(scanner: CodeScanner, onDismiss: () -> Unit) {
    PassSheet(onDismiss, "Add a One-Time Code", "Scan the QR code a site shows when you turn on two-factor sign-in.") {
        SheetRow("Scan with Camera", "Point the camera at the QR code", { onDismiss(); scanner.camera() }) { IconDisc(Icons.Rounded.PhotoCamera) }
        SheetRow("Choose Image", "A screenshot of the QR code", { onDismiss(); scanner.image() }) { IconDisc(Icons.Rounded.Image) }
        SheetRow("Paste", "An otpauth:// link or setup key you copied", { onDismiss(); scanner.paste() }) { IconDisc(Icons.Rounded.ContentPaste) }
    }
}

/** The camera, full screen, with a frame to aim at. Frames are read on the device as they arrive and never kept. */
@Composable
private fun CameraScanDialog(onFound: (String) -> Unit, onImage: () -> Unit, onClose: () -> Unit) {
    val found by rememberUpdatedState(onFound)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val context = LocalContext.current
        val lifecycle = LocalLifecycleOwner.current
        val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
        var failed by remember { mutableStateOf<String?>(null) }

        DisposableEffect(Unit) {
            val executor = Executors.newSingleThreadExecutor()
            val done = AtomicBoolean(false)
            val reader = MultiFormatReader().apply {
                setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
            }
            val future = ProcessCameraProvider.getInstance(context)
            var provider: ProcessCameraProvider? = null
            future.addListener({
                runCatching {
                    val cameras = future.get().also { provider = it }
                    val resolution = ResolutionSelector.Builder().setResolutionStrategy(
                        ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
                    val preview = Preview.Builder().setResolutionSelector(resolution).build()
                        .also { it.surfaceProvider = previewView.surfaceProvider }
                    val analysis = ImageAnalysis.Builder().setResolutionSelector(resolution)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                    analysis.setAnalyzer(executor) { image ->
                        val text = if (done.get()) null else image.use { decodeFrame(reader, it) }
                        if (text != null && done.compareAndSet(false, true)) {
                            ContextCompat.getMainExecutor(context).execute { found(text) }
                        }
                    }
                    cameras.unbindAll()
                    cameras.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }.onFailure { failed = "The camera couldn't start. Choose a screenshot instead." }
            }, ContextCompat.getMainExecutor(context))
            onDispose {
                done.set(true)
                provider?.unbindAll()
                executor.shutdown()
            }
        }

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView({ previewView }, Modifier.fillMaxSize())
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(Space.lg), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Scan QR Code", style = MaterialTheme.typography.titleLarge, color = Color.White, modifier = Modifier.weight(1f))
                    RoundAction(Icons.Rounded.Close, "Close", onClose, tint = Color.White, bordered = true)
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(260.dp).border(3.dp, Color.White.copy(alpha = 0.9f), RoundedCornerShape(28.dp)))
                }
                Text(failed ?: "Point the camera at the QR code from the site's two-factor setup.",
                     style = MaterialTheme.typography.bodyMedium, color = Color.White, textAlign = TextAlign.Center,
                     modifier = Modifier.padding(bottom = Space.md))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    SecondaryButton("Choose Image", onImage, icon = Icons.Rounded.Image)
                }
            }
        }
    }
}

/** The camera's brightness plane is all ZXing needs. A QR code reads at any rotation, so frames aren't turned. */
private fun decodeFrame(reader: MultiFormatReader, image: ImageProxy): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val width = image.width
    val height = image.height
    val buffer = plane.buffer.duplicate().apply { rewind() }
    val rowStride = plane.rowStride
    val data = ByteArray(width * height)
    if (rowStride == width) buffer.get(data, 0, minOf(data.size, buffer.remaining()))
    else for (row in 0 until height) {
        buffer.position(row * rowStride)
        buffer.get(data, row * width, minOf(width, buffer.remaining()))
    }
    val source = PlanarYUVLuminanceSource(data, width, height, 0, 0, width, height, false)
    return decode(reader, source)
}

private fun decode(reader: MultiFormatReader, source: LuminanceSource): String? =
    runCatching { reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text }.getOrNull()
        ?: runCatching { reader.decodeWithState(BinaryBitmap(GlobalHistogramBinarizer(source))).text }.getOrNull()
        .also { reader.reset() }

/** The text of the first QR code in an image, scaled down so big screenshots decode quickly. */
private fun decodeImage(context: Context, uri: Uri): String? {
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val longest = maxOf(info.size.width, info.size.height)
        if (longest > 1600) {
            val scale = 1600f / longest
            decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
        }
    }.copy(Bitmap.Config.ARGB_8888, false)
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val reader = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true))
    }
    return decode(reader, RGBLuminanceSource(bitmap.width, bitmap.height, pixels))
}
