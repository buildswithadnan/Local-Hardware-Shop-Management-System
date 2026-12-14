import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.android.kmp.library)
  alias(libs.plugins.compose.multiplatform)
  alias(libs.plugins.kotlin.compose)
}

kotlin {
  android {
    namespace = "com.thsms.shared.ui"
    compileSdk = 36
    minSdk = 24
    compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
  }

  jvm("desktop") {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
  }

  sourceSets {
    commonMain.dependencies {
      implementation(project(":shared:core"))
      implementation(project(":shared:domain"))
      implementation(project(":shared:business"))
      implementation(compose.runtime)
      implementation(compose.foundation)
      implementation(compose.material3)
      implementation(compose.ui)
      implementation(compose.materialIconsExtended)
      implementation(libs.kotlinx.coroutines.core)
      implementation(libs.koin.core)
      implementation(libs.koin.compose)
    }
    androidMain.dependencies {
      implementation(libs.androidx.activity.compose)
      implementation(libs.coil.compose)
    }
    val desktopMain by getting {
      dependencies {
        implementation(compose.desktop.currentOs)
      }
    }
    commonTest.dependencies {
      implementation(kotlin("test"))
    }
  }
}
