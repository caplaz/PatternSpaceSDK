// A separate project that uses the published packages the way another developer would.
//   -PsdkVersion=<version>   required
//   -PsdkRepo=<path>         optional: read a local Maven folder instead of GitHub Packages
pluginManagement {
    repositories { gradlePluginPortal(); mavenCentral() }
}
val sdkRepo = providers.gradleProperty("sdkRepo").orNull
dependencyResolutionManagement {
    repositories {
        exclusiveContent {
            forRepository {
                if (sdkRepo != null) {
                    maven { url = uri(file(sdkRepo)) }
                } else {
                    maven {
                        url = uri("https://maven.pkg.github.com/caplaz/PatternSpaceSDK")
                        credentials {
                            username = System.getenv("GITHUB_ACTOR")
                            password = System.getenv("GITHUB_TOKEN")
                        }
                    }
                }
            }
            filter { includeGroup("com.caplaz.patternspace") }
        }
        mavenCentral()
    }
}
rootProject.name = "kotlin-consumer"
