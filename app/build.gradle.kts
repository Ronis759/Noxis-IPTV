plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
val keystorePath: String = System.getenv("KEYSTORE_FILE").orEmpty()
val hasReleaseKey: Boolean = keystorePath.isNotEmpty() && file(keystorePath).exists() &&
    !System.getenv("KEYSTORE_PASSWORD").isNullOrEmpty() &&
    !System.getenv("KEY_ALIAS").isNullOrEmpty() &&
    !System.getenv("KEY_PASSWORD").isNullOrEmpty()

android {
    namespace = "app.iptv.tv"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.iptv.tv"
        minSdk = 21
        targetSdk = 35
        // versionCode = 1000 + номер запуска GitHub Actions: растёт с каждым релизом и всегда
        // больше локальных сборок (у них 200–999), иначе Android не ставит релиз поверх них
        // Тестовая сборка: ставится поверх релиза 2.9.97 (versionCode 1154) и тестовой 1200
        versionCode = 1201
        versionName = "2.9.97-osd-glass"
        // Автообновление имеет смысл только у сборки, подписанной постоянным ключом (иначе Android не установит новую версию поверх)
        buildConfigField("boolean", "UPDATES_ENABLED", hasReleaseKey.toString())
    }
    buildFeatures { buildConfig = true }
    // Подпись релиза: ключ и пароли берутся из переменных окружения (в GitHub Actions — из Secrets).
    // Без них (локальная сборка) APK подписывается обычным отладочным ключом Android.
    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (hasReleaseKey) "release" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint {
        abortOnError = false
        // Системные проверки единственного окна-экрана не относятся к приложению для ТВ (собственный интерфейс, один Activity)
        disable += listOf("SetTextI18n", "UnsafeOptInUsageError")
    }
}
dependencies {
    // Media3 1.9+ требует minSdk 23 (Android 6): на 1.8.x остаются поддерживаемыми приставки с Android 5 (minSdk 21)
    implementation("androidx.core:core:1.15.0")
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-exoplayer-hls:1.8.0")
    implementation("androidx.media3:media3-exoplayer-rtsp:1.8.0")
    implementation("androidx.media3:media3-ui:1.8.0")
    // Программный декодер AC3/EAC3 (FFmpeg) для Media3 1.8.0: системный на части приставок не даёт звук
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.8.0+1")
    // QR-код в окне «Добавить по коду»: рисуем сами, без Android-зависимостей библиотеки
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
    // kxml2 — тот же разборщик XML, что android.util.Xml подставляет на устройстве: разбор XMLTV проверяется в обычном JVM-тесте
    testImplementation("net.sf.kxml:kxml2:2.3.0")
}
