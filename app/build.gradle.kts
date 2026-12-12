import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.HrshD1eux.Lock"
    compileSdk = 35

    // Load version properties dynamically
    val versionPropsFile = rootProject.file("version.properties")
    val versionProps = Properties()
    if (versionPropsFile.exists()) {
        versionProps.load(versionPropsFile.inputStream())
    }
    val vCode = versionProps.getProperty("versionCode", "2").toInt()
    val vName = versionProps.getProperty("versionName", "1.0.1")

    defaultConfig {
        applicationId = "com.HrshD1eux.Lock"
        minSdk = 24
        targetSdk = 35
        versionCode = vCode
        versionName = vName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val keystorePropertiesFile = rootProject.file("keystore.properties")
            if (keystorePropertiesFile.exists()) {
                val properties = Properties()
                properties.load(keystorePropertiesFile.inputStream())
                storeFile = rootProject.file(properties.getProperty("storeFile"))
                storePassword = properties.getProperty("storePassword")
                keyAlias = properties.getProperty("keyAlias")
                keyPassword = properties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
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
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.9.0")
    implementation("androidx.datastore:datastore-preferences:1.0.0")

    testImplementation("junit:junit:4.13.2")
}

tasks.register("incrementVersion") {
    doLast {
        val propsFile = rootProject.file("version.properties")
        val props = Properties()
        if (propsFile.exists()) {
            props.load(propsFile.inputStream())
            val currentCode = props.getProperty("versionCode", "2").toInt()
            val currentName = props.getProperty("versionName", "1.0.1")
            
            val nextCode = currentCode + 1
            val parts = currentName.split(".")
            val nextName = if (parts.size >= 3) {
                val patch = parts[2].toInt() + 1
                "${parts[0]}.${parts[1]}.$patch"
            } else {
                "$currentName.1"
            }
            
            props["versionCode"] = nextCode.toString()
            props["versionName"] = nextName
            props.store(propsFile.outputStream(), "Auto-incremented on Release Build")
            println("Version auto-incremented to Code: $nextCode, Name: $nextName")
        }
    }
}

val skipVersionBump = project.hasProperty("skipVersionBump")
tasks.configureEach {
    if (!skipVersionBump && (name.startsWith("assembleRelease") || name.startsWith("bundleRelease"))) {
        dependsOn("incrementVersion")
    }
}
