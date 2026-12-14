import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.android.kmp.library)
  alias(libs.plugins.sqldelight)
}

kotlin {
  android {
    namespace = "com.thsms.shared.database"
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
      implementation(libs.kotlinx.coroutines.core)
      implementation(libs.kotlinx.serialization.json)
      implementation(libs.sqldelight.runtime)
      implementation(libs.sqldelight.coroutines.extensions)
    }
    androidMain.dependencies {
      implementation(libs.sqldelight.android.driver)
    }
    val desktopMain by getting {
      dependencies {
        implementation(libs.sqldelight.sqlite.driver)
      }
    }
    commonTest.dependencies {
      implementation(kotlin("test"))
      implementation(libs.kotlinx.coroutines.test)
    }
    val desktopTest by getting {
      dependencies {
        implementation(libs.sqldelight.sqlite.driver)
      }
    }
  }
}

sqldelight {
  databases {
    create("ThsmsDatabase") {
      packageName.set("com.thsms.shared.database.sqldelight")
    }
  }
}
