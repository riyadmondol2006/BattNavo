plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// The release workflow passes the run number, so every push gets a higher versionCode.
val buildNumber = providers.environmentVariable("BUILD_NUMBER").orNull?.toIntOrNull() ?: 1
val keystorePath = providers.environmentVariable("KEYSTORE_FILE").orNull

android {
    namespace = "com.riyadm.BattNavo"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.riyadm.BattNavo"
        minSdk = 26
        targetSdk = 37
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        val repo = "riyadmondol2006/BattNavo"
        buildConfigField("String", "UPDATE_REPO", "\"$repo\"")
        // GitHub's API allows 60 anonymous requests an hour per address, which whole neighbourhoods share.
        // Plain downloads have no such limit, so every release carries this file; the API is the fallback.
        buildConfigField("String", "UPDATE_FILE", "\"https://github.com/$repo/releases/latest/download/latest.json\"")
        buildConfigField("String", "UPDATE_API", "\"https://api.github.com/repos/$repo/releases/latest\"")
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = providers.environmentVariable("KEYSTORE_PASSWORD").orNull
                keyAlias = providers.environmentVariable("KEY_ALIAS").orNull
                keyPassword = providers.environmentVariable("KEY_PASSWORD").orNull
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
                ?: signingConfigs.getByName("debug").takeIf { providers.gradleProperty("debugSign").isPresent }
        }
        debug {
            applicationIdSuffix = ".debug"
            // Lets the updater be tested against a local server: ./gradlew assembleDebug -PupdateApi=http://10.0.2.2:8000/latest.json
            providers.gradleProperty("updateApi").orNull?.let { buildConfigField("String", "UPDATE_FILE", "\"$it\"") }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    androidResources {
        generateLocaleConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
    dependenciesInfo {
        includeInApk = false
    }
    lint {
        warningsAsErrors = false
        abortOnError = true
        disable += setOf("MissingTranslation", "ModifierParameter", "ObsoleteSdkInt", "Typos", "LocalContextResourcesRead")
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.all { it.testLogging { showStandardStreams = true } }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.glance)
    implementation(libs.androidx.glance.material3)
    implementation(libs.androidx.lifecycle.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work)
    implementation(libs.compose.foundation)
    implementation(libs.compose.icons)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext)
    androidTestImplementation(libs.androidx.test.runner)
}
