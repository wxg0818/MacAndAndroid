plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 从仓库根目录 VERSION 读取统一版本号（支持单模块独立打开时兜底）
val versionFile = rootProject.file("../VERSION")
val versionProps = mutableMapOf<String, String>()
if (versionFile.exists()) {
    versionFile.readLines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains("=") }
        .forEach { line ->
            val (k, v) = line.split("=", limit = 2)
            versionProps[k.trim()] = v.trim()
        }
}
val sharedVersionName = versionProps["VERSION"] ?: "0.0.1"
val sharedVersionCode = versionProps["BUILD_NUMBER"]?.toIntOrNull() ?: 1

android {
    namespace = "com.xiaomicontinuity.companion"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.xiaomicontinuity.companion"
        minSdk = 26
        targetSdk = 35
        versionCode = sharedVersionCode
        versionName = sharedVersionName
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
