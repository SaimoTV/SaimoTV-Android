import java.util.Properties

plugins {
    id("com.android.application")
}

/**
 * Chave de assinatura, fora do Git (ver keystore.properties e a pasta chaves).
 *
 * A atualização por cima só instala quando a assinatura é a mesma, então a
 * chave é a identidade do aplicativo: perdê-la obriga todo mundo a desinstalar
 * e instalar de novo.
 */
val chave = Properties().apply {
    val arquivo = rootProject.file("keystore.properties")
    if (arquivo.exists()) arquivo.inputStream().use { load(it) }
}

/**
 * Chave do app de celular (a mesma do app antigo em React Native, para instalar
 * por cima dele). Fora do Git, em keystore-celular.properties.
 */
val chaveCelular = Properties().apply {
    val arquivo = rootProject.file("keystore-celular.properties")
    if (arquivo.exists()) arquivo.inputStream().use { load(it) }
}

/** Chave de upload da Google Play (celular): assina só o pacote da loja. Fora do Git. */
val chavePlay = Properties().apply {
    val arquivo = rootProject.file("keystore-play.properties")
    if (arquivo.exists()) arquivo.inputStream().use { load(it) }
}

android {
    namespace = "br.com.saimo.tv"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        applicationId = "br.com.saimo.tv"
        // Android 6: o mínimo do Media3 e das bibliotecas androidx atuais.
        // Até a 2.0.2 era o 5 (21); quem ainda tem Android 5 fica na 2.0.2.
        minSdk = 23
        targetSdk = 37
        // Build da loja (Google Play): sem Apoie, Addons/Debrid, atualização por APK nem os
        // endereços prontos do Saimo. Ligado pelo tipo de build `loja`.
        buildConfigField("boolean", "LOJA", "false")
        // Autoridade da busca do sistema = id do app + ".busca" (o busca.xml não aceita
        // ${applicationId}). Fixa, a versão da Play não instalava numa TV que já tinha o
        // APK do site: dois apps com o mesmo provedor. Celular e loja: com.saimo.tv.busca.
        resValue("string", "busca_autoridade", "br.com.saimo.tv.busca")
        versionCode = 30506
        versionName = "3.5.6"
    }

    signingConfigs {
        create("saimo") {
            val arquivo = chave.getProperty("storeFile")
            if (arquivo != null) {
                storeFile = file(arquivo)
                storePassword = chave.getProperty("storePassword")
                keyAlias = chave.getProperty("keyAlias")
                keyPassword = chave.getProperty("keyPassword")
            }
        }
        create("play") {
            val arquivo = chavePlay.getProperty("storeFile")
            if (arquivo != null) {
                storeFile = rootProject.file(arquivo)
                storePassword = chavePlay.getProperty("storePassword")
                keyAlias = chavePlay.getProperty("keyAlias")
                keyPassword = chavePlay.getProperty("keyPassword")
                storeType = "PKCS12"
            }
        }
        create("celular") {
            val arquivo = chaveCelular.getProperty("storeFile")
            if (arquivo != null) {
                storeFile = file(arquivo)
                storePassword = chaveCelular.getProperty("storePassword")
                keyAlias = chaveCelular.getProperty("keyAlias")
                keyPassword = chaveCelular.getProperty("keyPassword")
            }
        }
    }

    /**
     * Dois apps do mesmo código: `tv` é o TV Box de sempre; `celular` é o app de
     * celular nativo (antes React Native, 43 MB), com telas de toque em
     * src/celular e o id do app de celular publicado (com.saimo.tv), para
     * entrar no lugar dele. O resto (listas, guia, perfis, conta, player) é
     * o mesmo do TV Box.
     */
    flavorDimensions += "aparelho"
    productFlavors {
        create("tv") {
            dimension = "aparelho"
            if (chave.getProperty("storeFile") != null) signingConfig = signingConfigs.getByName("saimo")
        }
        create("celular") {
            dimension = "aparelho"
            applicationId = "com.saimo.tv"
            resValue("string", "busca_autoridade", "com.saimo.tv.busca")
            // A Proteção Automática da Google Play exige Android 7 (24) ou mais novo.
            minSdk = 24
            // Acima do 3.4.0 que foi para teste: o Android só troca por cima com versionCode maior.
            versionCode = 30506
            versionName = "3.5.6"
            if (chaveCelular.getProperty("storeFile") != null) signingConfig = signingConfigs.getByName("celular")
        }
    }

    buildTypes {
        release {
            // R8: APK menor e código mais enxuto — abre mais rápido no TV Box.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // A chave vem de cada app (productFlavors): a do TV Box ou a do
            // celular. Sem o arquivo dela (outra máquina), a de depuração —
            // serve para compilar, mas o APK publicado tem de sair daqui.
            signingConfig = null
        }
        // `./gradlew bundleCelularLoja`: o pacote para a Google Play.
        create("loja") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            buildConfigField("boolean", "LOJA", "true")
            resValue("string", "busca_autoridade", "com.saimo.tv.busca")
            // A Play só aceita o pacote assinado com a chave de upload.
            if (chavePlay.getProperty("storeFile") != null) signingConfig = signingConfigs.getByName("play")
        }
        debug {
            // Igual à publicada: instalar o teste por cima da versão de
            // verdade, e vice-versa, sem "assinaturas não conferem".
            signingConfig = null
        }
    }

    packaging {
        jniLibs {
            // O motor de torrent (libsaimotorrent.so) é um executável: precisa
            // ser extraído para a pasta de bibliotecas nativas para rodar.
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        viewBinding = true
        // A atualização compara a versão instalada com a do release.
        buildConfig = true
        // busca_autoridade (resValue) por variante.
        resValues = true
    }
    // O parser do guia é Kotlin puro, então roda em teste de JVM contra os
    // feeds de verdade — sem isso a única forma de validá-lo seria no aparelho.
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    val media3 = "1.11.1"
    // HLS e DASH nativos: no Android o ExoPlayer decodifica HEVC em TS e faz
    // ClearKey sozinho, então nada de proxy nem ffmpeg como no macOS.
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    // A sessão de mídia é o que o Assistant (Mi Box) e a Alexa (Fire TV) usam
    // para "próximo/anterior canal" e "abrir X" por voz enquanto o app está na
    // tela — sem ela o sistema não tem para quem mandar o comando de voz.
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    // Instala o perfil de compilação (src/main/baseline-prof.txt) também em
    // quem instala o APK direto, sem loja: é ele que compila o app na hora.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    // "Continuar assistindo" na tela inicial do Google TV.
    implementation("androidx.tvprovider:tvprovider:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("io.coil-kt.coil3:coil:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")
    // OkHttp traz DNS-over-HTTPS pronto, que é o que contorna resolvedor
    // filtrado sem eu ter de falar DNS na mão como no macOS.
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("com.squareup.okhttp3:okhttp:5.5.0")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:5.5.0")
    // Chromecast só no app de celular (o TV Box é a própria TV).
    "celularImplementation"("com.google.android.gms:play-services-cast-framework:22.3.1")
    testImplementation("junit:junit:4.13.2")
    // Teste do catálogo do carro (Android Auto) no emulador: connectedCelularDebugAndroidTest.
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.json:json:20180813")
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

/**
 * TV Box na Google Play: entra no mesmo cadastro do app de celular
 * (com.saimo.tv), na faixa de Android TV. Só a variante tvLoja muda: o id do
 * app e o código de versão com 1 na frente (1030506), que não colide com o do
 * celular (30506) no mesmo cadastro. O APK do site continua br.com.saimo.tv.
 */
androidComponents {
    // A Proteção Automática da Play exige Android 7 (24) ou mais novo; o APK do site segue no 6 (23).
    beforeVariants(selector().withBuildType("loja").withFlavor("aparelho" to "tv")) { variante ->
        variante.minSdk = 24
    }
    onVariants(selector().withBuildType("loja").withFlavor("aparelho" to "tv")) { variante ->
        variante.applicationId.set("com.saimo.tv")
        variante.outputs.forEach { saida ->
            val base = saida.versionCode.orNull ?: 0
            saida.versionCode.set(1_000_000 + base)
        }
    }
}
