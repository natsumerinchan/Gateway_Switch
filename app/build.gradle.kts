import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

fun gitOutput(vararg args: String): String? = runCatching {
  val execOutput = providers.exec {
    workingDir = rootDir
    commandLine("git", *args)
    isIgnoreExitValue = true
  }
  if (execOutput.result.get().exitValue == 0) {
    execOutput.standardOutput.asText.get().trim().takeIf { it.isNotEmpty() }
  } else {
    null
  }
}.getOrNull()

val gitCommitCount: Int = gitOutput("rev-list", "--count", "HEAD")
  ?.toIntOrNull()
  ?.takeIf { it > 0 } ?: 1

val mainBranchRef: String? = listOf("main", "origin/main", "master", "origin/master", "HEAD")
  .firstOrNull { ref -> gitOutput("rev-list", "--count", ref)?.toIntOrNull()?.let { it > 0 } == true }

val gitMainBranchCommitCount: Int = mainBranchRef
  ?.let { ref -> gitOutput("rev-list", "--count", ref)?.toIntOrNull()?.takeIf { it > 0 } }
  ?: 51

val contributorLogins: Map<String, String> = mainBranchRef
  ?.let { ref ->
    val noreplyRegex = Regex("""^(?:\d+\+)?([A-Za-z0-9-]+)@users\.noreply\.github\.com$""", RegexOption.IGNORE_CASE)
    val found = mutableMapOf<String, String>()
    gitOutput("log", "--format=%aN%x09%aE", ref)
      ?.lineSequence()
      ?.forEach { line ->
        val tabIdx = line.indexOf('\t')
        if (tabIdx <= 0) return@forEach
        val name = line.substring(0, tabIdx).trim()
        val email = line.substring(tabIdx + 1).trim()
        if (name.isEmpty() || found.containsKey(name)) return@forEach
        val login = noreplyRegex.matchEntire(email)?.groupValues?.get(1)
          ?: if (name.equals("Celica Sylphil", ignoreCase = true) || name.equals("natsumerinchan", ignoreCase = true)) {
            "natsumerinchan"
          } else {
            null
          }
        if (login != null) found[name] = login
      }
    found
  }
  ?: emptyMap()

val gitContributorsRaw: List<Triple<String, Int, String>> = mainBranchRef
  ?.let { ref ->
    gitOutput("shortlog", "-sn", ref)
      ?.lineSequence()
      ?.mapNotNull { line ->
        val match = Regex("""^\s*(\d+)\s+(.+?)\s*$""").matchEntire(line) ?: return@mapNotNull null
        val count = match.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
        val name = match.groupValues[2].trim()
        if (name.isEmpty()) return@mapNotNull null
        val login = contributorLogins[name]
          ?: if (name.equals("Celica Sylphil", ignoreCase = true) || name.equals("natsumerinchan", ignoreCase = true)) {
            "natsumerinchan"
          } else {
            ""
          }
        Triple(name, count, login)
      }
      ?.toList()
  }
  ?.takeIf { it.isNotEmpty() }
  ?: listOf(Triple("Celica Sylphil", gitMainBranchCommitCount, "natsumerinchan"))

val contributorsBuildConfigLiteral: String = gitContributorsRaw
  .joinToString("\n") { (name, count, login) ->
    val safeName = name.replace("\t", " ").replace("\n", " ").replace("\r", " ")
    val safeLogin = login.replace("\t", "").replace("\n", "").replace("\r", "")
    "$safeName\t$count\t$safeLogin"
  }
  .replace("\\", "\\\\")
  .replace("\"", "\\\"")
  .replace("\t", "\\t")
  .replace("\n", "\\n")

val gitExactTag: String? = gitOutput("describe", "--tags", "--exact-match", "HEAD")
val gitLatestTag: String? = gitExactTag ?: gitOutput("describe", "--tags", "--abbrev=0", "HEAD")
val gitShortHash: String? = gitOutput("rev-parse", "--short=7", "HEAD")

val computedVersionName: String = when {
  gitExactTag != null -> gitExactTag
  gitLatestTag != null && gitShortHash != null -> "$gitLatestTag-$gitShortHash"
  gitLatestTag != null -> gitLatestTag
  gitShortHash != null -> "1.0.$gitCommitCount-$gitShortHash"
  else -> "1.0.$gitCommitCount"
}

android {
  namespace = "com.example"
  compileSdk { version = release(37) { minorApiLevel = 0 } }

  defaultConfig {
    applicationId = "com.aistudio.gatewayswitch.rkpwzm"
    minSdk = 24
    targetSdk = 37
    versionCode = gitCommitCount
    versionName = computedVersionName
    buildConfigField("int", "MAIN_BRANCH_COMMIT_COUNT", "$gitMainBranchCommitCount")
    buildConfigField("String", "BUILD_CONTRIBUTORS", "\"$contributorsBuildConfigLiteral\"")

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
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
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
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
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  // implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // Uncomment to use Firestore:
  // implementation(libs.firebase.firestore)

  // Uncomment ALL FOUR of the following dependencies together to use Firebase Auth and Google
  // Sign-In via Credential Manager:
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  // implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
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
