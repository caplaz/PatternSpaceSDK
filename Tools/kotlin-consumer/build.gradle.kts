plugins {
    id("org.jetbrains.kotlin.jvm") version "2.0.21"
    application
}

kotlin { jvmToolchain(21) }

// Only the server is named. The models must arrive with it.
dependencies {
    implementation("com.caplaz.patternspace:sdk-server:${providers.gradleProperty("sdkVersion").get()}")
}

application { mainClass.set("MainKt") }
