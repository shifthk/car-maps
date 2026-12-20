package dev.claudedrive

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Scans a QR code with one of the car's cameras and hands back its text in [EXTRA_TEXT]. Uses
 * Camera2 straight, so any camera the car lets apps open will do: the driver switches between them.
 * Only codes that look like a WireGuard config are accepted.
 */
class QrScanActivity : AppCompatActivity() {

    private lateinit var texture: TextureView
    private lateinit var message: TextView
    private lateinit var switchButton: Button
    private lateinit var cameras: CameraManager
    private var ids: List<String> = emptyList()
    private var index = 0

    private var thread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewSize: Size? = null
    private var opening = false

    private val decoder = Executors.newSingleThreadExecutor()
    private val decoding = AtomicBoolean(false)
    private var done = false
    /** Until when a "not a WireGuard code" note stays up instead of the instructions. */
    private var noteUntil = 0L

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openCamera() else show("Car Maps wasn't allowed to use the camera. Allow it in the car's app settings, or paste the config instead.")
    }

    private val scanTick = object : Runnable {
        override fun run() {
            grabFrame()
            texture.postDelayed(this, SCAN_EVERY_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameras = getSystemService(CameraManager::class.java)
        buildViews()
        ids = runCatching { cameras.cameraIdList.toList() }.getOrDefault(emptyList())
        val remembered = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_CAMERA, null)
        index = ids.indexOf(remembered).coerceAtLeast(0)
        switchButton.isEnabled = ids.size > 1
        if (ids.isEmpty()) {
            show("This car doesn't offer any camera to apps. Paste the config or open a .conf file instead.")
        }
    }

    private fun buildViews() {
        val dp = resources.displayMetrics.density
        texture = TextureView(this)
        message = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 18f
            gravity = Gravity.CENTER
            setBackgroundColor(0xB0000000.toInt())
            setPadding((20 * dp).toInt(), (14 * dp).toInt(), (20 * dp).toInt(), (14 * dp).toInt())
        }
        switchButton = Button(this).apply {
            text = "Switch camera"
            textSize = 18f
            setOnClickListener { nextCamera() }
        }
        val cancel = Button(this).apply {
            text = "Cancel"
            textSize = 18f
            setOnClickListener { finish() }
        }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, (16 * dp).toInt())
            val lp = LinearLayout.LayoutParams((220 * dp).toInt(), (64 * dp).toInt()).apply {
                setMargins((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
            }
            addView(switchButton, lp)
            addView(cancel, LinearLayout.LayoutParams(lp))
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(texture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(message, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
            addView(buttons, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        }
        setContentView(root)
        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) = openCamera()
            override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) = fitPreview()
            override fun onSurfaceTextureDestroyed(s: SurfaceTexture) = true
            override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
        }
    }

    override fun onResume() {
        super.onResume()
        thread = HandlerThread("QrCamera").also { it.start() }
        cameraHandler = Handler(thread!!.looper)
        if (texture.isAvailable) openCamera()
        texture.postDelayed(scanTick, SCAN_EVERY_MS)
    }

    override fun onPause() {
        texture.removeCallbacks(scanTick)
        closeCamera()
        thread?.quitSafely()
        thread = null
        cameraHandler = null
        super.onPause()
    }

    override fun onDestroy() {
        decoder.shutdownNow()
        super.onDestroy()
    }

    // ---- camera

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        if (ids.isEmpty() || device != null || opening || !texture.isAvailable || cameraHandler == null) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            askCamera.launch(Manifest.permission.CAMERA)
            return
        }
        val id = ids[index]
        show("Opening ${label(id)}…")
        opening = true
        try {
            val chars = cameras.getCameraCharacteristics(id)
            val sizes = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(SurfaceTexture::class.java)
            if (sizes.isNullOrEmpty()) {
                opening = false
                return failed(id, "it can't show a picture to apps")
            }
            previewSize = choose(sizes)
            cameras.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    runOnUiThread {
                        opening = false
                        if (isFinishing || cameraHandler == null) return@runOnUiThread camera.close()
                        device = camera
                        startPreview(camera, chars)
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    runOnUiThread {
                        opening = false
                        if (device == camera) device = null
                        failed(id, "the car took it back")
                    }
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    runOnUiThread {
                        opening = false
                        if (device == camera) device = null
                        failed(id, when (error) {
                            ERROR_CAMERA_IN_USE, ERROR_MAX_CAMERAS_IN_USE -> "something else in the car is using it"
                            ERROR_CAMERA_DISABLED -> "the car doesn't let apps use it"
                            else -> "it stopped working (error $error)"
                        })
                    }
                }
            }, cameraHandler)
        } catch (e: CameraAccessException) {
            opening = false
            failed(id, "the car doesn't let apps use it")
        } catch (e: SecurityException) {
            opening = false
            failed(id, "the car doesn't let apps use it")
        } catch (e: RuntimeException) {
            opening = false
            Log.w(TAG, "Couldn't open camera $id", e)
            failed(id, e.message ?: "it didn't open")
        }
    }

    private fun startPreview(camera: CameraDevice, chars: CameraCharacteristics) {
        val size = previewSize ?: return
        val st = texture.surfaceTexture ?: return
        st.setDefaultBufferSize(size.width, size.height)
        fitPreview()
        val surface = Surface(st)
        try {
            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                val af = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
                if (CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE in af) {
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                }
            }.build()
            @Suppress("DEPRECATION")
            camera.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    runOnUiThread {
                        if (device != camera) return@runOnUiThread s.close()
                        session = s
                        try {
                            s.setRepeatingRequest(request, null, cameraHandler)
                            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_CAMERA, camera.id).apply()
                            showInstructions()
                        } catch (e: Exception) {
                            failed(camera.id, "it wouldn't start")
                        }
                    }
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    runOnUiThread { failed(camera.id, "it wouldn't start") }
                }
            }, cameraHandler)
        } catch (e: Exception) {
            Log.w(TAG, "Preview failed on ${camera.id}", e)
            failed(camera.id, "it wouldn't start")
        }
    }

    private fun closeCamera() {
        runCatching { session?.close() }
        runCatching { device?.close() }
        session = null
        device = null
    }

    private fun nextCamera() {
        if (ids.size < 2) return
        closeCamera()
        index = (index + 1) % ids.size
        openCamera()
    }

    private fun failed(id: String, why: String) {
        closeCamera()
        show("Couldn't use ${label(id)}: $why." + if (ids.size > 1) " Try another with Switch camera." else "")
    }

    /** The largest preview up to about 1080p: enough for a QR code, light enough to grab often. */
    private fun choose(sizes: Array<Size>): Size =
        sizes.filter { it.width * it.height <= 1920 * 1080 }.maxByOrNull { it.width * it.height }
            ?: sizes.minBy { it.width * it.height }

    /** Turns the picture upright for this screen and fits it in the view without stretching it. */
    private fun fitPreview() {
        val size = previewSize ?: return
        val id = ids.getOrNull(index) ?: return
        val vw = texture.width.toFloat()
        val vh = texture.height.toFloat()
        if (vw == 0f || vh == 0f) return
        val chars = runCatching { cameras.getCameraCharacteristics(id) }.getOrNull() ?: return
        val sensor = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        @Suppress("DEPRECATION")
        val screen = when (windowManager.defaultDisplay.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        // Android already turns the picture upright for the screen's natural way up (sensor
        // orientation); what's left is the screen's own turn, and the stretch to the view's shape.
        val (natW, natH) = if (sensor % 180 == 0) size.width.toFloat() to size.height.toFloat()
        else size.height.toFloat() to size.width.toFloat()
        val (shownW, shownH) = if (screen % 180 == 0) natW to natH else natH to natW
        val m = Matrix()
        val view = RectF(0f, 0f, vw, vh)
        val cx = view.centerX()
        val cy = view.centerY()
        val natural = RectF(0f, 0f, natW, natH)
        natural.offset(cx - natural.centerX(), cy - natural.centerY())
        m.setRectToRect(view, natural, Matrix.ScaleToFit.FILL)
        m.postRotate(-screen.toFloat(), cx, cy)
        val scale = minOf(vw / shownW, vh / shownH)
        m.postScale(scale, scale, cx, cy)
        texture.setTransform(m)
    }

    // ---- scanning

    private fun grabFrame() {
        if (done || session == null || decoding.get() || !texture.isAvailable) return
        val frame = runCatching { texture.bitmap }.getOrNull() ?: return
        decoding.set(true)
        decoder.execute {
            val text = runCatching { QrDecoder.decode(frame) }.getOrNull()
            frame.recycle()
            runOnUiThread {
                decoding.set(false)
                if (text != null) found(text)
            }
        }
    }

    private fun found(text: String) {
        if (done) return
        if (!looksLikeWireGuard(text)) {
            noteUntil = System.currentTimeMillis() + 3000
            message.text = "That QR code isn't a WireGuard tunnel config. Show the one your WireGuard server made for this car."
            message.postDelayed({ if (!done && session != null && System.currentTimeMillis() >= noteUntil) showInstructions() }, 3100)
            return
        }
        done = true
        setResult(RESULT_OK, Intent().putExtra(EXTRA_TEXT, text))
        finish()
    }

    // ---- words

    private fun showInstructions() {
        if (System.currentTimeMillis() < noteUntil) return
        message.text = "Hold the WireGuard QR code up to ${label(ids[index])}." +
            if (ids.size > 1) " Wrong camera? Tap Switch camera." else ""
    }

    private fun show(text: String) {
        message.text = text
    }

    private fun label(id: String): String {
        val facing = runCatching { cameras.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) }.getOrNull()
        val kind = when (facing) {
            CameraCharacteristics.LENS_FACING_FRONT -> "front-facing"
            CameraCharacteristics.LENS_FACING_BACK -> "rear-facing"
            CameraCharacteristics.LENS_FACING_EXTERNAL -> "external"
            else -> null
        }
        val n = ids.indexOf(id) + 1
        return "camera $n of ${ids.size}" + (kind?.let { " ($it)" } ?: "")
    }

    companion object {
        const val EXTRA_TEXT = "text"
        private const val TAG = "QrScan"
        private const val PREFS = "qr_scan"
        private const val KEY_CAMERA = "camera"
        private const val SCAN_EVERY_MS = 350L

        fun intent(context: Context) = Intent(context, QrScanActivity::class.java)

        /** The official WireGuard apps' QR codes hold the whole wg-quick config as text. */
        fun looksLikeWireGuard(text: String): Boolean =
            text.contains("[Interface]", ignoreCase = true) && text.contains("PrivateKey", ignoreCase = true)
    }
}
