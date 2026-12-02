## SLE API for Java (fork)

This repository is a fork of ESA's [SLE API for Java](https://github.com/esa/sleapi-j), release 5.1.8.
It is not endorsed by ESA. [ROADMAP.md](ROADMAP.md) lists what changes here and why: a Gradle build,
Java 25, and a simpler way to use the library.

The SLE API package supports the following SLE transfer services:
- the Return All Frames (RAF) service specified in [CCSDS 911.1];
- the Return Channel Frames (RCF) service specified in [CCSDS 911.2];
- the Return Operational Control Fields (ROCF) service specified in [CCSDS 911.5];
- the Forward CLTU service specified in [CCSDS 912.1];
- the Forward Space Packet service specified in [CCSDS 912.3];

### Modules

| Module | Content |
|---|---|
| `esa.sle.java.api.client` | Simplified client API (`esa.sle.client`), user side: typed configuration, futures, records; in progress, see Phase 4 of the roadmap |
| `esa.sle.java.api.core` | CCSDS SLE API interfaces, ESA implementation, ASN.1 classes generated at build time |
| `esa.sle.java.api.si.config` | Service instance descriptors and their file parser |
| `esa.sle.java.api.osgi` | Optional OSGi integration: library instance and service loader as DS components, service instance repository |
| `esa.sle.java.api.core.test.harness` | ESA's test harness `THApiexe` and the control procedures in `procedures/` |
| `verification` | Tests of the jars above (golden PDUs, end to end sessions, interop with yamcs/jsle, harness procedures, OSGi resolution); not shipped |

All jars are OSGi bundles. Documents of the original release (reference manual, release notes, test
specification) are in `docs/`, licences of the dependencies in `licenses/`.

### Build

Requires a JDK 25: the library is compiled for it and Gradle itself runs on it
(`gradle/gradle-daemon-jvm.properties`).

    ./gradlew build

The harness procedures take long and are not part of `build`; one control folder at a time:

    ./gradlew :verification:test --tests 'esa.sle.verification.harness.*' -Pharness.folders=control-v5

### Logging

The library logs through `System.Logger`, so its messages go wherever the application's logging
goes: `java.util.logging` by default, SLF4J or Log4j through their `System.LoggerFinder`. Loggers
are named after the classes (`esa.sle.impl...`); the detailed traces are at `DEBUG` and `TRACE`.

An application that passes no `ISLE_Reporter` to `ESLE_APIBuilder.initialise` gets
`ESLE_LoggingReporter`: the API's log records and alarm notifications go to the logger
`esa.sle.api`, alarms at `WARNING`, information at `INFO`.
