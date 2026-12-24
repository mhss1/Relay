package dev.shaaban.relay.ui.scan

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import com.journeyapps.barcodescanner.camera.CenterCropStrategy
import dev.shaaban.relay.R
import dev.shaaban.relay.ui.theme.RelayTheme

private const val EXTRA_CONTENTS = "contents"
private const val FRAME_FRACTION = 0.7f
private val FrameCorner = 28.dp
private val FrameStroke = 3.dp
private val Scrim = Color.Black.copy(alpha = 0.55f)

class ScanQrCode : ActivityResultContract<Unit, String?>() {
    override fun createIntent(context: Context, input: Unit) = Intent(context, ScanActivity::class.java)

    override fun parseResult(resultCode: Int, intent: Intent?): String? =
        intent?.takeIf { resultCode == Activity.RESULT_OK }?.getStringExtra(EXTRA_CONTENTS)
}

class ScanActivity : ComponentActivity() {
    private lateinit var camera: BarcodeView
    private var cameraFailed by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val transparentBars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(transparentBars, transparentBars)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        camera = createCamera()
        setContent { RelayTheme { ScanScreen() } }
    }

    override fun onResume() {
        super.onResume()
        cameraFailed = false
        camera.resume()
    }

    override fun onPause() {
        camera.pause()
        super.onPause()
    }

    private fun createCamera() = BarcodeView(this).apply {
        decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
        previewScalingStrategy = CenterCropStrategy()
        addStateListener(object : CameraPreview.StateListener {
            override fun previewSized() = Unit
            override fun previewStarted() = Unit
            override fun previewStopped() = Unit
            override fun cameraClosed() = Unit
            override fun cameraError(error: Exception) {
                cameraFailed = true
            }
        })
        decodeSingle { result -> finishWith(result.text) }
    }

    private fun finishWith(contents: String) {
        window.decorView.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        setResult(RESULT_OK, Intent().putExtra(EXTRA_CONTENTS, contents))
        finish()
    }

    @Composable
    private fun ScanScreen() {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(factory = { camera }, modifier = Modifier.fillMaxSize())
            ScanFrame()

            CompositionLocalProvider(LocalContentColor provides Color.White) {
                Row(Modifier.fillMaxWidth().systemBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = ::finish) {
                        Icon(painterResource(R.drawable.ic_chevron), "Back", Modifier.rotate(180f))
                    }
                    Text("Scan QR code", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                }

                Text(
                    text = if (cameraFailed) "The camera isn't available. Go back and paste the code instead." else "On your Mac: Relay → Pair Phone",
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .systemBarsPadding()
                        .padding(horizontal = 32.dp, vertical = 72.dp),
                )
            }
        }
    }
}

@Composable
private fun ScanFrame() {
    Canvas(Modifier.fillMaxSize()) {
        val side = size.minDimension * FRAME_FRACTION
        val corner = CornerRadius(FrameCorner.toPx())
        val frame = Rect(size.center, side / 2)
        val outside = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(0f, 0f, size.width, size.height))
            addRoundRect(RoundRect(frame, corner))
        }

        drawPath(outside, Scrim)
        drawRoundRect(Color.White, frame.topLeft, frame.size, corner, Stroke(FrameStroke.toPx()))
    }
}
