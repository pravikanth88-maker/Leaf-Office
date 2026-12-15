package org.leafoffice.core.model

/** How fast every animation in the app runs. [Off] makes changes instant. */
enum class AnimSpeed(val label: String, val scale: Float) {
    Off("Off", 0f),
    Fast("Fast", 0.6f),
    Normal("Normal", 1f),
    Relaxed("Relaxed", 1.5f),
    Slow("Slow", 2.5f),
}

/** What happens to a document (or tab) when it is closed. */
enum class CloseEffect(val label: String) {
    Burn("Burn"),
    Explode("Explode"),
    Shrink("Shrink"),
    None("None"),
}

/** How the workspace leaves for the dock and comes back from it. */
enum class MinimizeEffect(val label: String) {
    MagicLamp("Magic lamp"),
    Scale("Scale"),
    Glide("Glide"),
}

/** The motion between document tabs. */
enum class TabEffect(val label: String) {
    Slide("Slide"),
    Cube("Cube"),
    Fade("Fade"),
}

/** Every motion preference in one value, so screens can read it as a single state. */
data class MotionSettings(
    val speed: AnimSpeed = AnimSpeed.Normal,
    val close: CloseEffect = CloseEffect.Burn,
    val minimize: MinimizeEffect = MinimizeEffect.MagicLamp,
    val tab: TabEffect = TabEffect.Slide,
    /** Windows land with a jelly-like wobble when they open or come back from the dock. */
    val wobbly: Boolean = false,
) {
    val enabled: Boolean get() = speed != AnimSpeed.Off
}
