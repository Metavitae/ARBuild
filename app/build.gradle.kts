plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.metavitae.arbuild"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.metavitae.arbuild"
        minSdk = 26
        targetSdk = 34
        versionCode = 15
        versionName = "0.8.4"
        // phone-only build (-Pphone): arm64 only, small enough for Drive uploads
        if (project.hasProperty("phone")) ndk { abiFilters += listOf("arm64-v8a") }
    }
    // Test-only key (not a release key) kept in the repo so every build installs over the last one.
    signingConfigs {
        getByName("debug") {
            storeFile = file("arbuild-debug.jks")
            storePassword = "android"
            keyAlias = "arbuild"
            keyPassword = "android"
        }
    }
    buildTypes { getByName("debug") { signingConfig = signingConfigs.getByName("debug") } }
    buildFeatures { buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    // phones only need arm; the x86_64 copy lets the app run on the test emulator
    packaging { jniLibs { excludes += listOf("**/riscv64/**", "**/x86/libbulletjme.so") } }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":engine"))
    implementation("com.google.ar:core:1.44.0")
    // Bullet physics (Libbulletjme, BSD 3-clause): the Java side, plus the Android native library
    implementation("com.github.stephengold:Libbulletjme-Linux64:23.2.0")
    implementation("com.github.stephengold:Libbulletjme-Android:23.2.0:SpRelease@aar")
}
