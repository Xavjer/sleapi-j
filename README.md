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

### Quick start

With `esa.sle.java.api.client` an application needs no configuration files, no `HRESULT`s and no
`queryInterface`: the configuration is a record, operations return `CompletableFuture`s, data and
events are records. A RAF user:

```java
SleConfig config = SleConfig.builder()
        .local("MCS", Secret.hex("0011223344556677"))
        .peer("GS1", Secret.hex("8899aabbccddeeff"), Authentication.BIND)
        .responderPort("GS1_TM", "gs1.example.org", 5100)
        .build();

try (SleUser sle = SleUser.start(config);
     RafUser raf = sle.raf("sagr=3.spack=facility-PASS1.rsl-fg=1.raf=onlt1"))
{
    raf.onData(frame -> archive(frame.earthReceiveTime(), frame.data()));
    raf.onEvent(event -> {
        if (event instanceof ReturnEvent.LossOfFrameSync loss) log(loss);
    });
    raf.bind().join();
    raf.start(RafStart.allFrames()).join();
    // ... frames arrive ...
    raf.stop().join();
    raf.unbind().join();
}
```

A CLTU user on the same `SleUser`; the client numbers the CLTUs:

```java
try (CltuUser cltu = sle.cltu("sagr=3.spack=facility-PASS1.fsl-fg=1.cltu=cltu1"))
{
    cltu.onEvent(event -> {
        if (event instanceof CltuEvent.Radiated r) log("CLTU " + r.cltuId() + " radiated");
    });
    cltu.bind().join();
    cltu.start().join();
    CltuReceipt receipt = cltu.transferData(cltuBytes).join();
    cltu.stop().join();
    cltu.unbind().join();
}
```

`sle.rcf(...)`, `sle.rocf(...)` and `sle.fsp(...)` work the same way. A rejected operation fails its
future with `SleException`, which carries the SLE diagnostic; `getParameter(RafParameter.BUFFER_SIZE)`
and its siblings return typed values. `InstanceConfig.builder(sii)` sets the version (default 5),
the peer and responder port (needed when the configuration has several), the return timeout and the
provision period. `unwrap(Class)` gives the underlying `ISLE_*` interfaces for anything the client
API does not cover.

Threads: listeners and future completions run on the API's receiving thread, in the order the
provider sent. A listener that blocks holds up everything after it; in complete online delivery
that is back pressure towards the provider, in timely online delivery the provider discards data
and reports it with `ReturnEvent.DataDiscarded`. An exception thrown by a listener is logged and
does not reach the API.

### Modules

| Module | Content |
|---|---|
| `esa.sle.java.api.client` | Simplified API for the user side of all five services (`esa.sle.client`): typed configuration, futures, records |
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
