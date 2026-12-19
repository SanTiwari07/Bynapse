import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Keys come from the git-ignored .env file and end up only in the APK on your own phone.
val env = Properties().apply { rootDir.resolve(".env").takeIf { it.exists() }?.inputStream()?.use(::load) }
fun key(name: String) = "\"" + env.getProperty(name, "").trim() + "\""

android {
    namespace = "com.bynapse.app"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.bynapse.app"
        minSdk = 33 // on-device speech support checks
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += "arm64-v8a" }
        listOf("GEMINI_API_KEY", "BRAVE_API_KEY", "SERPER_API_KEY", "ZENSERP_API_KEY").forEach { buildConfigField("String", it, key(it)) }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core"))
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.camera:camera-camera2:1.5.2")
    implementation("androidx.camera:camera-lifecycle:1.5.2")
    implementation("androidx.camera:camera-view:1.5.2")
    implementation("androidx.camera:camera-video:1.5.2")
    implementation("com.google.ai.edge.litert:litert-ynnpack:2.5.0")
    implementation("com.google.mlkit:text-recognition-devanagari:16.0.1")
    implementation(files("libs/sherpa-onnx-1.12.14.jar"))
}
