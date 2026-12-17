import java.security.MessageDigest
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

/**
 * Chave das listas cifradas, fora do Git (../chaves/listas.json, ou o caminho em
 * SAIMO_CHAVES_LISTAS). Sem ela o app não compila: ninguém monta, só com o
 * código, um app que abra as listas. Vira um cabeçalho C com a chave partida em
 * três, compilado em libsaimocofre.so.
 */
// Fora de build/: o `clean` do release apagaria o cabeçalho antes de compilar.
val chavesDir = rootProject.file(".gradle/chaves-listas")
run {
    val arquivo = System.getenv("SAIMO_CHAVES_LISTAS")?.let { file(it) } ?: rootProject.file("../chaves/listas.json")
    if (!arquivo.exists()) throw GradleException("Sem a chave das listas: $arquivo (ver SaimoCatalogos/docs/listas-cifradas.md)")
    @Suppress("UNCHECKED_CAST")
    val apps = (groovy.json.JsonSlurper().parse(arquivo) as Map<String, Any>)["apps"] as Map<String, Map<String, String>>
    fun hex(b: ByteArray) = b.joinToString(",") { "0x%02x".format(it.toInt() and 255) }
    val cabecalho = StringBuilder()
    for (app in listOf("tvbox", "celular")) {
        val dado = apps[app] ?: throw GradleException("Sem a chave do app $app em $arquivo")
        val chave = dado.getValue("chave").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        // Partes derivadas da própria chave: mesmo arquivo, mesmo binário.
        fun parte(nome: String) = MessageDigest.getInstance("SHA-256").digest(chave + nome.toByteArray())
        val a = parte("a")
        val b = parte("b")
        val c = ByteArray(32) { i ->
            val v = b[(i * 7 + 3) % 32].toInt() and 255
            (chave[i].toInt() xor a[31 - i].toInt() xor (((v shl 3) or (v ushr 5)) and 255)).toByte()
        }
        val nome = app.uppercase()
        cabecalho.append("static const unsigned char ${nome}_A[32]={${hex(a)}};\n")
        cabecalho.append("static const unsigned char ${nome}_B[32]={${hex(b)}};\n")
        cabecalho.append("static const unsigned char ${nome}_C[32]={${hex(c)}};\n")
        cabecalho.append("#define ${nome}_ID \"${dado.getValue("id")}\"\n")
    }
    chavesDir.mkdirs()
    val destino = chavesDir.resolve("saimo_chaves.h")
    if (!destino.exists() || destino.readText() != cabecalho.toString()) destino.writeText(cabecalho.toString())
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
        versionCode = 30603
        versionName = "3.6.3"
        externalNativeBuild { cmake { arguments("-DSAIMO_CHAVES_DIR=${chavesDir.invariantSeparatorsPath}") } }
    }

    ndkVersion = "27.1.12297006"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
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
            externalNativeBuild { cmake { cFlags("-DSAIMO_APP_CELULAR") } }
            applicationId = "com.saimo.tv"
            // A Proteção Automática da Google Play exige Android 7 (24) ou mais novo.
            minSdk = 24
            // Acima do 3.4.0 que foi para teste: o Android só troca por cima com versionCode maior.
            versionCode = 30603
            versionName = "3.6.3"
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
    // Vídeo no Android Auto (só no APK do site; a build da loja tira o serviço).
    "celularImplementation"("androidx.car.app:app:1.4.0")
    testImplementation("junit:junit:4.13.2")
    // Teste do catálogo do carro (Android Auto) no emulador: connectedCelularDebugAndroidTest.
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.json:json:20180813")
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
