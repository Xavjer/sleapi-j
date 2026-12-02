// The SLE API: CCSDS interfaces, ESA implementation and the classes generated from the ASN.1 modules.
plugins {
    id("sle.osgi")
    id("sle.asn1")
}

// Same source layout as the Tycho build; files other than Java in src/main/java (the ASN.1 modules)
// are resources, as in the 5.1.8 jar.
sourceSets {
    main {
        resources.setSrcDirs(listOf("src/main/java"))
        resources.exclude("**/*.java")
    }
    test {
        java.setSrcDirs(listOf("../esa.sle.java.api.core.test/test"))
        resources.setSrcDirs(listOf("../esa.sle.java.api.core.test/test"))
        resources.exclude("**/*.java")
    }
}

val asn1Dir = "src/main/java/esa/sle/impl/ifs/asn1"

// Order as in the 5.1.8 pom: common, RAF, CLTU, RCF, ROCF, FSP
asn1 {
    modules.from(
        listOf(
            "CCSDS-SLE-TRANSFER-SERVICE-COMMON-TYPES", "CCSDS-SLE-TRANSFER-SERVICE-COMMON-PDUS", "ISP1-CREDENTIALS",
            "CCSDS-SLE-TRANSFER-SERVICE-BIND-TYPES", "ISP1-SLE-BIND-PDUS",
            "CCSDS-SLE-TRANSFER-SERVICE-RAF-INCOMING-PDUS", "CCSDS-SLE-TRANSFER-SERVICE-RAF-OUTGOING-PDUS",
            "CCSDS-SLE-TRANSFER-SERVICE-RAF-STRUCTURES", "ISP1-RAF-PDUS",
            "CCSDS-SLE-TRANSFER-SERVICE-CLTU-INCOMING-PDUS", "CCSDS-SLE-TRANSFER-SERVICE-CLTU-OUTGOING-PDUS",
            "CCSDS-SLE-TRANSFER-SERVICE-CLTU-STRUCTURES", "ISP1-CLTU-PDUS",
            "CCSDS-SLE-TRANSFER-SERVICE-RCF-INCOMING-PDUS", "CCSDS-SLE-TRANSFER-SERVICE-RCF-OUTGOING-PDUS",
            "CCSDS-SLE-TRANSFER-SERVICE-RCF-STRUCTURES", "ISP1-RCF-PDUS",
            "CCSDS-SLE-TRANSFER-SERVICE-ROCF-INCOMING-PDUS", "CCSDS-SLE-TRANSFER-SERVICE-ROCF-OUTGOING-PDUS",
            "CCSDS-SLE-TRANSFER-SERVICE-ROCF-STRUCTURES", "ISP1-ROCF-PDUS",
            "CCSDS-SLE-TRANSFER-SERVICE-FSP-INCOMING-PDUS", "CCSDS-SLE-TRANSFER-SERVICE-FSP-OUTGOING-PDUS",
            "CCSDS-SLE-TRANSFER-SERVICE-FSP-STRUCTURES", "ISP1-FSP-PDUS",
        ).map { "$asn1Dir/$it.asn" }
    )
}

// The OSGi bundle nests the ASN.1 runtime, as 5.1.8 does (without the compiler, P1.2).
val nested: Configuration by configurations.creating {
    isTransitive = false
}

dependencies {
    api(libs.jasn1)
    nested(libs.jasn1)
    testImplementation(libs.junit4)
    testRuntimeOnly(libs.junit.vintage)
}

tasks.jar {
    from(nested) {
        into("lib")
        rename { "jasn1.jar" }
    }
}

osgiBundle {
    name = "SLEJAVA"
    // esa.sle.impl.ifs.asn1 holds only the ASN.1 modules (resources); 5.1.8 does not export it
    exports = listOf("!esa.sle.impl.ifs.asn1", "ccsds.*", "esa.sle.impl.*", "isp1.*")
    notImported = listOf("com.beanit.*")
    instructions = listOf("Bundle-ClassPath: .,lib/jasn1.jar")
}

tasks.test {
    // As in the Tycho build: the unit tests of 5.1.8 pass only with Java assertions off, because
    // EE_CLTU_StatusReport asserts in its getters (finding F13).
    enableAssertions = false
}
