package com.xcam.app

enum class RecordingFps(val value: Int, val label: String) {
    FPS_30(30, "30 FPS"),
    FPS_60(60, "60 FPS")
}

data class CameraSettings(
    val fps: RecordingFps = RecordingFps.FPS_60,
    val exposureEv: Float = 0f,
    val contrast: Float = 1.08f,
    val saturation: Float = 1.15f,
    val warmth: Float = 0.04f,
    val sharpness: Float = 0.25f,
    val useFrontCamera: Boolean = false
)
