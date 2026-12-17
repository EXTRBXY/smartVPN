import java.io.File
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val libboxAar: File = file("libs/libbox.aar")

tasks.register("checkLibboxAar") {
    doLast {
        require(libboxAar.isFile) {
            "Нет ${libboxAar.invariantSeparatorsPath}. Соберите AAR: sing-box cmd/internal/build_libbox -target android " +
                "(все ABI) или scripts/build-libbox-aar.ps1 при клоне sing-box в <родитель mobileVPN>/_deps/sing-box; " +
                "см. experimental/libbox/ffi.json → DEPLOY_ANDROID."
        }
    }
}

tasks.named("preBuild").configure { dependsOn("checkLibboxAar") }

android {
    namespace = providers.gradleProperty("app.namespace").get()
    compileSdk {
        version = release(providers.gradleProperty("android.compileSdk").get().toInt()) {
            minorApiLevel = providers.gradleProperty("android.compileSdkMinor").get().toInt()
        }
    }

    defaultConfig {
        applicationId = providers.gradleProperty("app.applicationId").get()
        minSdk = providers.gradleProperty("android.minSdk").get().toInt()
        targetSdk = providers.gradleProperty("android.targetSdk").get().toInt()
        versionCode = 10
        versionName = "1.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Русский — основной (values/), английский — values-en. Язык выбирается в системных
    // настройках приложения (Android 13+); locale_config генерируется из ресурсов.
    androidResources {
        generateLocaleConfig = true
        localeFilters += listOf("ru", "en")
    }

    signingConfigs {
        val releaseStoreFile = providers.environmentVariable("RELEASE_STORE_FILE").orNull
        val releaseStorePassword = providers.environmentVariable("RELEASE_STORE_PASSWORD").orNull
        val releaseKeyAlias = providers.environmentVariable("RELEASE_KEY_ALIAS").orNull
        val releaseKeyPassword = providers.environmentVariable("RELEASE_KEY_PASSWORD").orNull
        val hasReleaseSigning =
            !releaseStoreFile.isNullOrBlank() &&
                !releaseStorePassword.isNullOrBlank() &&
                !releaseKeyAlias.isNullOrBlank() &&
                !releaseKeyPassword.isNullOrBlank()
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword!!.trim()
                keyAlias = releaseKeyAlias!!.trim()
                // keytool по умолчанию пишет PKCS12: пароль ключа равен паролю хранилища.
                keyPassword = releaseStorePassword.trim()
            }
        }
    }

    buildTypes {
        debug {
            // Рядом с релизом: com.nothing.mobilecore.debug, свои данные и своя подпись.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            // Эмулятор/CI могут подмешивать x86_64 libbox.so — abiFilters здесь не режем.
        }
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            // Только arm64: libbox.aar и продукт рассчитаны на него; x86*.so из AndroidX не тащим.
            ndk {
                abiFilters.clear()
                abiFilters += "arm64-v8a"
            }
            signingConfigs.findByName("release")?.let { signingConfig = it }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        create("localRelease") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        jniLibs {
            // Сжатые .so в APK → меньше файл для GitHub/sideload; на устройстве распаковываются.
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/LICENSE.md",
                "META-INF/LICENSE-notice.md",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/NOTICE.md",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "META-INF/*.version",
                "META-INF/androidx/**",
                "META-INF/kotlinx_**/kotlinx_**.version",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
            )
        }
    }
}

dependencies {
    implementation(mapOf("name" to "libbox", "ext" to "aar"))
    implementation(project(":shared"))
    implementation("androidx.appcompat:appcompat:1.8.0")
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    // С новыми Compose BOM иконки не приходят транзитивно через material3.
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.datastore:datastore-preferences:1.2.1")
    implementation("androidx.security:security-crypto:1.1.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.squareup.okhttp3:okhttp:5.3.2")
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core-ktx:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

/** Release APK: isDebuggable=false, R8, без debugImplementation-артефактов; подпись debug-keystore для локальной установки. */
tasks.register("nonDebugApk") {
    group = "build"
    description =
        "Собирает localRelease APK без режима отладки (локальная установка, debug key). Выход: build/outputs/apk/localRelease/"
    dependsOn("assembleLocalRelease")
}
