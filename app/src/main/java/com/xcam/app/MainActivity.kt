package com.xcam.app

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Range
import android.view.Surface
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import android.opengl.GLSurfaceView

class MainActivity : AppCompatActivity() {

    private lateinit var glSurfaceView: GLSurfaceView
    private lateinit var btnFps: MaterialButton
    private lateinit var btnSwitchCamera: MaterialButton
    private lateinit var btnRecord: MaterialButton
    private lateinit var sliderContrast: Slider

    private lateinit var cameraManager: CameraManager
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewSurfaceTexture: SurfaceTexture? = null
    private var mediaRecorder: MediaRecorder? = null

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null

    private var settings = CameraSettings()
    private var isRecording = false
    private var currentVideoValues: ContentValues? = null

    private lateinit var renderer: XcamRenderer

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val cameraGranted = grants[Manifest.permission.CAMERA] == true
        if (cameraGranted) {
            openCamera()
        } else {
            Toast.makeText(this, "Izin kamera wajib diaktifkan", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager

        glSurfaceView = findViewById(R.id.glSurfaceView)
        btnFps = findViewById(R.id.btnFps)
        btnSwitchCamera = findViewById(R.id.btnSwitchCamera)
        btnRecord = findViewById(R.id.btnRecord)
        sliderContrast = findViewById(R.id.sliderContrast)

        renderer = XcamRenderer { surfaceTexture ->
            previewSurfaceTexture = surfaceTexture
            runOnUiThread {
                checkPermissionsAndOpenCamera()
            }
        }
        renderer.settings = settings

        glSurfaceView.setEGLContextClientVersion(2)
        glSurfaceView.setRenderer(renderer)
        glSurfaceView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY

        setupControls()
    }

    private fun setupControls() {
        btnFps.setOnClickListener {
            val nextFps = if (settings.fps == RecordingFps.FPS_60) {
                RecordingFps.FPS_30
            } else {
                RecordingFps.FPS_60
            }
            settings = settings.copy(fps = nextFps)
            renderer.settings = settings
            btnFps.text = nextFps.label
            restartSession()
        }

        btnSwitchCamera.setOnClickListener {
            if (isRecording) return@setOnClickListener
            settings = settings.copy(useFrontCamera = !settings.useFrontCamera)
            renderer.settings = settings
            closeCamera()
            openCamera()
        }

        sliderContrast.addOnChangeListener { _, value, _ ->
            settings = settings.copy(contrast = value)
            renderer.settings = settings
        }

        btnRecord.setOnClickListener {
            if (isRecording) stopRecording() else startRecording()
        }
    }

    private fun checkPermissionsAndOpenCamera() {
        val needed = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed += Manifest.permission.READ_MEDIA_VIDEO
            needed += Manifest.permission.READ_MEDIA_IMAGES
        } else if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
            needed += Manifest.permission.WRITE_EXTERNAL_STORAGE
        }

        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isEmpty()) {
            openCamera()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun resolveCameraId(): String? {
        val desiredFacing = if (settings.useFrontCamera) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }

        for (id in cameraManager.cameraIdList) {
            val chars = cameraManager.getCameraCharacteristics(id)
            if (chars.get(CameraCharacteristics.LENS_FACING) == desiredFacing) {
                return id
            }
        }
        return cameraManager.cameraIdList.firstOrNull()
    }

    private fun openCamera() {
        val cameraId = resolveCameraId() ?: return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) return

        startBackgroundThread()
        cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
            override fun onOpened(device: CameraDevice) {
                cameraDevice = device
                createPreviewSession()
            }

            override fun onDisconnected(device: CameraDevice) {
                device.close()
                cameraDevice = null
            }

            override fun onError(device: CameraDevice, error: Int) {
                device.close()
                cameraDevice = null
            }
        }, cameraHandler)
    }

    private fun createPreviewSession() {
        val device = cameraDevice ?: return
        val texture = previewSurfaceTexture ?: return
        texture.setDefaultBufferSize(1920, 1080)
        val previewSurface = Surface(texture)

        val surfaces = mutableListOf(previewSurface)
        mediaRecorder?.surface?.let { surfaces += it }

        val template = if (mediaRecorder != null) {
            CameraDevice.TEMPLATE_RECORD
        } else {
            CameraDevice.TEMPLATE_PREVIEW
        }

        device.createCaptureSession(surfaces, object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                captureSession = session
                val requestBuilder = device.createCaptureRequest(template).apply {
                    addTarget(previewSurface)
                    mediaRecorder?.surface?.let { addTarget(it) }
                    val fps = settings.fps.value
                    set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(fps, fps))
                    set(
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
                    )
                }
                session.setRepeatingRequest(requestBuilder.build(), null, cameraHandler)
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {}
        }, cameraHandler)
    }

    private fun startRecording() {
        val device = cameraDevice ?: return
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "XCAM_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Xcam")
            }
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return
        val pfd = contentResolver.openFileDescriptor(uri, "w") ?: return

        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }.apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setOutputFile(pfd.fileDescriptor)
            setVideoEncodingBitRate(18_000_000)
            setVideoFrameRate(settings.fps.value)
            setVideoSize(1920, 1080)
            setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setOrientationHint(if (settings.useFrontCamera) 270 else 90)
            prepare()
        }

        pfd.close()
        mediaRecorder = recorder
        currentVideoValues = values

        captureSession?.close()
        captureSession = null
        createPreviewSession()

        cameraHandler?.postDelayed({
            try {
                recorder.start()
                isRecording = true
                runOnUiThread { btnRecord.text = "STOP" }
            } catch (_: Exception) {
                stopRecording()
            }
        }, 250)
    }

    private fun stopRecording() {
        try {
            mediaRecorder?.stop()
        } catch (_: Exception) {
        } finally {
            mediaRecorder?.release()
            mediaRecorder = null
            isRecording = false
            runOnUiThread {
                btnRecord.text = "REC"
                Toast.makeText(this, "Video tersimpan di Movies/Xcam", Toast.LENGTH_SHORT).show()
            }
            restartSession()
        }
    }

    private fun restartSession() {
        captureSession?.close()
        captureSession = null
        createPreviewSession()
    }

    private fun closeCamera() {
        captureSession?.close()
        captureSession = null
        cameraDevice?.close()
        cameraDevice = null
        stopBackgroundThread()
    }

    private fun startBackgroundThread() {
        if (cameraThread != null) return
        cameraThread = HandlerThread("XcamCameraThread").also {
            it.start()
            cameraHandler = Handler(it.looper)
        }
    }

    private fun stopBackgroundThread() {
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
    }

    override fun onResume() {
        super.onResume()
        glSurfaceView.onResume()
        if (previewSurfaceTexture != null && cameraDevice == null) {
            checkPermissionsAndOpenCamera()
        }
    }

    override fun onPause() {
        if (isRecording) stopRecording()
        closeCamera()
        glSurfaceView.onPause()
        super.onPause()
    }
}
