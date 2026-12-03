// Before and after: one pass (telemetry over RAF, telecommands over CLTU), written once on the CCSDS
// API as an application of 5.1.8 had to, and once on the client API of 6.0.0. Not published. The
// test runs both against one provider; docs/BEFORE-AFTER.md puts them side by side.
plugins {
    id("sle.java-library")
}

description = "The same pass on the CCSDS API (as with 5.1.8) and on the client API (6.0.0)"

dependencies {
    implementation(project(":esa.sle.java.api.core"))
    implementation(project(":esa.sle.java.api.client"))
}
