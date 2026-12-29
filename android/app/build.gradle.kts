plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 正式签名从环境变量读取，密钥不进仓库；未提供时用本机调试签名，便于直接安装试用。
val releaseKeystore: String? = System.getenv("NORHAVEN_KEYSTORE")

android {
    namespace = "com.norhaven.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.norhaven.app"
        minSdk = 29
        // 目标版本 37 起访问局域网需要额外授权，自建服务器常解析到内网地址，因此保持 36。
        targetSdk = 36
        versionCode = 16
        versionName = "2.7.1"
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("NORHAVEN_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("NORHAVEN_KEY_ALIAS")
                keyPassword = System.getenv("NORHAVEN_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (releaseKeystore != null) "release" else "debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "1g"
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                it.systemProperty("roborazzi.test.record", "true")
            }
        }
    }

    lint {
        // 界面只提供中文，文字直接写在代码里。
        disable += setOf("SetTextI18n", "HardcodedText")
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    // 顶栏和底栏的毛玻璃。
    implementation("dev.chrisbanes.haze:haze:1.7.3")
    // 通过手机自带的谷歌服务接收标准 Web Push，不需要注册 Firebase 项目。
    implementation("org.unifiedpush.android:connector:3.3.6")
    implementation("org.unifiedpush.android:embedded-fcm-distributor:3.1.0")

    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation(platform("androidx.compose:compose-bom:2026.12.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.84.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.84.0")
}
