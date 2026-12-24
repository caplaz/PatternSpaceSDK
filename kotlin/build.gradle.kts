import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.0.21" apply false
}

// The publishing workflow passes -PsdkVersion. Local builds are never a release.
val sdkVersion = providers.gradleProperty("sdkVersion").getOrElse("0.0.0-local")

val descriptions = mapOf(
    "sdk-core" to "Models, JSON-RPC envelopes and events for PatternSpace Link",
    "sdk-server" to "PatternSpace Link server for JVM and Android hosts",
    "sdk-client" to "PatternSpace Link client for JVM and Android apps",
)

subprojects {
    group = "com.caplaz.patternspace"
    version = sdkVersion

    apply(plugin = "org.jetbrains.kotlin.jvm")
    apply(plugin = "org.jetbrains.kotlin.plugin.serialization")
    apply(plugin = "maven-publish")

    extensions.configure<JavaPluginExtension> {
        toolchain { languageVersion.set(JavaLanguageVersion.of(21)) }
        withSourcesJar()
    }

    // Build with JDK 21 but emit Java 17 bytecode, which Android toolchains accept.
    extensions.configure<KotlinJvmProjectExtension> {
        explicitApi()
        compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
        // Also refuse library calls that Java 17 does not have.
        compilerOptions.freeCompilerArgs.add("-Xjdk-release=17")
        // The modules may use each other's internals. Apps that try get an error.
        compilerOptions.optIn.add("com.patternspace.sdk.core.InternalPatternSpaceApi")
    }
    tasks.withType<JavaCompile>().configureEach { options.release.set(17) }

    // Identical input gives identical archives, so a release can be compared by checksum.
    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
    tasks.withType<Jar>().configureEach {
        from(rootProject.file("../LICENSE")) { into("META-INF") }
        from(rootProject.file("../NOTICE")) { into("META-INF") }
    }

    extensions.configure<PublishingExtension> {
        publications.create<MavenPublication>("maven") {
            from(components["java"])
            pom {
                name.set("PatternSpace SDK: ${project.name}")
                description.set(descriptions.getValue(project.name))
                url.set("https://github.com/caplaz/PatternSpaceSDK")
                licenses {
                    license {
                        name.set("Apache-2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                    }
                }
                scm { url.set("https://github.com/caplaz/PatternSpaceSDK") }
            }
        }
        repositories {
            maven {
                name = "GitHubPackages"
                url = uri("https://maven.pkg.github.com/caplaz/PatternSpaceSDK")
                credentials {
                    username = System.getenv("GITHUB_ACTOR")
                    password = System.getenv("GITHUB_TOKEN")
                }
            }
        }
    }
}
