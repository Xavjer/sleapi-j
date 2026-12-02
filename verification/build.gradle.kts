// Verification of the shipped jars (roadmap P0.3 to P0.7, P1.3): golden PDUs, end to end sessions,
// interop with yamcs/jsle, ESA's harness procedures, OSGi resolution and coverage. Part of the main
// build since P1.1b; the tests run on Java 25 against the jars the other projects build.
plugins {
    java
    jacoco
}

val goldenRecord: String = providers.gradleProperty("golden.record").getOrElse("false")

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

// Coverage (P0.7): the test JVM through the jacoco plugin, the harness JVMs through the agent jar
jacoco {
    toolVersion = libs.versions.jacoco.get()
}
val jacocoAgentRuntime = configurations.create("jacocoAgentRuntime") {
    isCanBeConsumed = false
}

// Interop counterpart (P0.6): jsle, LGPL, test only and never shipped; the fork Xavjer/jsle, which has the
// fixes of the defects these tests found (J1 to J7). It contains ASN.1 classes with the same names as the
// core's, so the peer program runs in its own JVM with this class path.
val jslePeer = sourceSets.create("jslePeer")

// The jars of the shipped projects themselves (not their dependencies), as consumers get them
fun shippedJars(name: String, vararg projects: String): Configuration = configurations.create(name) {
    isCanBeConsumed = false
    isTransitive = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
        attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL))
    }
    projects.forEach { dependencies.add(project.dependencies.project(it)) }
}
val shippedBundles = shippedJars(
    "shippedBundles",
    ":esa.sle.java.api.core", ":esa.sle.java.api.core.test.harness", ":esa.sle.java.api.si.config", ":esa.sle.java.api.osgi",
    ":esa.sle.java.api.client",
)
val coreJar = shippedJars("coreJar", ":esa.sle.java.api.core")

// OSGi framework side for OsgiBundlesTest (P1.3)
val osgiRuntime = configurations.create("osgiRuntime") {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    testImplementation(project(":esa.sle.java.api.core"))
    // Phase 4: the client API, tested against an in-JVM provider of the core
    testImplementation(project(":esa.sle.java.api.client"))
    // ESA test harness (THApiexe), started in separate JVMs by the harness procedure tests
    testRuntimeOnly(project(":esa.sle.java.api.core.test.harness"))

    // OSGi (P1.3): the bundles are installed into Equinox, with the DS API bundle and Felix SCR
    testImplementation(libs.equinox)
    osgiRuntime(libs.osgi.component)
    osgiRuntime(libs.felix.scr)
    osgiRuntime(libs.osgi.promise)
    osgiRuntime(libs.osgi.function)

    "jslePeerImplementation"(libs.jsle)
    "jslePeerImplementation"(libs.jsle.jasn1)
    "jslePeerImplementation"(libs.jsle.netty)
    jacocoAgentRuntime(variantOf(libs.jacoco.agent) { classifier("runtime") })

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

tasks.test {
    // the soak test runs for an hour, in its own task (P3.2)
    useJUnitPlatform { excludeTags("soak") }
    // End-to-end tests bind fixed loopback ports; keep everything in one JVM, one test at a time.
    maxParallelForks = 1
    // Transcripts print times in the default time zone; the goldens were recorded in UTC (CI). The
    // harness processes inherit TZ.
    systemProperty("user.timezone", "UTC")
    // warnings and errors only, shown with the test they belong to (testLogging below)
    systemProperty("java.util.logging.config.file",
                   layout.projectDirectory.file("src/test/resources/logging.properties").asFile.absolutePath)
    environment("TZ", "UTC")
    systemProperty("golden.record", goldenRecord)
    systemProperty("golden.dir", layout.projectDirectory.dir("src/test/resources/golden").asFile.absolutePath)
    systemProperty("golden.actualDir", layout.buildDirectory.dir("golden-actual").get().asFile.absolutePath)
    systemProperty("sle.version", project.version.toString())
    // Harness procedures are opt-in (CI runs one control folder per job): -Pharness.folders=control-v5
    val procedures = rootProject.layout.projectDirectory.dir("esa.sle.java.api.core.test.harness/procedures")
    inputs.dir(procedures).withPropertyName("harnessProcedures").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("harness.folders", providers.gradleProperty("harness.folders").getOrElse(""))
    systemProperty("harness.procedures", procedures.asFile.absolutePath)
    systemProperty("harness.workDir", layout.buildDirectory.dir("harness-runs").get().asFile.absolutePath)
    val bundles = files(shippedBundles)
    val frameworkBundles = files(osgiRuntime)
    inputs.files(bundles).withPropertyName("osgiBundles")
    inputs.files(frameworkBundles).withPropertyName("osgiRuntime")
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-Dosgi.bundles=${bundles.asPath}", "-Dosgi.runtime=${frameworkBundles.asPath}")
    })
    val peerClasspath = jslePeer.runtimeClasspath
    inputs.files(peerClasspath).withPropertyName("jslePeerClasspath").withNormalizer(ClasspathNormalizer::class)
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Djsle.classpath=${peerClasspath.asPath}") })
    // The agent slows the harness processes down enough to change the outcome of timing dependent
    // procedures, so harness coverage is opt-in (-Pcoverage.harness=true) and never used for goldens.
    if (providers.gradleProperty("coverage.harness").getOrElse("false") == "true") {
        val agent = files(jacocoAgentRuntime)
        val harnessExec = layout.buildDirectory.dir("jacoco/harness")
        inputs.files(agent).withPropertyName("jacocoAgent")
        jvmArgumentProviders.add(CommandLineArgumentProvider {
            listOf("-Djacoco.agent=${agent.singleFile}", "-Djacoco.harnessDir=${harnessExec.get().asFile}")
        })
    }
    testLogging {
        // 'started' shows which test a hanging run is in; standard output carries the thread dump
        // JUnit writes when a test times out
        events("started", "failed", "skipped", "standard_out", "standard_error")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// What the end-to-end tests and the soak test need of the settings of 'test'.
fun Test.sessionSettings(name: String) {
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    maxParallelForks = 1
    systemProperty("user.timezone", "UTC")
    environment("TZ", "UTC")
    systemProperty("java.util.logging.config.file",
                   layout.projectDirectory.file("src/test/resources/logging.properties").asFile.absolutePath)
    systemProperty("golden.record", "false")
    systemProperty("golden.dir", layout.projectDirectory.dir("src/test/resources/golden").asFile.absolutePath)
    systemProperty("golden.actualDir", layout.buildDirectory.dir("golden-actual-$name").get().asFile.absolutePath)
    testLogging {
        events("started", "failed", "skipped", "standard_out", "standard_error")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// P3.2: the end-to-end tests once more with every thread of the API a virtual thread
// (esa.sle.virtualThreads=true); the interop test runs its peer in another JVM and is left out.
val e2eVirtualThreads = tasks.register<Test>("e2eVirtualThreads") {
    description = "The end-to-end tests with the API on virtual threads"
    group = "verification"
    sessionSettings("virtual-threads")
    useJUnitPlatform { excludeTags("soak") }
    filter {
        includeTestsMatching("esa.sle.verification.e2e.*")
        excludeTestsMatching("esa.sle.verification.e2e.JsleInteropTest")
    }
    systemProperty("esa.sle.virtualThreads", "true")
    shouldRunAfter(tasks.test)
}
tasks.check { dependsOn(e2eVirtualThreads) }

// P3.2: RAF and CLTU side by side for -Psoak.minutes (default 60), checking threads and heap.
// Not part of 'check'; the nightly workflow runs it.
tasks.register<Test>("soak") {
    description = "RAF and CLTU sessions for soak.minutes, without thread or memory growth"
    group = "verification"
    val minutes = providers.gradleProperty("soak.minutes").getOrElse("60")
    sessionSettings("soak")
    useJUnitPlatform { includeTags("soak") }
    systemProperty("soak.minutes", minutes)
    // the default of 10 min per test (junit-platform.properties) is far too short
    systemProperty("junit.jupiter.execution.timeout.test.method.default", "${minutes.toLong() + 15}m")
    maxHeapSize = "512m"
    outputs.upToDateWhen { false }
}

// Coverage of the core by everything this build runs, including exec files that CI jobs collected
// elsewhere (build/jacoco/**). Generated ASN.1 classes are left out.
tasks.register<JacocoReport>("coverageReport") {
    description = "Coverage of the core by the verification tests"
    executionData(fileTree(layout.buildDirectory.dir("jacoco")).include("**/*.exec"))
    dependsOn(coreJar)
    classDirectories.setFrom(zipTree(coreJar.elements.map { it.single().asFile }).matching {
        include("esa/sle/**", "ccsds/sle/api/**")
    })
    sourceDirectories.setFrom(rootProject.layout.projectDirectory.dir("esa.sle.java.api.core/src/main/java"))
    reports {
        html.required = true
        csv.required = true
        xml.required = false
    }
}

// CI resolves everything once (job 'dependencies') and runs the other jobs with --offline.
// Only external modules: project dependencies are built, not downloaded.
tasks.register("resolveDependencies") {
    description = "Downloads every external dependency of this project into the Gradle cache"
    notCompatibleWithConfigurationCache("resolves every configuration of the project on purpose")
    val resolvable = configurations.matching { it.isCanBeResolved }
    doLast {
        resolvable.forEach { configuration ->
            configuration.incoming.artifactView {
                componentFilter { it is ModuleComponentIdentifier }
            }.files.files
        }
    }
}
