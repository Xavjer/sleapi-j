plugins {
    java
}

// Root of the repository that contains the baseline build output (target/ folders).
val repoRoot: Directory = layout.projectDirectory.dir(providers.gradleProperty("sle.repoRoot").getOrElse(".."))
val sleVersion: String = providers.gradleProperty("sle.version").getOrElse("5.1.8")
val goldenRecord: String = providers.gradleProperty("golden.record").getOrElse("false")

repositories {
    mavenCentral()
}

// Interop counterpart (P0.6): yamcs/jsle, LGPL, test only and never shipped. It contains ASN.1 classes
// with the same names as the core's, so the peer program runs in its own JVM with this class path.
val jslePeer: SourceSet by sourceSets.creating

dependencies {
    // Baseline core bundle. Its nested lib/jasn1.jar is not usable on a plain classpath,
    // so the ASN.1 runtime comes from Maven Central in the exact same version.
    testImplementation(files(repoRoot.file("esa.sle.java.api.core/target/esa.sle.java.api.core-$sleVersion.jar")))
    testImplementation("com.beanit:jasn1:1.11.2")
    // ESA test harness (THApiexe), started in separate JVMs by the harness procedure tests
    testRuntimeOnly(files(repoRoot.file("esa.sle.java.api.core.test.harness/target/esa.sle.java.api.core.test.harness-$sleVersion.jar")))

    "jslePeerImplementation"("org.yamcs:jsle:1.1.2")

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(25)
    options.encoding = "UTF-8"
}

tasks.test {
    useJUnitPlatform()
    // End-to-end tests bind fixed loopback ports; keep everything in one JVM, one test at a time.
    maxParallelForks = 1
    systemProperty("golden.record", goldenRecord)
    systemProperty("golden.dir", layout.projectDirectory.dir("src/test/resources/golden").asFile.absolutePath)
    systemProperty("golden.actualDir", layout.buildDirectory.dir("golden-actual").get().asFile.absolutePath)
    // Harness procedures are opt-in (CI runs one control folder per job): -Pharness.folders=control-v5
    systemProperty("harness.folders", providers.gradleProperty("harness.folders").getOrElse(""))
    systemProperty("harness.procedures", repoRoot.dir("esa.sle.java.api.feature/test_procedures").asFile.absolutePath)
    systemProperty("harness.workDir", layout.buildDirectory.dir("harness-runs").get().asFile.absolutePath)
    val peerClasspath = jslePeer.runtimeClasspath
    inputs.files(peerClasspath).withPropertyName("jslePeerClasspath").withNormalizer(ClasspathNormalizer::class)
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Djsle.classpath=${peerClasspath.asPath}") })
    testLogging {
        events("failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// CI resolves everything once (job 'dependencies') and runs the test jobs with --offline.
tasks.register("resolveDependencies") {
    description = "Downloads every dependency of this build into the Gradle cache"
    val resolvable = configurations.matching { it.isCanBeResolved }
    doLast {
        resolvable.forEach { it.resolve() }
    }
}
