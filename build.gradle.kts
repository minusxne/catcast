plugins {
    id("com.android.application") version "9.4.1" apply false
    id("org.jetbrains.kotlin.android") version "2.4.20" apply false
    id("org.jetbrains.kotlin.jvm") version "2.4.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
    id("org.jetbrains.compose") version "1.13.0" apply false
}

subprojects {
    // 17 is the newest bytecode Android accepts from plain JVM modules
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
        compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
    plugins.withId("org.jetbrains.kotlin.jvm") { tasks.withType<JavaCompile>().configureEach { options.release.set(17) } }
    tasks.withType<Test>().configureEach {
        testLogging.showStandardStreams = true
        // live tests (real YouTube, real Chromecast) only when asked: -Plive=true -Pcast=<ip> -Pclips=<dir>
        listOf("live", "cast", "clips", "stream").forEach { k -> providers.gradleProperty(k).orNull?.let { systemProperty(k, it) } }
    }
}
