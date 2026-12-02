plugins {
    java
    jacoco
}

// Root of the repository that contains the baseline build output (target/ folders).
val repoRoot: Directory = layout.projectDirectory.dir(providers.gradleProperty("sle.repoRoot").getOrElse(".."))
val sleVersion: String = providers.gradleProperty("sle.version").getOrElse("5.1.8")
val goldenRecord: String = providers.gradleProperty("golden.record").getOrElse("false")

repositories {
    mavenCentral()
}

// Coverage (P0.7): the test JVM through the jacoco plugin, the harness JVMs through the agent jar
jacoco {
    toolVersion = "0.8.15"
}
val jacocoAgentRuntime: Configuration by configurations.creating

// Interop counterpart (P0.6): yamcs/jsle, LGPL, test only and never shipped. It contains ASN.1 classes
// with the same names as the core's, so the peer program runs in its own JVM with this class path.
val jslePeer: SourceSet by sourceSets.creating

// Bundles of the shipped jars, installed into an OSGi framework by OsgiBundlesTest
val osgiRuntime: Configuration by configurations.creating {
    isTransitive = false
}
val shippedBundles = listOf(
    "esa.sle.java.api.core", "esa.sle.java.api.core.test.harness", "esa.sle.sicf.si.descriptors",
    "esa.sle.sicf.si.parser.file", "esa.sle.osgi", "esa.sle.service.loader", "esa.sle.si.repository",
).map { repoRoot.file("$it/target/$it-$sleVersion.jar") }

dependencies {
    // Baseline core bundle. Its nested lib/jasn1.jar is not usable on a plain classpath,
    // so the ASN.1 runtime comes from Maven Central in the exact same version.
    testImplementation(files(repoRoot.file("esa.sle.java.api.core/target/esa.sle.java.api.core-$sleVersion.jar")))
    testImplementation("com.beanit:jasn1:1.11.2")
    // ESA test harness (THApiexe), started in separate JVMs by the harness procedure tests
    testRuntimeOnly(files(repoRoot.file("esa.sle.java.api.core.test.harness/target/esa.sle.java.api.core.test.harness-$sleVersion.jar")))

    // OSGi (P1.3): the bundles are installed into Equinox, with the DS API bundle and Felix SCR
    testImplementation("org.eclipse.platform:org.eclipse.osgi:3.24.100")
    osgiRuntime("org.osgi:org.osgi.service.component:1.5.1")
    osgiRuntime("org.apache.felix:org.apache.felix.scr:2.2.18")
    osgiRuntime("org.osgi:org.osgi.util.promise:1.3.0")
    osgiRuntime("org.osgi:org.osgi.util.function:1.2.0")

    "jslePeerImplementation"("org.yamcs:jsle:1.1.2")
    jacocoAgentRuntime("org.jacoco:org.jacoco.agent:0.8.15:runtime")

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
    val bundles = files(shippedBundles)
    val frameworkBundles = osgiRuntime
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
        val agent = jacocoAgentRuntime
        val harnessExec = layout.buildDirectory.dir("jacoco/harness")
        inputs.files(agent).withPropertyName("jacocoAgent")
        jvmArgumentProviders.add(CommandLineArgumentProvider {
            listOf("-Djacoco.agent=${agent.singleFile}", "-Djacoco.harnessDir=${harnessExec.get().asFile}")
        })
    }
    testLogging {
        events("failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// Coverage of the baseline core by everything this build runs, including exec files that CI jobs
// collected elsewhere (build/jacoco/**). Generated ASN.1 classes are left out.
val coreJar = repoRoot.file("esa.sle.java.api.core/target/esa.sle.java.api.core-$sleVersion.jar")
tasks.register<JacocoReport>("coverageReport") {
    description = "Coverage of the baseline core by the verification tests"
    executionData(fileTree(layout.buildDirectory.dir("jacoco")).include("**/*.exec"))
    classDirectories.setFrom(zipTree(coreJar).matching {
        include("esa/sle/**", "ccsds/sle/api/**")
    })
    sourceDirectories.setFrom(repoRoot.dir("esa.sle.java.api.core/src/main/java"))
    reports {
        html.required = true
        csv.required = true
        xml.required = false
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
