import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val ewwoVersion = rootProject.file("VERSION").readText().trim().ifEmpty { "2.10.269" }
val ewwoNdkVersion = (project.findProperty("ndkVersion") as? String)?.takeIf { it.isNotBlank() }
    ?: "27.0.12077973"

val keystorePropsFile = (project.findProperty("keystoreProps") as? String)?.let { file(it) }
    ?: System.getenv("EWWONET_KEYSTORE_PROPS")?.takeIf { it.isNotBlank() }?.let { file(it) }
    ?: File(System.getProperty("user.home"), ".ewwo-keys/keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.isFile) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}
val hasReleaseSigning = keystoreProps.getProperty("storeFile")?.let { file(it).isFile } == true

android {
    namespace = "com.ewwo.ewwonettv"
    compileSdk = 35
    ndkVersion = ewwoNdkVersion

    defaultConfig {
        applicationId = "com.ewwo.ewwonettv"
        minSdk = 24
        targetSdk = 35
        versionCode = 210269
        versionName = ewwoVersion

        ndk {
            abiFilters += buildList {
                add("arm64-v8a")
                add("armeabi-v7a")
                if (project.findProperty("includeX86_64") == "true") {
                    add("x86_64")
                }
            }
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(files("libs/ewwocore.aar"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
