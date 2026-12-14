import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.android.kmp.library)
}

kotlin {
  android {
    namespace = "com.thsms.shared.business"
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
      implementation(project(":shared:data"))
      implementation(libs.kotlinx.coroutines.core)
      implementation(libs.kotlinx.serialization.json)
      implementation(libs.koin.core)
    }
    commonTest.dependencies {
      implementation(kotlin("test"))
      implementation(libs.kotlinx.coroutines.test)
      implementation(libs.koin.test)
    }
    val desktopTest by getting {
      dependencies {
        implementation(libs.sqldelight.sqlite.driver)
      }
    }
  }
}
