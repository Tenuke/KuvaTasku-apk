import groovy.json.JsonSlurper

plugins { id("com.android.application") }
val paths = JsonSlurper().parse(rootProject.file("tools/paths.json")) as Map<*, *>
val oneDrive = JsonSlurper().parse(rootProject.file("tools/onedrive.json")) as Map<*, *>
val oneDriveClientId = oneDrive["clientId"] as String
val releaseSecrets = listOf("STORE_FILE", "STORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD")
    .associateWith { System.getenv("KUVATASKU_RELEASE_$it") }
val validateReleaseSigning = {
    require(releaseSecrets.values.all { !it.isNullOrBlank() }) {
        "Release requires explicit KUVATASKU_RELEASE_* settings; run tools/package.ps1."
    }
    val keyPath = file(releaseSecrets.getValue("STORE_FILE")!!).canonicalFile
    require(!keyPath.toPath().startsWith(rootProject.projectDir.canonicalFile.toPath())) {
        "Release keystore must be outside the source tree."
    }
    require(keyPath.isFile) { "Release keystore missing." }
}
if (gradle.startParameter.taskNames.any { it.contains("release", ignoreCase = true) }) {
    validateReleaseSigning()
}
// Myös assemble/build-yleistehtävät ja lyhennetyt tehtävänimet tarkistetaan.
tasks.configureEach {
    if (name == "preReleaseBuild") { doFirst { validateReleaseSigning() } }
}
require(oneDriveClientId.isEmpty() || oneDriveClientId.matches(Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")))

android {
    namespace = "fi.kuvatasku"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    buildToolsVersion = "37.0.0"
    defaultConfig {
        applicationId = "fi.kuvatasku"
        minSdk = 33
        targetSdk = 37
        versionCode = 52
        versionName = "1.22"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "ONEDRIVE_CLIENT_ID", "\"$oneDriveClientId\"")
        // Henkilökohtaisen OneDriven If-Match ja saman ID:n päivitys varmennettu
        // erillisellä keinotekoisella tiedostolla (OneDriveUiTest probe, 29.11.2026).
        buildConfigField("boolean", "CLOUD_WRITES_VERIFIED", "true")
    }
    // KTX-kirjoitusasusuositus ei ole toiminnallinen vika. Säilytä erityisesti
    // palautettavan tallennuksen eksplisiittiset transaktiot tässä korjauksessa.
    lint { disable += "UseKtx" }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Debug-avain on pysyvä paikallinen työkalu, ei poistettava koontitulos.
    signingConfigs.getByName("debug") {
        storeFile = file("${paths["toolsRoot"]}/android-user/debug.keystore")
    }
    signingConfigs.create("distribution") {
        if (releaseSecrets.values.all { !it.isNullOrBlank() }) {
            storeFile = file(releaseSecrets.getValue("STORE_FILE")!!)
            storePassword = releaseSecrets.getValue("STORE_PASSWORD")
            keyAlias = releaseSecrets.getValue("KEY_ALIAS")
            keyPassword = releaseSecrets.getValue("KEY_PASSWORD")
        }
    }
    buildTypes.getByName("release") {
        isDebuggable = false
        signingConfig = signingConfigs.getByName("distribution")
    }
}

// Resolved dependency versions are committed for repeatable debug/test builds.
dependencyLocking { lockAllConfigurations() }

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("com.microsoft.identity.client:msal:8.7.0")
    implementation("androidx.core:core:1.19.1")
    // MSAL brings an old lifecycle lint checker incompatible with AGP 9.5.
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    // Testipaketti käyttää sovelluksen kanssa samoja MSAL:n mukana ratkaistuja
    // coroutine- ja lifecycle-versioita (AGP:n consistent resolution).
    implementation("androidx.annotation:annotation:1.11.0")
}
