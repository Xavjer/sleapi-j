// Convention plugins of the main build, written in Java (decision D1).
plugins {
    `java-gradle-plugin`
}

dependencies {
    implementation(libs.bnd.gradle)
    implementation(libs.cyclonedx.gradle)
    implementation(libs.errorprone.gradle)
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 17
    options.encoding = "UTF-8"
}

gradlePlugin {
    plugins {
        register("javaLibrary") {
            id = "sle.java-library"
            implementationClass = "esa.sle.build.JavaLibraryConventionPlugin"
        }
        register("asn1") {
            id = "sle.asn1"
            implementationClass = "esa.sle.build.Asn1Plugin"
        }
        register("strictChecks") {
            id = "sle.strict-checks"
            implementationClass = "esa.sle.build.StrictChecksPlugin"
        }
        register("osgi") {
            id = "sle.osgi"
            implementationClass = "esa.sle.build.OsgiBundlePlugin"
        }
        register("publish") {
            id = "sle.publish"
            implementationClass = "esa.sle.build.PublishConventionPlugin"
        }
    }
}
