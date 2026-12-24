import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// HUNTTER CORE: protocolo HUNTTER em Kotlin puro (sem Android), testavel no computador.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget = JvmTarget.JVM_17 }
}

dependencies {
    implementation(libs.bouncycastle)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    testImplementation(kotlin("test"))
    testImplementation(libs.okhttp.mockwebserver)
}

tasks.test {
    useJUnitPlatform()
    maxParallelForks = 1 // o teste de sincronia mede tempo real
    testLogging { showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
