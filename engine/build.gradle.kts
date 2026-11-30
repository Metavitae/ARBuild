plugins { id("org.jetbrains.kotlin.jvm") }

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

val bullet = "23.2.0"
dependencies {
    // Bullet physics (Libbulletjme, BSD 3-clause). Classes only here; the phone app adds the Android natives.
    compileOnly("com.github.stephengold:Libbulletjme-Linux64:$bullet")
    testImplementation("com.github.stephengold:Libbulletjme-Linux64:$bullet")
    testImplementation("com.github.stephengold:Libbulletjme-Linux64:$bullet:SpRelease")
    testImplementation("junit:junit:4.13.2")
}
tasks.test { testLogging { events("passed", "failed"); showStandardStreams = true } }
