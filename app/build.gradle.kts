plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.mc.fuwuqi"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.mc.fuwuqi"
        minSdk = 24      // Android 7.0
        targetSdk = 37   // Android 17（API 37）
        versionCode = 42
        versionName = "1.2.27-add-plugin-import"
    }

    signingConfigs {
        create("lime") {
            storeFile = file("lime.keystore")
            storePassword = "lime123456"
            keyAlias = "lime"
            keyPassword = "lime123456"
        }
    }
    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("lime")
        }
        release {
            signingConfig = signingConfigs.getByName("lime")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    androidResources {
        localeFilters += listOf("zh", "en")
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.recyclerview)
    implementation(libs.commons.compress)
}

// 每次打包都强制校验 16KB 页对齐（Android 15–17 / Google Play 2027-02 硬性要求），
// 防止后续替换 proot 原生库时误引入 4KB 对齐的 .so。
val verify16kb = tasks.register("verify16kb") {
    group = "verification"
    description = "校验 APK 内所有 .so 的 16KB 页对齐、RELRO 与 zipalign"
    doLast {
        val script = rootProject.file("scripts/verify_16kb.sh")
        val apk = layout.buildDirectory.file("outputs/apk/debug/app-debug.apk").get().asFile
        val sdk = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
            ?: rootProject.file("local.properties").readLines()
                .firstOrNull { it.startsWith("sdk.dir=") }
                ?.substringAfter("sdk.dir=")?.trim()
        if (script.isFile && apk.isFile && !sdk.isNullOrBlank()) {
            val pb = ProcessBuilder("bash", script.absolutePath, apk.absolutePath)
            pb.environment()["ANDROID_HOME"] = sdk
            pb.inheritIO()
            val code = pb.start().waitFor()
            if (code != 0) throw GradleException("16KB 校验失败（exit=$code）")
        } else {
            logger.warn("verify16kb 跳过：缺少脚本 / APK / SDK 路径")
        }
    }
}
afterEvaluate {
    tasks.findByName("assembleDebug")?.finalizedBy(verify16kb)
}
