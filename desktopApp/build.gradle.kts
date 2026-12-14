import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.kotlin.jvm)
  alias(libs.plugins.compose.multiplatform)
  alias(libs.plugins.kotlin.compose)
}

java {
  sourceCompatibility = JavaVersion.VERSION_11
  targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
  compilerOptions {
    jvmTarget.set(JvmTarget.JVM_11)
  }
}

dependencies {
  implementation(project(":shared:core"))
  implementation(project(":shared:domain"))
  implementation(project(":shared:database"))
  implementation(project(":shared:data"))
  implementation(project(":shared:business"))
  implementation(project(":shared:ui"))
  implementation(compose.desktop.currentOs)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.coroutines.swing)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.ktor.client.core)
  implementation(libs.ktor.client.cio)
  implementation(libs.koin.core)

  testImplementation(kotlin("test"))
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.sqldelight.sqlite.driver)
}

compose.desktop {
  application {
    mainClass = "com.thsms.desktop.MainKt"

    nativeDistributions {
      targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Deb)
      packageName = "THSMS"
      packageVersion = "1.0.0"
      description = "THSMS Store & Team Management"
      vendor = "THSMS"

      windows {
        menuGroup = "THSMS"
        upgradeUuid = "9D5E4C32-7B68-4A51-9F1E-2C3D4E5F6A7B"
      }
    }
  }
}
