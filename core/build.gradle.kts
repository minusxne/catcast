plugins { id("org.jetbrains.kotlin.jvm") }

// Plain JVM, no desktop-only APIs: the Android app will use this module unchanged.
dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    api("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jmdns:jmdns:3.6.5")
    testImplementation("junit:junit:4.13.2")
}
