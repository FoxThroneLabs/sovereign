package com.sovereign.app

import androidx.compose.ui.res.stringResource
import android.Manifest
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import java.io.InputStream
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

// ============================================================================
// VaultQrScanner — camera scanner for 2FA QR codes (founder-approved
// 2026-10-27: QR is the simple enrollment path; manual setup-key entry is
// the advanced path). Decodes on-device with ZXing: no Google ML Kit, no
// Play-services model, no network. The scanned text is handed to the
// caller, which parses it with OtpAuthParser; anything that is not an
// otpauth URI is rejected there and nothing is stored.
// ============================================================================

private fun rotatePlane(src: ByteArray, width: Int, height: Int, degrees: Int): Triple<ByteArray, Int, Int> {
    return when (((degrees % 360) + 360) % 360) {
        90 -> {
            val out = ByteArray(src.size)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    out[x * height + (height - 1 - y)] = src[y * width + x]
                }
            }
            Triple(out, height, width)
        }
        180 -> {
            val out = ByteArray(src.size)
            for (i in src.indices) out[i] = src[src.size - 1 - i]
            Triple(out, width, height)
        }
        270 -> {
            val out = ByteArray(src.size)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    out[(width - 1 - x) * height + y] = src[y * width + x]
                }
            }
            Triple(out, height, width)
        }
        else -> Triple(src, width, height)
    }
}

private fun decodeQrText(image: ImageProxy): String? {
    val plane = image.planes[0]
    val buffer = plane.buffer
    val raw = ByteArray(buffer.remaining())
    buffer.get(raw)

    val width = image.width
    val height = image.height
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    val tight: ByteArray = if (pixelStride == 1 && rowStride == width) {
        raw
    } else {
        val out = ByteArray(width * height)
        for (row in 0 until height) {
            for (col in 0 until width) {
                out[row * width + col] = raw[row * rowStride + col * pixelStride]
            }
        }
        out
    }

    val (data, w, h) = rotatePlane(tight, width, height, image.imageInfo.rotationDegrees)
    val source = PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false)
    val bitmap = BinaryBitmap(HybridBinarizer(source))
    val reader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true
            )
        )
    }
    return try {
        reader.decodeWithState(bitmap).text
    } catch (e: Exception) {
        null
    } finally {
        reader.reset()
    }
}

@Composable
fun VaultQrScannerScreen(
    accent: Color = currentTheme().accent,
    onBack: () -> Unit,
    onScanned: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var requestedOnce by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { result -> granted = result }
    LaunchedEffect(Unit) {
        if (!granted && !requestedOnce) {
            requestedOnce = true
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val found = remember { AtomicBoolean(false) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            try { cameraProvider?.unbindAll() } catch (e: Exception) { }
            analysisExecutor.shutdown()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(16.dp)
    ) {
        Text(
            stringResource(R.string.back),
            color = currentTheme().accent,
            fontSize = 14.sp,
            modifier = Modifier.clickable { onBack() }
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            stringResource(R.string.scan_qr_code),
            color = currentTheme().headingText,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            stringResource(R.string.point_the_camera_at_the_qr_code_the_account_show),
            color = currentTheme().mutedText,
            fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(16.dp))

        if (granted) {
            AndroidView(
                factory = { ctx ->
                    val previewView = PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                    }
                    val providerFuture = ProcessCameraProvider.getInstance(ctx)
                    providerFuture.addListener({
                        try {
                            val provider = providerFuture.get()
                            cameraProvider = provider
                            val preview = Preview.Builder().build().also {
                                it.setSurfaceProvider(previewView.surfaceProvider)
                            }
                            val analysis = ImageAnalysis.Builder()
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()
                            analysis.setAnalyzer(analysisExecutor) { image ->
                                try {
                                    if (!found.get()) {
                                        val text = decodeQrText(image)
                                        if (text != null && found.compareAndSet(false, true)) {
                                            try { provider.unbindAll() } catch (e: Exception) { }
                                            ContextCompat.getMainExecutor(ctx).execute {
                                                onScanned(text)
                                            }
                                        }
                                    }
                                } catch (e: Exception) {
                                    // A bad frame is not an error worth surfacing; keep scanning.
                                } finally {
                                    image.close()
                                }
                            }
                            provider.unbindAll()
                            provider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                analysis
                            )
                        } catch (e: Exception) {
                            // Camera unavailable; the screen stays up with Back available.
                        }
                    }, ContextCompat.getMainExecutor(ctx))
                    previewView
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(currentTheme().cardFill, RoundedCornerShape(12.dp))
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                stringResource(R.string.hold_the_code_inside_the_frame_it_is_read_automa),
                color = currentTheme().mutedText,
                fontSize = 12.sp
            )
        } else {
            Text(
                stringResource(R.string.sovereign_needs_camera_permission_to_scan_a_qr_c),
                color = currentTheme().bodyText,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = currentTheme().accent,
                    contentColor = currentTheme().buttonText
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(stringResource(R.string.allow_camera), fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
        }
    }
}

// ============================================================================
// Photo import — decode a QR code from an existing image (a screenshot or
// a photo of a code). This is the only door that works when the QR itself
// is displayed on this phone's screen. Tries the image as-is, then
// inverted (dark-mode screenshots often carry white-on-black codes).
// Returns the QR text, or null when the image holds no readable QR code.
// ============================================================================

fun decodeQrFromBitmap(bitmap: Bitmap): String? {
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return null
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    val source = RGBLuminanceSource(width, height, pixels)
    val reader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true
            )
        )
    }
    try {
        return reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
    } catch (e: Exception) {
        // fall through to the inverted attempt
    }
    return try {
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source.invert()))).text
    } catch (e: Exception) {
        null
    } finally {
        reader.reset()
    }
}

fun decodeQrFromStream(input: InputStream): String? {
    val bitmap = BitmapFactory.decodeStream(input) ?: return null
    val maxDim = maxOf(bitmap.width, bitmap.height)
    val scaled = if (maxDim > 2048) {
        val ratio = 2048f / maxDim
        Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    } else {
        bitmap
    }
    return decodeQrFromBitmap(scaled)
}
