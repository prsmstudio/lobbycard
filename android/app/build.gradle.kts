import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins { alias(libs.plugins.android.application) }

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun signingValue(name: String): String? =
    providers.gradleProperty(name).orNull
        ?: System.getenv(name)
        ?: keystoreProperties.getProperty(name)

android {
    buildFeatures { buildConfig = true }
    namespace = "tv.lobbycard"
    compileSdk = libs.versions.compileSdk.get().toInt()
    splits {
        abi {
            // Distribution builds keep one shared version code for universal OTA updates.
            isEnable = providers.gradleProperty("lobbycardApkSplits").orNull == "true"
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
            isUniversalApk = true
        }
    }
    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        applicationId = libs.versions.appId.get()
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = libs.versions.versionCode.get().toInt()
        versionName = libs.versions.versionName.get()
        val origin = providers.gradleProperty("lobbycardAuthOrigin").orNull.orEmpty().trimEnd('/')
        require(origin.isEmpty() || origin.matches(Regex("https://[A-Za-z0-9.-]+(:[0-9]+)?")))
        buildConfigField("String", "AUTH_ORIGIN", "\"$origin\"")
        val simklClientId = (providers.gradleProperty("lobbycardSimklClientId").orNull
            ?.takeIf { it.isNotBlank() }
            ?: providers.environmentVariable("LOBBYCARD_SIMKL_CLIENT_ID").orNull
                ?.takeIf { it.isNotBlank() }
            ?: "").trim()
        require(simklClientId.isEmpty() || simklClientId.matches(Regex("[A-Za-z0-9_-]{4,128}"))) {
            "Invalid Simkl AUTH V2 Client ID"
        }
        buildConfigField("String", "SIMKL_CLIENT_ID", "\"$simklClientId\"")
        for ((service, property) in mapOf("TRAKT" to "lobbycardTraktClientId",
            "WETRAKR" to "lobbycardWeTrakrClientId")) {
            val id = (providers.gradleProperty(property).orNull?.takeIf { it.isNotBlank() }
                ?: providers.environmentVariable("LOBBYCARD_${service}_CLIENT_ID").orNull).orEmpty().trim()
            require(id.isEmpty() || id.matches(Regex("[A-Za-z0-9_-]{4,128}"))) {
                "Invalid $service public client ID"
            }
            buildConfigField("String", "${service}_CLIENT_ID", "\"$id\"")
        }
    }
    signingConfigs {
        val storePath = signingValue("lobbycardReleaseStoreFile")
        if (storePath != null) {
            create("release") {
                storeFile = rootProject.file(storePath)
                storePassword = signingValue("lobbycardReleaseStorePassword")
                keyAlias = signingValue("lobbycardReleaseKeyAlias")
                keyPassword = signingValue("lobbycardReleaseKeyPassword")
            }
        }
    }
    buildTypes {
        debug {
            // Install alongside the release app while testing service sign-in.
            applicationIdSuffix = ".test"
        }
        release {
            if (signingConfigs.findByName("release") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        create("beta") {
            initWith(getByName("release"))
            applicationIdSuffix = ".test"
            // Upgrade existing Lobbycard Test installs without enabling debugging.
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
    sourceSets.getByName("beta") {
        kotlin.srcDir("src/release/java")
        res.srcDir("src/debug/res")
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    onVariants(selector().withBuildType("beta")) { variant ->
        variant.outputs.forEach {
            it.versionCode.set(libs.versions.betaCode.get().toInt())
            it.versionName.set(libs.versions.betaName.get())
        }
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar)
    implementation(project(":api"))
    implementation(libs.androidx.core)
    implementation(libs.okhttp)
    implementation("com.google.zxing:core:3.5.3")
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    testImplementation("org.json:json:20240303")
}
