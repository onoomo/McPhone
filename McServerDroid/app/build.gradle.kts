plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.mcserverdroid"
    compileSdk = 37
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = "com.mcserverdroid"
        minSdk = 24 // Android 7.0：proot 基线
        targetSdk = 36 // Android 16；2027-08 前升至 37（Android 17）
        versionCode = 1
        versionName = "0.2.0-p0.2"

        // MC 26.x 的 JRE 25 与 Paper 26.x 仅支持 64 位，仅打包 arm64-v8a
        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // 16KB 页对齐 + Android 10+ W^X 绕过（实测可同时满足）：
    // useLegacyPackaging=true -> manifest 声明 extractNativeLibs=true，.so 解压到
    // nativeLibraryDir (apk_data_file，允许 execve)，从而可用 PROOT_LOADER 执行 proot。
    // 同时 jniLibs 中所有 ELF 均为 16KB 对齐（NDK r28c 编译 / Termux 16KB 重建包），
    // APK 通过 zipalign -c -P 16，AAB 仍为 PAGE_ALIGNMENT_16K。
    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += listOf("libproot.so", "libproot_loader.so")
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    // 纯 Java 解压 deb 内的 data.tar.xz（无 native 库，不影响 16KB 对齐）
    implementation(libs.commons.compress)
}
