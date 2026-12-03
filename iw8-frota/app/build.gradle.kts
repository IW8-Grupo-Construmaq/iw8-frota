plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Número da compilação no GitHub: cada APK novo tem versão maior e instala por cima do anterior.
// Soma 100 para que a versão nunca volte atrás se a contagem do GitHub recomeçar.
val numeroBuild = 100 + (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0)
// Senha da chave de assinatura: vem de um segredo do GitHub (KEYSTORE_PASSWORD), nunca do código.
val senhaChave: String? = System.getenv("KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
val arquivoChave = file("iw8-frota.jks")

android {
    namespace = "br.com.iw8construmaq.caminhao"
    compileSdk = 35

    defaultConfig {
        applicationId = "br.com.iw8construmaq.caminhao"
        minSdk = 26
        targetSdk = 35
        versionCode = numeroBuild
        versionName = "3.0.$numeroBuild"
    }

    // Assinatura fixa: sem ela, cada APK novo exigiria desinstalar o anterior (e perder viagens não enviadas).
    // Sem a senha (ex.: segredo ainda não cadastrado), o APK é compilado sem assinatura, só para conferir o código.
    if (senhaChave != null && arquivoChave.exists()) {
        signingConfigs {
            create("iw8") {
                storeFile = arquivoChave
                storePassword = senhaChave
                keyAlias = "iw8frota"
                keyPassword = senhaChave
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (senhaChave != null && arquivoChave.exists()) signingConfig = signingConfigs.getByName("iw8")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("com.google.android.gms:play-services-location:21.3.0")
}
