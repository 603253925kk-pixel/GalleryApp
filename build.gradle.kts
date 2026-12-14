plugins {
    id("com.android.application") version "9.5.3" apply false
    // AGP 9 built-in Kotlin: no org.jetbrains.kotlin.android plugin.
    // Declaring the Compose plugin version aligns KGP to 2.5.0 automatically.
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}
