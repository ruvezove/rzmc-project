import java.io.File

plugins {
    java
}

group = "org.rzmc.playit"
version = "0.16-SNAPSHOT"

providers.gradleProperty("rzmcBuildDir").orNull?.let { layout.buildDirectory.set(file(it)) }

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

val apiJar = providers.gradleProperty("rzmcApiJar")
val coreJar = providers.gradleProperty("rzmcCoreJar")
val dependencyPaths = providers.gradleProperty("rzmcApiDeps").orElse("").map { path ->
    path.split(File.pathSeparator).filter { it.isNotBlank() }
}

dependencies {
    // The API class identity belongs to RZMC core. Do not bundle/shade either dependency.
    compileOnly(files(apiJar, coreJar))
    compileOnly(files(dependencyPaths))
    testImplementation(files(apiJar, coreJar))
    testImplementation(files(dependencyPaths))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(25)
}

tasks.register<JavaExec>("statusRegression") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("org.rzmc.playit.StatusRegression")
}

tasks.register<JavaExec>("transportRegression") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("org.rzmc.playit.internal.TransportRegression")
}
