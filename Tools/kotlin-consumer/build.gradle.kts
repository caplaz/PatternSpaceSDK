plugins {
    id("org.jetbrains.kotlin.jvm") version "2.0.21"
    application
}

kotlin { jvmToolchain(21) }

// The models are not named. They must arrive with the others.
dependencies {
    val sdkVersion = providers.gradleProperty("sdkVersion").get()
    implementation("com.caplaz.patternspace:sdk-server:$sdkVersion")
    implementation("com.caplaz.patternspace:sdk-client:$sdkVersion")
}

application { mainClass.set("MainKt") }
