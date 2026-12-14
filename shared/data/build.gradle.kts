import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.android.kmp.library)
  alias(libs.plugins.kotlin.serialization)
}

kotlin {
  android {
    namespace = "com.thsms.shared.data"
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
      implementation(project(":shared:database"))
      implementation(libs.kotlinx.coroutines.core)
      implementation(libs.kotlinx.serialization.json)
      api(libs.ktor.client.core)
      implementation(libs.ktor.client.content.negotiation)
      implementation(libs.ktor.serialization.kotlinx.json)
      implementation(libs.ktor.client.logging)
    }
    androidMain.dependencies {
      implementation(libs.ktor.client.okhttp)
    }
    val desktopMain by getting {
      dependencies {
        implementation(libs.ktor.client.cio)
      }
    }
    commonTest.dependencies {
      implementation(kotlin("test"))
      implementation(libs.kotlinx.coroutines.test)
      implementation(libs.ktor.client.mock)
    }
  }
}
