plugins { alias(libs.plugins.android.application) }
android {
  namespace = "com.starai.motionlab"
  compileSdk { version = release(37) }
  defaultConfig {
    applicationId = "com.starai.motionlab.v471"
    minSdk = 24
    targetSdk = 36
    versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.takeIf { it > 0 } ?: 1
    versionName = "4.7.1-native.1"
  }
  buildTypes { debug { isDebuggable = false } }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
}
