import java.security.MessageDigest
plugins { alias(libs.plugins.android.application) }
android {
  namespace = "com.starai.motionlab"
  compileSdk { version = release(37) }
  defaultConfig {
    applicationId = "com.starai.motionlab.v45"
    minSdk = 24
    targetSdk = 36
    versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.takeIf { it > 0 } ?: 1
    versionName = "4.5-native.1"
  }
  buildTypes { debug { isDebuggable = false } }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/motion-assets"))
}
val parts = fileTree("asset-parts") { include("motion.part-*") }
val assembled = layout.buildDirectory.file("generated/motion-assets/motion.zip")
val prepareMotionAssets by tasks.registering {
  inputs.files(parts)
  outputs.file(assembled)
  doLast {
    val files = parts.files.sortedBy { it.name }
    require(files.isNotEmpty()) { "Motion asset parts missing" }
    val dest = assembled.get().asFile
    dest.parentFile.mkdirs()
    dest.outputStream().use { out -> files.forEach { it.inputStream().use { input -> input.copyTo(out) } } }
    val digest = MessageDigest.getInstance("SHA-256")
    dest.inputStream().use { input ->
      val buffer = ByteArray(65536)
      while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        digest.update(buffer, 0, n)
      }
    }
    val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    require(hash == file("asset-parts/motion.sha256").readText().trim()) { "Motion asset integrity mismatch" }
  }
}
tasks.named("preBuild").configure { dependsOn(prepareMotionAssets) }
