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
        versionCode = 3
        versionName = "2.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
