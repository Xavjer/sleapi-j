## SLE API for Java (fork)

This repository is a fork of ESA's [SLE API for Java](https://github.com/esa/sleapi-j), release 5.1.8.
It is not endorsed by ESA. [ROADMAP.md](ROADMAP.md) lists what changes here and why: a Gradle build,
Java 25, and a simpler way to use the library.

Coming from 5.1.x: [docs/MIGRATION.md](docs/MIGRATION.md) lists what changes for existing code and how
the CCSDS API maps to the simplified one. [docs/BEFORE-AFTER.md](docs/BEFORE-AFTER.md) shows one pass
(RAF and CLTU) written both ways. [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) shows the layers.

The SLE API package supports the following SLE transfer services:
- the Return All Frames (RAF) service specified in [CCSDS 911.1];
- the Return Channel Frames (RCF) service specified in [CCSDS 911.2];
- the Return Operational Control Fields (ROCF) service specified in [CCSDS 911.5];
- the Forward CLTU service specified in [CCSDS 912.1];
- the Forward Space Packet service specified in [CCSDS 912.3];

### Getting it

Version 6.1.0 is published to GitHub Packages of this repository. GitHub Packages asks for a
token even to read: a personal access token with `read:packages`, in `~/.gradle/gradle.properties`
as `gpr.user` and `gpr.key`.

```kotlin
repositories {
    mavenCentral()
    maven("https://maven.pkg.github.com/Xavjer/sleapi-j") {
        credentials {
            username = providers.gradleProperty("gpr.user").get()
            password = providers.gradleProperty("gpr.key").get()
        }
    }
}

dependencies {
    implementation("esa.sle.java:esa.sle.java.api.client:6.1.0")
    testImplementation("esa.sle.java:esa.sle.java.api.testing:6.1.0")
}
```

The jars, their sources and Javadoc are also attached to each
[GitHub release](https://github.com/Xavjer/sleapi-j/releases).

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

The configuration comes from code as above, from a property map (`SleConfig.fromProperties`, for
example from environment variables or a configuration service) or from a proxy file of 5.1.x
(`SleConfig.fromProxyFile`). The API takes it from memory: nothing is written to disk. The service
instances can come from a service instance file (`ServiceInstanceFile.read(path)`):
`sle.raf(sicf.instance(sii).forUser())` on the user side,
`station.raf(sicf.instance(sii, ServiceInstanceFile.Raf.class))` with the group's settings on the
provider side. Any number
of `SleUser` and `SleProvider` instances can run side by side in one JVM; each is an API instance
of its own, and a provider needs a TCP port of its own.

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
future with `SleException`, which carries the SLE diagnostic as text and, when the provider rejected
the operation, as a value to act on: `e.rejection(BindRejection.class)` tells an association that is
already bound (try later) from one that may not be bound at all, `StartRejection`,
`CltuProvider.TransferRejection` and the other `Rejection` types do the same for the other
operations; `getParameter(RafParameter.BUFFER_SIZE)`
and its siblings return typed values. `InstanceConfig.builder(sii)` sets the version (default 5;
version 6 for USLP channels such as `Gvcid.uslpVirtualChannel(40000, 1)`, RAF, RCF, ROCF and CLTU
only), the peer and responder port (needed when the configuration has several), the return timeout
and the provision period. `unwrap(Class)` gives the underlying `ISLE_*` interfaces for anything the client
API does not cover.

Threads: listeners and future completions run on the API's receiving thread, in the order the
provider sent. A listener that blocks holds up everything after it; in complete online delivery
that is back pressure towards the provider, in timely online delivery the provider discards data
and reports it with `ReturnEvent.DataDiscarded`. An exception thrown by a listener is logged and
does not reach the API.

The provider side has the same shape: `SleProvider` holds the service instances of a station,
policies decide on BIND, START and each CLTU, packet or directive, and the station application
reports what happened. A CLTU station:

```java
BlockingQueue<CltuProvider.ReceivedCltu> uplink = new LinkedBlockingQueue<>();
try (SleProvider station = SleProvider.start(stationConfig);
     CltuProvider cltu = station.cltu(InstanceConfig.of("sagr=3.spack=facility-PASS1.fsl-fg=1.cltu=cltu1"),
                                      CltuProviderSettings.defaults()))
{
    // sequence and buffer are checked before; empty accepts, a rejection carries its diagnostic
    cltu.onCltu(received -> uplink.offer(received) ? Optional.empty()
            : Optional.of(CltuProvider.TransferRejection.UNABLE_TO_STORE));
    CltuProvider.ReceivedCltu next = uplink.take();
    cltu.radiationStarted(next.id(), Instant.now());
    radiate(next.data());
    cltu.radiated(next.id(), Instant.now());   // the user gets the notification it asked for
}
```

`station.raf(...)`, `rcf`, `rocf` and `fsp` give the other services; `transferData` of a return
provider blocks while the user's buffer is full in complete online delivery. Policies and listeners
run on the API's receiving thread and the return goes out when the policy returns, so a policy
decides quickly and leaves longer work to another thread; the reporting calls (`transferData`,
`radiated`, `productionStatus` and so on) may come from any thread.

### Testing a client

`esa.sle.java.api.testing` runs a provider in the test JVM on a free port, with generated
identifiers and passwords and the matching user configuration (127.0.0.1), so an application can
test its SLE client without a ground station. With JUnit:

```java
@RegisterExtension
static final SleProviderExtension SLE = SleProviderExtension.perClass();

@Test
void archivesFrames() throws Exception
{
    try (RafProvider station = SLE.provider().raf(InstanceConfig.of(SII), ReturnProviderSettings.timelyOnline()))
    {
        Archiver archiver = new Archiver(SLE.userConfig(), SII);   // the application under test
        archiver.connect();
        station.transferData(frame);
        // ... assert on what the archiver stored ...
    }
}
```

`SleProviderExtension.perTest()` gives each test its own provider; test methods may take
`SleProvider`, `SleUser` or `SleTestEnvironment` parameters. Without JUnit,
`SleTestEnvironment.start()` does the same in a try-with-resources block.

### Modules

| Module | Content |
|---|---|
| `esa.sle.java.api.client` | Simplified API for the user and the provider side of all five services (`esa.sle.client`): typed configuration, futures, records, policies |
| `esa.sle.java.api.testing` | Test support: a provider in the test JVM and a JUnit extension around it (`esa.sle.testing`); not an OSGi bundle |
| `esa.sle.java.api.core` | CCSDS SLE API interfaces, ESA implementation, ASN.1 classes generated at build time |
| `esa.sle.java.api.si.config` | Service instance descriptors and their file parser |
| `esa.sle.java.api.osgi` | Optional OSGi integration: library instance and service loader as DS components, service instance repository |
| `esa.sle.java.api.core.test.harness` | ESA's test harness `THApiexe` and the control procedures in `procedures/` |
| `examples` | One pass written on the CCSDS API as with 5.1.x and on the client API, and a test that runs both; not shipped |
| `verification` | Tests of the jars above (golden PDUs, end to end sessions, interop with jsle (the fork Xavjer/jsle), harness procedures, OSGi resolution); not shipped |

All other jars are OSGi bundles. Documents of the original release (reference manual, release notes, test
specification) are in `docs/` next to the migration guide and the architecture overview, licences of the
dependencies in `licenses/`.

### Build

Requires a JDK 25: the library is compiled for it and Gradle itself runs on it
(`gradle/gradle-daemon-jvm.properties`).

    ./gradlew build

The harness procedures take long and are not part of `build`; one control folder at a time:

    ./gradlew :verification:test --tests 'esa.sle.verification.harness.*' -Pharness.folders=control-v5

### Releasing

The version is in `gradle.properties`. A tag `v<version>` on `main` (from the GitHub release page,
or `git tag -s v6.1.0 && git push origin v6.1.0`) starts the workflow `release`: it builds and
tests, publishes the modules to GitHub Packages and attaches the jars, sources, Javadoc and SBOMs
to the GitHub release, with `docs/releases/<version>.md` as its notes. A tag that does not match
the version stops it.

### Logging

The library logs through `System.Logger`, so its messages go wherever the application's logging
goes: `java.util.logging` by default, SLF4J or Log4j through their `System.LoggerFinder`. Loggers
are named after the classes (`esa.sle.impl...`); the detailed traces are at `DEBUG` and `TRACE`.

An application that passes no `ISLE_Reporter` to `ESLE_APIBuilder.initialise` gets
`ESLE_LoggingReporter`: the API's log records and alarm notifications go to the logger
`esa.sle.api`, alarms at `WARNING`, information at `INFO`.

### Threads

The API runs each of its loops on a thread of its own, named after it (`SLE EE_APIPX_Link ...`).
They are platform threads by default. With `-Desa.sle.virtualThreads=true` they are virtual
threads, which suits many associations in one JVM; virtual threads are daemon threads, so the
application then has to keep the JVM alive itself.
