// HUNTTER CORE: protocolo HUNTTER em Kotlin puro (sem Android), testavel no computador.
plugins {
    id("org.jetbrains.kotlin.jvm")
}

dependencies {
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}
