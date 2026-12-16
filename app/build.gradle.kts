import java.util.Properties

plugins {
    id("com.android.application")
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.isFile) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}
val releaseStoreFile =
    providers.environmentVariable("OICONDARK_RELEASE_STORE_FILE").orNull
        ?: keystoreProperties.getProperty("storeFile")
val releaseStorePassword =
    providers.environmentVariable("OICONDARK_RELEASE_STORE_PASSWORD").orNull
        ?: keystoreProperties.getProperty("storePassword")
val releaseKeyAlias =
    providers.environmentVariable("OICONDARK_RELEASE_KEY_ALIAS").orNull
        ?: keystoreProperties.getProperty("keyAlias")
val releaseKeyPassword =
    providers.environmentVariable("OICONDARK_RELEASE_KEY_PASSWORD").orNull
        ?: keystoreProperties.getProperty("keyPassword")
val hasReleaseSigning =
    listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
        .all { !it.isNullOrBlank() }
val generatedLocalsResources =
    project(":contract").layout.buildDirectory.dir("generated/locals/res").get().asFile

android {
    namespace = "com.lookie.oicon"
    compileSdk = 37
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "io.github.lo0kie.oicon"
        minSdk = 33
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        buildConfig = false
    }

    sourceSets {
        getByName("main") {
            res.directories.add(generatedLocalsResources.absolutePath)
        }
    }

    packaging {
        dex {
            useLegacyPackaging = true
        }
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes +=
                setOf(
                    "META-INF/*.version",
                    "META-INF/com/android/build/gradle/app-metadata.properties",
                    "META-INF/version-control-info.textproto",
                    "kotlin-tooling-metadata.json",
                )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        allWarningsAsErrors = true
        freeCompilerArgs.add("-Xjsr305=strict")
        freeCompilerArgs.add("-Xno-param-assertions")
    }
}

dependencies {
    implementation(project(":contract"))
    implementation(project(":hooks"))
    compileOnly("io.github.libxposed:api:102.0.0")
}

tasks.configureEach {
    if (name == "preBuild" || name.contains("Resources")) {
        dependsOn(":contract:generateLocals")
    }
}
