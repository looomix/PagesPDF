import org.gradle.api.tasks.testing.Test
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

        nativeDistributions {
            // Windows 正式安装包由 packaging/windows/PageLens.iss（Inno Setup 中文 EXE）生成，
            // 这里只负责 createDistributable 的可运行目录与图标，不再产出 jpackage MSI。
            packageName = "PagesPDF"
            packageVersion = "0.0.1"
            description = "PagesPDF offline PDF workbench"
            vendor = "looomix"
            fileAssociation("pdf", "application/pdf", "PDF Document")
            windows {
                iconFile.set(project.file("../../packaging/windows/PageLens.ico"))
            }
            appResourcesRootDir.set(layout.buildDirectory.dir("appResources"))
        }
    }
}

// 把 JNI 原生库、ONNX Runtime 依赖与离线 OCR 模型随桌面包一起放进 app/resources，
// 安装到其他机器时不再依赖开发机的绝对路径。
val prepareDesktopAppResources by tasks.registering {
    val outRoot = layout.buildDirectory.dir("appResources/common")
    val resourceDir = layout.buildDirectory.dir("appResources")
    val nativeEnv = System.getenv("PAGELENS_NATIVE_LIB")?.takeIf { it.isNotBlank() }
        ?: System.getProperty("pagelens.native.lib")?.takeIf { it.isNotBlank() }
    val nativeFile = nativeEnv?.let { File(it) }
    val modelsDir = rootProject.file("../crates/pagelens-ocr/models")
    inputs.property("nativeLib", nativeEnv ?: "")
    outputs.dir(resourceDir)
    // 原生库内容变化（同一路径重新编译）时也必须重新复制，避免打包到旧 DLL。
    outputs.upToDateWhen { false }
    doLast {
        val common = outRoot.get().asFile
        common.deleteRecursively()
        val nativeOut = File(common, "native").apply { mkdirs() }
        if (nativeFile != null && nativeFile.isFile) {
            nativeFile.copyTo(File(nativeOut, nativeFile.name), overwrite = true)
            val directMl = File(nativeFile.parentFile, "DirectML.dll")
            if (directMl.isFile) directMl.copyTo(File(nativeOut, directMl.name), overwrite = true)
        }
        if (modelsDir.isDirectory) {
            modelsDir.copyRecursively(File(common, "ocr-models"), overwrite = true)
        }
    }
}

tasks.matching { it.name == "createDistributable" || it.name == "run" }.configureEach {
    dependsOn(prepareDesktopAppResources)
}
tasks.matching { it.name == "prepareAppResources" }.configureEach {
    dependsOn(prepareDesktopAppResources)
}

tasks.withType<Test>().configureEach {
    val nativeLib = System.getenv("PAGELENS_NATIVE_LIB")
        ?: System.getProperty("pagelens.native.lib")
    if (!nativeLib.isNullOrBlank()) {
        systemProperty("pagelens.native.lib", nativeLib)
    }
}
