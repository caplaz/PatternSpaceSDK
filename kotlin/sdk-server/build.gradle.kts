dependencies {
    // Both appear in the public API: SDK models, and the server's CoroutineScope.
    "api"(project(":sdk-core"))
    "api"("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    "testImplementation"(project(":sdk-client"))
    "testImplementation"("junit:junit:4.13.2")
    "testImplementation"("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

// Tools/interop.sh starts the test classes with plain Java.
tasks.register("interopClasspath") {
    val classpath = project.the<SourceSetContainer>()["test"].runtimeClasspath
    dependsOn(classpath)
    doLast { println(classpath.asPath) }
}
