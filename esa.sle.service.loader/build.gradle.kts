// OSGi: loads service instances into the API (optional, decision D2).
plugins {
    id("sle.java-library")
}

sourceSets {
    main {
        java.setSrcDirs(listOf("src"))
        resources.setSrcDirs(listOf("src"))
        resources.exclude("**/*.java")
    }
}

dependencies {
    api(project(":esa.sle.java.api.core"))
    api(project(":esa.sle.sicf.si.descriptors"))
    api(project(":esa.sle.osgi"))
    compileOnly(libs.osgi.core)
    compileOnly(libs.osgi.component)
}

tasks.jar {
    manifest.from("META-INF/MANIFEST.MF")
}
