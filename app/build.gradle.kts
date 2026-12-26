import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.ezhou.rotblock"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.ezhou.rotblock"
        minSdk = 29
        // Play rejects new apps and updates targeting below 36 from 31 Aug 2026.
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release {
            // Minify off: the accessibility service and Room entities are reflection-adjacent,
            // and this is a sideloaded personal build where size does not matter.
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            // No applicationId suffix. The accessibility grant and the ADB appops setup are tied
            // to the package name, and re-granting them on every flavour switch is pure friction.
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    lint {
        // The interface is English only, and the readouts are assembled from measured values.
        disable += "SetTextI18n"
    }

    ksp {
        arg("room.schemaLocation", "$projectDir/schemas")
    }

    testOptions {
        // So a debug `Log.d` cannot be the reason a piece of pure logic is untestable. The android.jar
        // on the unit-test classpath is a stub whose every method throws, which makes an unrelated
        // trace line inside an otherwise Android-free class fail the test that exercises it -- and the
        // alternative, wrapping production logging in runCatching, puts test scaffolding on the
        // enforcement path and reads as if Log.d were something that can fail in the field.
        //
        // A no-op is the right answer for Log specifically. Where a stub needs to actually *behave*,
        // this flag is not enough and the fix is a real implementation on the test classpath -- see
        // the org.json dependency below, which exists for exactly that reason.
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.activity:activity-compose:1.13.0")

    implementation(platform("androidx.compose:compose-bom:2026.08.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")

    implementation("androidx.datastore:datastore-preferences:1.2.1")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    // Android's org.json is a build-time stub that throws on every call in a plain JVM unit
    // test; this pulls in a real implementation for ExportTest.
    testImplementation("org.json:json:20260814")
}
