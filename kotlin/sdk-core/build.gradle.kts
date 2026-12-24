dependencies {
    // JSONValue converts to and from JsonElement in its public API.
    "api"("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    "testImplementation"("junit:junit:4.13.2")
}

// The files the Swift SDK wrote; see Tools/ContractFixtures.
extensions.configure<SourceSetContainer> {
    named("test") { resources.srcDir(rootProject.file("../contract-fixtures")) }
}
