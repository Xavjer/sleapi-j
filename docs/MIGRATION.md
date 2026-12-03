# Moving from sleapi-j 5.1.x to 6.0

Version 6.0.0 of this fork starts from ESA's release 5.1.8 (commit `d683093`). It keeps the CCSDS API (`ccsds.sle.api.*`)
and the PDUs on the wire, and adds a simpler API on top. An application written against 5.1.8
compiles and runs unchanged, apart from the points below. [ROADMAP.md](../ROADMAP.md) has the
details of every step.

## Requirements

| | 5.1.8 | 6.0.0 |
|---|---|---|
| Java | 8 bytecode, runs on 11 | Java 25, build and run time |
| Build | Maven with Eclipse Tycho and a p2 target platform | Gradle wrapper (`./gradlew build`), nothing to install but a JDK 25 |
| ASN.1 runtime | jASN1 1.11.2, compiler shipped too | ASN1bean 1.16.0 inside the core bundle, no compiler |
| Tests | 28 JUnit 4 classes, harness by hand | JUnit 6; PDU goldens, end-to-end tests, interop with yamcs/jsle and the ESA harness procedures run on every pull request |

The jars are published to GitHub Packages of this repository under the same group and artifact
ids as before (`esa.sle.java:esa.sle.java.api.core:6.0.0` and so on); the README shows how to add
the repository. Every GitHub release also carries the jars, their sources and Javadoc, and an SBOM
per module.

## Modules and bundles

| 5.1.8 | 6.0.0 | Note |
|---|---|---|
| `esa.sle.java.api.core` | `esa.sle.java.api.core` | Same packages; nests `lib/asn1bean.jar` instead of the jASN1 jars |
| `esa.sle.java.api.core.test.harness` | `esa.sle.java.api.core.test.harness` | Procedures moved to `procedures/` in the module |
| `esa.sle.sicf.si.descriptors`, `esa.sle.sicf.si.parser.file` | `esa.sle.java.api.si.config` | Same packages, one bundle |
| `esa.sle.osgi`, `esa.sle.service.loader`, `esa.sle.si.repository` | `esa.sle.java.api.osgi` | Same packages, one bundle; imports the OSGi framework and DS APIs instead of requiring Equinox bundles |
| `feature`, `feature.p2`, `product`, `target` | gone | Eclipse packaging only |
| | `esa.sle.java.api.client` | New: the simplified API, user and provider side |
| | `esa.sle.java.api.testing` | New: a provider in the test JVM, JUnit extension (not an OSGi bundle) |

Bundle symbolic names follow the module names. An OSGi application that required the old bundles
by name (`Require-Bundle`) has to name the new ones. The packages are the same; bundles and
exported packages have version 6.0.0, so an `Import-Package` range that ends below 6 (such as
`[5.1,6)`) has to be widened. The CCSDS API in them did not change.
The manifests come from bnd and require `osgi.ee` JavaSE 25.

## What changes for code on the CCSDS API

- **Logging.** The library logs through `System.Logger`, so `java.util.logging` configuration
  still works and SLF4J or Log4j take over through their JDK bridges. `ESLE_APIBuilder` and
  `ESLE_Builder` fall back to `ESLE_LoggingReporter` when the application gives no reporter.
- **Timers and threads.** A return timeout no longer costs a thread: all timers share one scheduler
  thread. The other loops of the API are tasks on named threads; `-Desa.sle.virtualThreads=true`
  makes them virtual threads, which are daemon threads.
- **Instances.** An API instance that shut down leaves nothing behind, and a builder initialised
  again under its key starts from new objects (F34).
- **Configuration without files.** `ESLE_APIBuilder.initialise` and `ESLE_Builder.initialise` also
  take two `EE_ConfigSource`s: `EE_ConfigSource.text(name, text)` for a configuration the
  application holds (built in code, read from a database or a classpath resource),
  `EE_ConfigSource.file(path)` for a file. The overloads with file names work as before.
- **Credentials.** The random number of ISP1 credentials comes from `SecureRandom`; passwords are
  no longer logged in clear at debug level.
- **Defects fixed.** Section 6a of the roadmap lists them (F1 to F39), each with a test. Most of them
  turned a failure into the intended behaviour. Those an application may notice:

| Finding | Before | Now |
|---|---|---|
| F1, F2 | Rejected SCHEDULE-STATUS-REPORT and STOP returns could not be encoded | They reach the user with their diagnostic |
| F3, F6 | GET-PARAMETER for a parameter the version lacks (or the FSP APID list in v2 to v4) got no return | `unknown parameter`, or the list |
| F5 | RAF, RCF and ROCF status reports counted 0 frames | The frames delivered |
| F7, F14, F16, F18, F27, F28, F29 | Several FSP notifications carried the wrong type or were refused by the peer | As CCSDS 912.3 defines them |
| F8 | A sequence gap after an abort could block `initiateOpInvoke` for good | Rejected at once with `SLE_E_SEQUENCE` |
| F11, F20 | Yes/no values of CLTU and FSP and the FSP `blocking` flag were inverted on the wire | As the ASN.1 defines them; 5.1.8 peers read the old values |
| F17 | RCF frames with a private annotation could not be decoded | Decoded |
| F23 | `initiateOpInvoke` returned normally when the proxy failed (except SUSPEND, QUEUED) | Throws `SleApiException` with the reason |
| F24 | A provider with the in-process communication server logged "Cannot start the local default logger" | The communication server logs through the application's reporter |
| F26 | `ICLTU_SIUpdate.cltuNotStarted` threw on success too | Throws on failure only |
| F30 | A time string with 4 to 8 decimals lost its microseconds | Read as written |
| F31 | `IEE_SLE_Operation.unlock()` overflowed the stack | Releases the lock |
| F32 | An exception in an application callback left the service instance locked | Lock released, the failure logged |
| F33 | `EE_IntegralEncoder` cut values too large for their bytes | Refused with `E_INVALIDARG` |
| F34 | A builder shut down and initialised again under its key got the factories of its first life; every closed instance stayed reachable | A key used again starts from new objects; a closed instance leaves nothing behind |
| F35 | A reset or abort crossing incoming data could end the receiving thread with a NullPointerException; every rejected BIND printed a stack trace to standard error | Neither |
| F36 | A station reporting on a CLTU, packet or directive its policy had just accepted could get "not stored" (client provider) | The report waits until the return went out |
| F37 | With `ESLE_Builder` (down call wrapper), an event could arrive without its service instance once that instance had flushed its queue | Always with its service instance |
| F38 | A CLTU GET-PARAMETER return with a minimum delay time of 0 was rejected: the user aborted, a provider could not send it | Accepted; 0 is a valid guard time |
| F39 | `Parser.parseFile` (`esa.sle.java.api.si.config`) threw a NullPointerException on `clcw-global-VCID`, on a blank line in a group and on a key it has no processor for | Read; an unknown key is logged as a warning and skipped |

The fixes that change bytes on the wire (F2, F7, F11, F14, F17, F20, F25, F27) correct what 5.1.8
sent against the CCSDS ASN.1; a peer running 5.1.8 may read some of these values differently
than this fork, as it did against other implementations before.

## Moving to the simplified API

Nothing forces the move; both APIs work side by side in one JVM. The client API needs no
configuration files, no `HRESULT` checks and no `queryInterface`:

| CCSDS API | Client API |
|---|---|
| SE and proxy configuration files | `SleConfig` (builder, `fromProperties`, or `fromProxyFile` for an existing proxy file); nothing is written to disk |
| `ESLE_APIBuilder.initialise`, `start`, `terminate`, `shutdown` | `SleUser.start(config)` / `SleProvider.start(config)`, `close()` |
| `createServiceInstance`, `setServiceInstanceId`, `setPeerIdentifier`, `setResponderPortIdentifier`, `setReturnTimeout`, `configCompleted` | `sle.raf(sii)` or `sle.raf(InstanceConfig.builder(sii)...build())` |
| `createOperation`, `initiateOpInvoke` with a sequence count, waiting in `informOpReturn` | `bind()`, `start(...)`, `transferData(...)` return `CompletableFuture`s; the client counts |
| `HRESULT`, diagnostics on the returned operation | The future fails with `SleException(operation, diagnostic)` |
| `informOpInvoke` with `queryInterface(IRAF_TransferData.class)` | `onData(frame -> ...)` with a `Frame` record |
| Notifications and status reports | `onEvent(...)` with sealed `ReturnEvent`, `CltuEvent`, `FspEvent` |
| `ISLE_Time` CDS bytes | `java.time.Instant` |
| GET-PARAMETER with a parameter name enum | `getParameter(RafParameter.BUFFER_SIZE)` returns the typed value |
| Anything the client does not cover | `unwrap(Class)` gives the underlying `ISLE_*` interface |

The README has a RAF user, a CLTU user and a CLTU station; `esa.sle.java.api.testing` runs a
provider in a unit test.

Checked when the configuration is built: identifiers have 3 to 16 characters and passwords 6 to
16 octets, as the API's configuration files require. A responder port may list several addresses;
the user connects to all of them at once and keeps the first connection.
