package com.yanxu.android.ui.records

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.Camera
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Private capture screen for devices and AVD images without an installed camera app. */
@Suppress("DEPRECATION")
class MealCaptureActivity : ComponentActivity(), SurfaceHolder.Callback {
    private lateinit var frame: FrameLayout
    private lateinit var preview: SurfaceView
    private lateinit var status: TextView
    private lateinit var shutter: Button
    private lateinit var output: Uri
    private var camera: Camera? = null
    private var resumed = false
    private var saving = false
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) openCamera() else status.text = "需要相机权限才能拍摄，也可以选择图片。"
    }
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) save {
            requireNotNull(contentResolver.openInputStream(uri)).use { source ->
                requireNotNull(contentResolver.openOutputStream(output, "wt")).use { sink ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= 32 * 1024 * 1024) { "请选择小于 32 MB 的照片" }
                        sink.write(buffer, 0, count)
                    }
                    require(total > 0)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT)
        if (uri?.authority != "$packageName.meal-captures") { finish(); return }
        output = uri
        frame = FrameLayout(this)
        preview = SurfaceView(this).apply { holder.addCallback(this@MealCaptureActivity) }
        frame.addView(preview, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        status = TextView(this).apply { setTextColor(Color.WHITE); gravity = Gravity.CENTER; text = "正在打开相机…" }
        shutter = Button(this).apply { text = "拍摄"; isEnabled = false; setOnClickListener { capture() } }
        val controls = LinearLayout(this).apply {
            addView(Button(context).apply { text = "返回"; setOnClickListener { finish() } })
            addView(shutter, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Button(context).apply { text = "选择图片"; setOnClickListener { picker.launch(arrayOf("image/*")) } })
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            fitsSystemWindows = true
            addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(status)
            addView(controls)
        }
        setContentView(root)
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            status.text = "需要相机权限才能拍摄，也可以选择图片。"
            if (savedInstanceState == null) permission.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onResume() { super.onResume(); resumed = true; openCamera() }
    override fun onPause() { resumed = false; releaseCamera(); super.onPause() }
    override fun surfaceCreated(holder: SurfaceHolder) = openCamera()
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = openCamera()
    override fun surfaceDestroyed(holder: SurfaceHolder) = releaseCamera()

    private fun openCamera() {
        if (!resumed || camera != null || saving || !::preview.isInitialized || !preview.holder.surface.isValid) return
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
            val rotation = if (front) (info.orientation + degrees) % 360 else (info.orientation - degrees + 360) % 360
            device.setDisplayOrientation(if (front) (360 - rotation) % 360 else rotation)
            device.parameters = device.parameters.apply {
                setRotation(rotation)
                if (supportedFocusModes?.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE) == true)
                    focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
            }
            val size = device.parameters.previewSize
            val ratio = if (rotation % 180 == 0) size.width.toFloat() / size.height else size.height.toFloat() / size.width
            val width = minOf(frame.width, (frame.height * ratio).toInt()).coerceAtLeast(1)
            preview.layoutParams = FrameLayout.LayoutParams(width, (width / ratio).toInt().coerceAtLeast(1), Gravity.CENTER)
            device.setPreviewDisplay(preview.holder)
            device.startPreview()
            status.text = ""
            shutter.isEnabled = true
        } catch (_: Exception) {
            releaseCamera()
            status.text = "摄像头不可用。模拟器可启用 VirtualScene 后重启，也可以选择图片。"
        }
    }

    private fun capture() {
        val device = camera ?: return
        shutter.isEnabled = false
        try {
            device.takePicture(null, null) { bytes, _ ->
                if (bytes == null || bytes.isEmpty()) { captureFailed(); return@takePicture }
                save { requireNotNull(contentResolver.openOutputStream(output, "wt")).use { it.write(bytes) } }
            }
        } catch (_: RuntimeException) { captureFailed() }
    }

    private fun save(write: () -> Unit) {
        if (saving) return
        saving = true
        shutter.isEnabled = false
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { write() }
                setResult(Activity.RESULT_OK)
                finish()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { saving = false; captureFailed() }
        }
    }
    private fun captureFailed() {
        releaseCamera()
        openCamera()
        status.text = "未能保存这张照片，请重拍或选择图片。"
    }
    private fun releaseCamera() {
        if (::shutter.isInitialized) shutter.isEnabled = false
        camera?.release()
        camera = null
    }
}
