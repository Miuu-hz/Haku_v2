import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.android)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.compose.multiplatform)
}

android {
  namespace = "com.bbpillow.haku"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.bbpillow.haku"
    minSdk = 31
    targetSdk = 36
    versionCode = 11
    versionName = "0.0.11"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // Play upload key lives outside git, next to the repos: D:\code\Haku Project\haku-signing.properties.
  // ponytail: absent file = unsigned release, same as before
  val signingProps = rootProject.file("../haku-signing.properties")
  if (signingProps.exists()) {
    val p = Properties().apply { signingProps.inputStream().use { load(it) } }
    signingConfigs.create("upload") {
      storeFile = file(p.getProperty("storeFile"))
      storePassword = p.getProperty("storePassword")
      keyAlias = p.getProperty("keyAlias")
      keyPassword = p.getProperty("keyPassword")
    }
    buildTypes.getByName("release").signingConfig = signingConfigs.getByName("upload")
  }

  // BuildConfig.DEBUG gates logs that carry personal data (presence times, event ids) out of release builds
  buildFeatures { buildConfig = true }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

dependencies {
  implementation(libs.health.connect.client)
  implementation(libs.javascript.engine)
  implementation(project(":core"))
  implementation(project(":ui"))
  implementation(compose.material3)
  implementation(libs.androidx.activity.compose)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.litertlm.android)
  implementation(libs.androidx.sqlite.bundled)
  // LGPL-3.0 (developer accepted 2026-11-04): must be listed in the app's licence notice with a way to replace it
  implementation(libs.mapsforge.map.android)
  implementation(libs.mapsforge.map.reader)
  implementation(libs.mapsforge.themes)
  implementation(libs.androidsvg)
  // bcprov-jdk18on (already in the app) has the same classes as its bcprov-jdk15to18: keep one
  implementation(libs.pdfbox.android) { exclude(group = "org.bouncycastle", module = "bcprov-jdk15to18") }
  implementation(libs.sqlcipher.android) // D11: haku.db at rest
  implementation(libs.play.services.location)
  implementation(libs.okio)
  implementation(libs.androidx.biometric)
  implementation(libs.androidx.fragment)
  implementation(libs.androidx.work.runtime)
  implementation(libs.play.billing.ktx)
  implementation(libs.mcp.kotlin.sdk)
  implementation(libs.ktor.client.android)
  implementation(libs.ktor.client.core)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.mlkit.genai.prompt)
  testImplementation(kotlin("test-junit"))
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.ext.junit)
}

kotlin {
  compilerOptions {
    jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
  }
}
