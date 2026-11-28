plugins {
    id("com.android.application")
}

android {
    namespace = "am.photolab"
    compileSdk = 35

    defaultConfig {
        applicationId = "am.photolab"
        minSdk = 29
        targetSdk = 34
        versionCode = 7
        versionName = "3.0"
    }

    // Постоянная подпись: обновления ставятся поверх старой версии
    signingConfigs {
        create("nar") {
            storeFile = file("narredactor.jks")
            storePassword = "narredactor"
            keyAlias = "narredactor"
            keyPassword = "narredactor"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("nar")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("nar")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Веб-приложение лежит в корне репозитория (index.html) — копируем его в assets перед сборкой
val copyWeb by tasks.registering(Copy::class) {
    from(rootProject.file("../index.html"))
    into(layout.projectDirectory.dir("src/main/assets"))
}
tasks.named("preBuild") { dependsOn(copyWeb) }
