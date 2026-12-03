import groovy.json.JsonSlurper

// Valitaan nykyiselle Gradlelle jo paikallisesti saatavilla oleva Kotlin-kääntäjä.
// AGP:n sisäinen Kotlin-tuki käyttää tätä versiota ilman kotlin-android-lisäosaa.
buildscript {
    repositories { google(); mavenCentral() }
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21") }
}

plugins { id("com.android.application") version "9.5.3" apply false }

// Myös suora Gradle-kutsu ohjaa moduulien tulokset keskitetyn asetuksen ulkopuuhun.
val paths = JsonSlurper().parse(file("tools/paths.json")) as Map<*, *>
val outputRoot = file(paths["buildRoot"].toString())
allprojects {
    layout.buildDirectory.set(File(outputRoot, "current/" + if (path == ":") "root" else path.trim(':').replace(':', '/')))
}
