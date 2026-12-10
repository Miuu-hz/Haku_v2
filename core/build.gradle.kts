plugins {
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.android.library)
}

kotlin {
  applyDefaultHierarchyTemplate()
  androidTarget { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
  // Host target: runs the SQLite tests without an emulator (sqlite-bundled ships desktop natives).
  jvm()
  iosArm64()
  iosSimulatorArm64()

  sourceSets {
    commonMain.dependencies {
      implementation(libs.kotlinx.coroutines.core)
      implementation(libs.okio)
      api(libs.androidx.sqlite)
    }
    val jvmCommonMain by creating {
      dependsOn(commonMain.get())
      dependencies {
        implementation(libs.bcprov.jdk18on)
      }
    }
    jvmMain {
      dependsOn(jvmCommonMain)
    }
    androidMain {
      dependsOn(jvmCommonMain)
    }
    jvmTest.dependencies {
      implementation(libs.androidx.sqlite.bundled)
    }
    commonTest.dependencies {
      implementation(kotlin("test"))
      implementation(libs.kotlinx.coroutines.test)
      implementation(libs.okio.fakefilesystem)
    }
  }
}

android {
  namespace = "com.bbpillow.haku.core"
  compileSdk = 36
  defaultConfig { minSdk = 31 }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}
