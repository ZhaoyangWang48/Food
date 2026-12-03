package com.yanxu.android.ui.records

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.res.ColorStateList
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.graphics.YuvImage
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.hardware.Camera
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.TextureView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.theme.useWarmSystemBars
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Private capture screen for devices and AVD images without an installed camera app. */
@Suppress("DEPRECATION")
class MealCaptureActivity : ComponentActivity(), TextureView.SurfaceTextureListener {
    private lateinit var frame: FrameLayout
    private lateinit var preview: TextureView
    private lateinit var status: TextView
    private lateinit var shutter: Button
    private lateinit var output: Uri
    private var camera: Camera? = null
    private var resumed = false
    private var saving = false
    private var capturing = false
    private var renderedFrame = false
    private var openingTimestamp = 0L
    private var observingRawFrames = false
    private var frontFacing = false
    private var previewRatio = 0f
    private var latestFrame: PreviewFrame? = null
    private var shutterBitmap: Bitmap? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val shotTimeout = Runnable { if (capturing && !savePreview()) captureFailed() }
    private val firstFrameTimeout = Runnable { checkPreviewStream() }
    private val emulatedCamera = Build.HARDWARE in setOf("ranchu", "goldfish")
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) openCamera() else status.text = "需要相机权限才能拍摄，也可以选择图片"
    }
    private val picker = registerForActivityResult(LocalImagePicker()) { uri ->
        if (uri != null) save { copySelectedImage(uri, output) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        useWarmSystemBars()
        val uri = intent.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT)
        if (uri?.authority != "$packageName.meal-captures") { finish(); return }
        output = uri
        frame = FrameLayout(this).apply { setBackgroundColor(FarmColors.Ink.toArgb()) }
        preview = TextureView(this).apply { surfaceTextureListener = this@MealCaptureActivity }
        frame.addView(preview, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitPreview() }
        status = TextView(this).apply {
            setTextColor(FarmColors.Quiet.toArgb())
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(4))
            text = "正在打开相机…"
        }
        shutter = cameraButton("拍摄", primary = true, onClick = ::capture).apply { isEnabled = false }
        val controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(16))
            addView(cameraButton("返回", onClick = ::finish))
            addView(shutter, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
            addView(
                cameraButton("选择图片") {
                    try { picker.launch(arrayOf("image/*")) }
                    catch (_: ActivityNotFoundException) { status.text = "这台设备暂时无法打开相册" }
                },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) },
            )
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(FarmColors.Paper.toArgb())
            addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(status)
            addView(controls)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        setContentView(root)
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            status.text = "需要相机权限才能拍摄，也可以选择图片"
            if (savedInstanceState == null) permission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()

    private fun cameraButton(label: String, primary: Boolean = false, onClick: () -> Unit) =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            minimumHeight = dp(48)
            minimumWidth = dp(52)
            setPadding(dp(10), 0, dp(10), 0)
            val enabled = android.R.attr.state_enabled
            val states = arrayOf(intArrayOf(-enabled), intArrayOf())
            val fill = if (primary) FarmColors.Olive.toArgb() else FarmColors.Surface.toArgb()
            val ink = if (primary) Color.WHITE else FarmColors.Ink.toArgb()
            setTextColor(ColorStateList(states, intArrayOf(FarmColors.Quiet.toArgb(), ink)))
            val shape = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                color = ColorStateList(states, intArrayOf(FarmColors.Shade.toArgb(), fill))
                if (!primary) setStroke(dp(1), FarmColors.Border.toArgb())
            }
            background = RippleDrawable(ColorStateList.valueOf(FarmColors.HoneyEdge.toArgb()), shape, null)
            setOnClickListener { onClick() }
        }

    override fun onResume() { super.onResume(); resumed = true; openCamera() }
    override fun onPause() { resumed = false; releaseCamera(); super.onPause() }
    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) = openCamera()
    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit
    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean { releaseCamera(); return true }
    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        if (camera == null || preview.surfaceTexture !== surface || surface.timestamp <= 0 || surface.timestamp == openingTimestamp) return
        renderedFrame = true
        enableShutter()
    }

    private fun enableShutter() {
        if (resumed && !saving && !capturing && !shutter.isEnabled) {
            mainHandler.removeCallbacks(firstFrameTimeout)
            shutter.isEnabled = true
            status.text = ""
        }
    }

    private fun openCamera() {
        if (!resumed || camera != null || saving || !::preview.isInitialized) return
        val surface = preview.surfaceTexture ?: return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        try {
            val info = Camera.CameraInfo()
            val ids = 0 until Camera.getNumberOfCameras()
            require(!ids.isEmpty())
            val id = ids.firstOrNull { Camera.getCameraInfo(it, info); info.facing == Camera.CameraInfo.CAMERA_FACING_BACK } ?: 0
            Camera.getCameraInfo(id, info)
            val device = Camera.open(id)
            camera = device
            val degrees = windowManager.defaultDisplay.rotation * 90
            val front = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT
            frontFacing = front
            val rotation = if (front) (info.orientation + degrees) % 360 else (info.orientation - degrees + 360) % 360
            device.setDisplayOrientation(if (front) (360 - rotation) % 360 else rotation)
            val configured = device.parameters.apply {
                val sizes = selectCameraSizes(
                    supportedPreviewSizes.orEmpty().map { it.width to it.height },
                    supportedPictureSizes.orEmpty().map { it.width to it.height },
                    frame.width, frame.height,
                )
                sizes?.let { (preview, still) ->
                    setPreviewSize(preview.first, preview.second)
                    setPictureSize(still.first, still.second)
                }
                setRotation(rotation)
                if (supportedPreviewFormats?.contains(ImageFormat.NV21) == true) previewFormat = ImageFormat.NV21
                if (supportedFocusModes?.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE) == true)
                    focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
            }
            try {
                device.parameters = configured
            } catch (_: RuntimeException) {
                // Some older drivers list streams that cannot be opened together.
                device.parameters = device.parameters.apply { setRotation(rotation) }
            }
            val parameters = device.parameters
            val size = parameters.previewSize
            previewRatio = if (rotation % 180 == 0) size.width.toFloat() / size.height else size.height.toFloat() / size.width
            fitPreview()
            surface.setDefaultBufferSize(size.width, size.height)
            openingTimestamp = surface.timestamp
            device.setPreviewTexture(surface)
            device.setErrorCallback { error, source ->
                if (camera === source) {
                    android.util.Log.w("MealCapture", "Camera reported error $error")
                    if (!capturing && observingRawFrames && !shutter.isEnabled && error != Camera.CAMERA_ERROR_SERVER_DIED) {
                        mainHandler.removeCallbacks(firstFrameTimeout)
                        checkPreviewStream()
                    } else if (!capturing || !savePreview()) {
                        releaseCamera()
                        status.text = "摄像头已断开，可以返回重拍或选择图片"
                    }
                }
            }
            status.text = "正在等待相机画面…"
            observingRawFrames = parameters.previewFormat == ImageFormat.NV21
            if (observingRawFrames) {
                try {
                    observePreviewFrames(device, size, rotation)
                    device.startPreview()
                } catch (failure: RuntimeException) {
                    android.util.Log.w("MealCapture", "Starting a single camera preview stream")
                    startTexturePreview(device)
                }
            } else device.startPreview()
            mainHandler.postDelayed(firstFrameTimeout, 4000)
        } catch (failure: Exception) {
            android.util.Log.w("MealCapture", "Could not start the camera preview")
            releaseCamera()
            status.text = "摄像头暂不可用，请检查相机权限，或从相册选择照片"
        }
    }

    private fun fitPreview() {
        if (previewRatio <= 0 || frame.width <= 0 || frame.height <= 0) return
        val width = minOf(frame.width, (frame.height * previewRatio).toInt()).coerceAtLeast(1)
        val height = (width / previewRatio).toInt().coerceAtLeast(1)
        if (preview.layoutParams.width != width || preview.layoutParams.height != height) {
            preview.layoutParams = FrameLayout.LayoutParams(width, height, Gravity.CENTER)
        }
    }

    private fun startTexturePreview(device: Camera) {
        observingRawFrames = false
        latestFrame = null
        device.setPreviewCallbackWithBuffer(null)
        device.startPreview()
    }

    private fun checkPreviewStream() {
        val device = camera ?: return
        if (capturing || saving || shutter.isEnabled) return
        if (observingRawFrames) {
            try {
                device.stopPreview()
                startTexturePreview(device)
                mainHandler.postDelayed(firstFrameTimeout, 4000)
                return
            } catch (failure: RuntimeException) {
                android.util.Log.w("MealCapture", "Could not restart the camera preview")
                releaseCamera()
            }
        }
        status.text = "相机尚未传来画面，可以返回重拍或选择图片"
    }

    private data class PreviewFrame(val bytes: ByteArray, val width: Int, val height: Int, val rotation: Int)

    private fun observePreviewFrames(device: Camera, size: Camera.Size, rotation: Int) {
        val byteCount = size.width * size.height * 3 / 2
        device.setPreviewCallbackWithBuffer { bytes, source ->
            if (source !== camera || !observingRawFrames || bytes == null || bytes.size < byteCount) return@setPreviewCallbackWithBuffer
            if (capturing || saving) {
                source.addCallbackBuffer(bytes)
            } else {
                // Hold the latest sensor buffer until its successor arrives or the shutter takes ownership.
                val previous = latestFrame
                latestFrame = PreviewFrame(bytes, size.width, size.height, rotation)
                if (previous != null) source.addCallbackBuffer(previous.bytes)
                enableShutter()
            }
        }
        repeat(2) { device.addCallbackBuffer(ByteArray(byteCount)) }
    }

    private fun capture() {
        val device = camera ?: return
        if (capturing || saving || !shutter.isEnabled) return
        capturing = true
        shutter.isEnabled = false
        status.text = "正在拍摄…"
        if (latestFrame == null && renderedFrame) {
            val scale = minOf(1f, 1600f / maxOf(preview.width, preview.height).coerceAtLeast(1))
            shutterBitmap = runCatching { preview.getBitmap((preview.width * scale).toInt().coerceAtLeast(1),
                (preview.height * scale).toInt().coerceAtLeast(1)) }.getOrNull()
        }
        // Virtual and USB-backed emulator cameras can disconnect on transition to the still stream.
        if (emulatedCamera && savePreview()) return
        mainHandler.postDelayed(shotTimeout, 7000)
        try {
            device.takePicture(null, null) { bytes, _ ->
                if (!capturing || camera !== device) return@takePicture
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                if (bytes != null) BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bytes == null || bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    if (!savePreview()) captureFailed()
                    return@takePicture
                }
                save { requireNotNull(contentResolver.openOutputStream(output, "wt")).use { it.write(bytes) } }
            }
        } catch (_: RuntimeException) { if (!savePreview()) captureFailed() }
    }

    private fun savePreview(): Boolean {
        val raw = latestFrame
        if (raw != null) {
            latestFrame = null
            save {
                val image = YuvImage(raw.bytes, ImageFormat.NV21, raw.width, raw.height, null)
                requireNotNull(contentResolver.openOutputStream(output, "wt")).use {
                    check(image.compressToJpeg(Rect(0, 0, raw.width, raw.height), 92, it))
                }
                val orientation = when (raw.rotation) {
                    90 -> ExifInterface.ORIENTATION_ROTATE_90
                    180 -> ExifInterface.ORIENTATION_ROTATE_180
                    270 -> ExifInterface.ORIENTATION_ROTATE_270
                    else -> ExifInterface.ORIENTATION_NORMAL
                }
                setPhotoOrientation(orientation)
            }
            return true
        }
        val bitmap = shutterBitmap ?: return false
        shutterBitmap = null
        val mirrored = frontFacing
        save {
            try {
                requireNotNull(contentResolver.openOutputStream(output, "wt")).use {
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it))
                }
                if (mirrored) setPhotoOrientation(ExifInterface.ORIENTATION_FLIP_HORIZONTAL)
            } finally { bitmap.recycle() }
        }
        return true
    }

    private fun setPhotoOrientation(orientation: Int) {
        if (orientation == ExifInterface.ORIENTATION_NORMAL) return
        requireNotNull(contentResolver.openFileDescriptor(output, "rw")).use { descriptor ->
            ExifInterface(descriptor.fileDescriptor).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                saveAttributes()
            }
        }
    }

    private fun save(write: () -> Unit) {
        if (saving) return
        saving = true
        releaseCamera()
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { write() }
                setResult(Activity.RESULT_OK)
                finish()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (failure: Exception) {
                android.util.Log.w("MealCapture", "Could not write the camera image")
                saving = false
                captureFailed()
            }
        }
    }
    private fun captureFailed() {
        releaseCamera()
        openCamera()
        status.text = "未能保存这张照片，请重拍或选择图片"
    }
    private fun releaseCamera() {
        capturing = false
        previewRatio = 0f
        renderedFrame = false
        observingRawFrames = false
        latestFrame = null
        shutterBitmap?.recycle()
        shutterBitmap = null
        mainHandler.removeCallbacks(shotTimeout)
        mainHandler.removeCallbacks(firstFrameTimeout)
        if (::shutter.isInitialized) shutter.isEnabled = false
        val device = camera
        camera = null
        device?.release()
    }
}
