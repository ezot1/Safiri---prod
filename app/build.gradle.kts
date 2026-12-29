import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.time.Duration

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.safiri.axrtqp"
    minSdk = 24
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    val dotEnvFile = rootProject.file(".env")
    val dotEnvValues: Map<String, String> = if (dotEnvFile.exists()) {
      dotEnvFile.readLines()
        .asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains("=") }
        .associate { line ->
          val idx = line.indexOf('=')
          val k = line.substring(0, idx).trim()
          val v = line.substring(idx + 1).trim().removeSurrounding("\"").removeSurrounding("'")
          k to v
        }
    } else {
      emptyMap()
    }
    fun resolveSecret(vararg keys: String): String {
      for (key in keys) {
        val envVal = System.getenv(key)?.trim().orEmpty()
        if (envVal.isNotEmpty()) return envVal
        val fileVal = dotEnvValues[key]?.trim().orEmpty()
        if (fileVal.isNotEmpty()) return fileVal
      }
      return ""
    }

    val googleMapsApiKey = resolveSecret("GOOGLE_MAPS_API_KEY")
    val escapedGoogleMapsApiKey = googleMapsApiKey
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
    buildConfigField("String", "GOOGLE_MAPS_API_KEY", "\"$escapedGoogleMapsApiKey\"")
    manifestPlaceholders["GOOGLE_MAPS_API_KEY"] =
        googleMapsApiKey.ifBlank { "YOUR_GOOGLE_MAPS_API_KEY" }

    val supabaseUrl = resolveSecret("SUPABASE_URL", "NEXT_PUBLIC_SUPABASE_URL")
    val escapedSupabaseUrl = supabaseUrl.replace("\\", "\\\\").replace("\"", "\\\"")
    buildConfigField("String", "SUPABASE_URL", "\"$escapedSupabaseUrl\"")

    val supabaseAnonKey = resolveSecret(
      "SUPABASE_ANON_KEY",
      "SUPABASE_PUBLISHABLE_KEY",
      "NEXT_PUBLIC_SUPABASE_ANON_KEY",
      "NEXT_PUBLIC_SUPABASE_PUBLISHABLE_KEY",
      "NEXT_PUBLIC_SUPABASE_PUBLISHABLE_DEFAULT_KEY"
    )
    val escapedSupabaseAnonKey = supabaseAnonKey.replace("\\", "\\\\").replace("\"", "\\\"")
    buildConfigField("String", "SUPABASE_ANON_KEY", "\"$escapedSupabaseAnonKey\"")

    val supabaseStorageBucket = resolveSecret("SUPABASE_STORAGE_BUCKET").ifBlank { "safiri-storage" }
    val escapedSupabaseBucket = supabaseStorageBucket.replace("\\", "\\\\").replace("\"", "\\\"")
    buildConfigField("String", "SUPABASE_STORAGE_BUCKET", "\"$escapedSupabaseBucket\"")
  }

  signingConfigs {
    val releaseKeystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
    val releaseKeystoreFile = file(releaseKeystorePath)
    val hasReleaseKeystore = releaseKeystoreFile.exists() && !System.getenv("STORE_PASSWORD").isNullOrEmpty()

    create("release") {
      if (hasReleaseKeystore) {
        storeFile = releaseKeystoreFile
        storePassword = System.getenv("STORE_PASSWORD")
        keyAlias = System.getenv("KEY_ALIAS") ?: "upload"
        keyPassword = System.getenv("KEY_PASSWORD") ?: System.getenv("STORE_PASSWORD")
      }
    }
    create("debugConfig") {
      val debugFile = file("${rootDir}/debug.keystore")
      if (debugFile.exists()) {
        storeFile = debugFile
        storePassword = "android"
        keyAlias = "androiddebugkey"
        keyPassword = "android"
      }
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      val releaseKeystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      val releaseKeystoreFile = file(releaseKeystorePath)
      if (releaseKeystoreFile.exists() && !System.getenv("STORE_PASSWORD").isNullOrEmpty()) {
        signingConfig = signingConfigs.getByName("release")
      } else {
        // Fallback to debug configuration for local building/testing
        signingConfig = signingConfigs.getByName("debugConfig")
      }
    }
    debug { signingConfig = signingConfigs.getByName("debugConfig") }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  implementation(libs.firebase.ai)
  implementation(libs.firebase.firestore)
  implementation("com.google.firebase:firebase-messaging")
  implementation("com.google.android.gms:play-services-maps:19.2.0")
  implementation(libs.firebase.functions.android)

  // Firebase Auth with Google Sign-In requires all of the following to be uncommented together.
  // If you are using Firebase Auth with other providers (e.g. Email/Password), you may only need
  // firebase-auth.
  implementation(libs.firebase.auth)
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play.services)
  implementation(libs.googleid)
  releaseImplementation(libs.firebase.appcheck.recaptcha)
  debugImplementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.2")
  implementation("androidx.work:work-runtime-ktx:2.10.1")
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}

tasks.withType<Test> {
  failFast = true
  timeout.set(Duration.ofMinutes(2))
  testLogging {
    events("passed", "failed", "skipped")
  }
}

gradle.taskGraph.whenReady {
  val runningReleasePackaging = allTasks.any { task ->
    task.project == project && (
      task.name.equals("packageRelease", ignoreCase = true) ||
      task.name.equals("signReleaseBundle", ignoreCase = true) ||
      task.name.equals("bundleRelease", ignoreCase = true) ||
      task.name.equals("assembleRelease", ignoreCase = true)
    )
  }
  if (runningReleasePackaging) {
    val releaseKeystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
    val releaseKeystoreFile = file(releaseKeystorePath)
    val storePassword = System.getenv("STORE_PASSWORD").orEmpty()
    val keyAlias = System.getenv("KEY_ALIAS").orEmpty()
    val keyPassword = System.getenv("KEY_PASSWORD").orEmpty()
    val hasReleaseSigning = releaseKeystoreFile.exists() && storePassword.isNotEmpty()
    val isStrictReleaseSigning = project.hasProperty("requireReleaseSigning") ||
        System.getenv("GITHUB_ACTIONS").equals("true", ignoreCase = true)

    if (!hasReleaseSigning) {
      if (isStrictReleaseSigning) {
        throw GradleException(
          "Release upload keystore secrets are missing (KEYSTORE_PATH/my-upload-key.jks and STORE_PASSWORD required). " +
          "Aborting strict release build."
        )
      } else {
        logger.warn(
          "WARNING: Release keystore not configured ($releaseKeystorePath); " +
          "using local debugConfig fallback. Do not upload fallback-signed artifacts to Play Store."
        )
      }
    } else if (isStrictReleaseSigning && (keyAlias.isEmpty() || keyPassword.isEmpty())) {
      throw GradleException(
        "Release signing requires KEY_ALIAS and KEY_PASSWORD when strict CI release signing is enabled."
      )
    }
  }
}
