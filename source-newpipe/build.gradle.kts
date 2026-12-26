plugins { id("org.jetbrains.kotlin.jvm") }

dependencies {
    api(project(":core"))
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.27.2")
    testImplementation("junit:junit:4.13.2")
}
