plugins {
    id(MyPlugins.kotlin)
    id(Plugins.Kotlin.serialization)
}

// MyIDM: phone / LAN remote control server (D-036). Separate from integration:server, which stays on 127.0.0.1.
dependencies {
    implementation(libs.kotlin.coroutines.core)
    implementation(libs.kotlin.serialization.json)
    implementation(libs.ktor.server.cio)
    testImplementation(kotlin("test"))
}
