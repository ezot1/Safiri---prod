import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.time.Duration

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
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
    create("release") {
      storeFile = releaseKeystoreFile
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = System.getenv("KEY_ALIAS")
      keyPassword = System.getenv("KEY_PASSWORD")
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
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
  // implementation(libs.firebase.messaging)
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

// Validate before packaging, while keeping CI compilation independent of signing keys.
val validateReleaseInputs = tasks.register("validateReleaseInputs") {
  val keystore = file(System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks")
  val firebaseConfig = file("google-services.json")
  val signingConfigured = listOf("STORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD")
    .all { !System.getenv(it).isNullOrBlank() }
  doLast {
    check(keystore.isFile && signingConfigured) {
      "Provide the release keystore, STORE_PASSWORD, KEY_ALIAS and KEY_PASSWORD."
    }
    check(firebaseConfig.isFile) { "Release requires app/google-services.json." }
  }
}

tasks.configureEach {
  if (name in setOf("packageRelease", "packageReleaseBundle", "signReleaseBundle",
                    "bundleRelease", "assembleRelease")) {
    dependsOn(validateReleaseInputs)
  }
}
