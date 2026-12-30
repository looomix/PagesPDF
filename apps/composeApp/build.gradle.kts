import org.gradle.api.tasks.testing.Test
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("org.jetbrains.compose")
    id("com.android.application")
}

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }
    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        val desktopMain by getting
        val desktopTest by getting

        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.1")
        }
        androidMain.dependencies {
            implementation("androidx.activity:activity-compose:1.10.1")
        }
        desktopMain.dependencies {
            implementation(compose.desktop.currentOs)
        }
        desktopTest.dependencies {
            implementation(kotlin("test"))
            implementation(compose.desktop.currentOs)
        }
    }
}

android {
    namespace = "com.loomix.yejian"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.loomix.yejian"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.0.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets {
        getByName("main") {
            assets.srcDir(rootProject.file("../crates/pagelens-ocr/models"))
        }
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

compose.desktop {
    application {
        mainClass = "com.loomix.yejian.MainKt"

        val nativeLibForRun = System.getenv("PAGELENS_NATIVE_LIB")
        if (!nativeLibForRun.isNullOrBlank()) {
            jvmArgs += "-Dpagelens.native.lib=$nativeLibForRun"
        }

        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "PageLens"
            packageVersion = "0.0.1"
            description = "PageLens offline PDF reader"
            vendor = "looomix"
            fileAssociation("pdf", "application/pdf", "PDF Document")
        }
    }
}

tasks.withType<Test>().configureEach {
    val nativeLib = System.getenv("PAGELENS_NATIVE_LIB")
        ?: System.getProperty("pagelens.native.lib")
    if (!nativeLib.isNullOrBlank()) {
        systemProperty("pagelens.native.lib", nativeLib)
    }
}
