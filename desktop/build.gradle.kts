import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

// The interface is plain Compose code that the Android app compiles too.
kotlin.sourceSets.main { kotlin.srcDir("../ui/src") }

dependencies {
    implementation(project(":core"))
    implementation(project(":source-newpipe"))
    implementation(project(":source-stremio"))
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.compose.material3:material3:1.13.0")
    implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")
    runtimeOnly("org.slf4j:slf4j-nop:2.0.17")
    testImplementation("junit:junit:4.13.2")
}

compose.desktop.application {
    mainClass = "dev.minusone.catcast.desktop.MainKt"
    nativeDistributions {
        targetFormats(TargetFormat.Deb)
        packageName = "catcast"
        packageVersion = "0.1.0"
        description = "Cast to and control a Chromecast"
        licenseFile.set(rootProject.file("LICENSE"))
        // jdk.crypto.ec: the Chromecast's TLS uses elliptic curves
        modules("java.instrument", "java.naming", "java.net.http", "jdk.crypto.ec", "jdk.dynalink", "jdk.unsupported")
        linux {
            iconFile.set(rootProject.file("assets/catcast.png"))
            menuGroup = "AudioVideo"
            shortcut = true
        }
    }
}
