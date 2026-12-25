package com.fateh.jarvis

/**
 * On-device inference bridge. The model and every prompt stay inside this device.
 */
object OfflineLlmEngine {
    init { System.loadLibrary("jarvis-native") }

    external fun nativeLoad(modelPath: String): String
    external fun nativeGenerate(prompt: String): String
    external fun nativeRelease()
}
