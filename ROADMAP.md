# sleapi-j fork: modernisation roadmap

| | |
|---|---|
| Fork | `Xavjer/sleapi-j` |
| Upstream | `esa/sleapi-j`, branch `5.1` |
| Base commit | `d683093` (Release 5.1.8, 2026-06-11) |
| Status | Phases 0 to 5 done; Phase 6: Spring Boot starter dropped, JPMS and JFR open; Phase 7: 6.0.0 released (2026-12-03); Phase 8 (SLE version 6, CSTS): P8.1 to P8.6 done; 6.1.0 released (2026-12-04), 6.2.0 prepared (typed diagnostics, P4.9) |
| Last update | 2026-12-04 |

This file is the working plan. Every step has an ID (`P2.3` etc.), one branch and one pull request. A step is only ticked off when its acceptance criteria are met on CI.

---

## 1. Goals

1. **Java 25** as the only build and runtime baseline.
2. **Current best practices** in build, tests, logging, threading, packaging and CI.
3. **Much simpler usage**: a typed, Java style API on top of the existing CCSDS API, so a RAF or CLTU client needs a few lines instead of config files, COM style interface lookups and HRESULT checks.
4. **Nothing breaks on the wire**: PDUs stay byte identical for every service and version 5.1.8 supports, and the existing CCSDS API keeps working.

---

## 2. Starting point (facts from 5.1.8)

Measured on the base commit. Line counts include comments.

### Build and delivery

| Area | Today | Problem |
|---|---|---|
| Build | Maven + Eclipse Tycho 2.7.0, OSGi bundles (`eclipse-plugin`), target platform Eclipse 2018-12 from `download.eclipse.org` | Tycho 2.x and a 2018 Equinox do not know Java 25; build needs an Eclipse p2 mirror |
| Java level | `maven.compiler.source/target = 1.8`, `Bundle-RequiredExecutionEnvironment: JavaSE-1.8,JavaSE-11`, README says OpenJDK 11 | Mixed, outdated |
| ASN.1 | `com.beanit:jasn1` 1.11.2 (last release March 2020). Successor `com.beanit:asn1bean` is maintained (release April 2026) | Unmaintained dependency |
| Code generation | `exec-maven-plugin` calls `java` from `PATH` and writes to `src/main/generated` | Depends on the shell environment |
| Packaging | `jasn1` **and** `jasn1-compiler` are copied to `lib/` and embedded via `Bundle-ClassPath` | Build time compiler ships in the runtime artifact; no plain jar for normal Maven/Gradle consumers |
| Modules | 12 modules; 4 of them only serve Eclipse packaging (`feature`, `feature.p2`, `product`, `target`) | Noise for a library |
| CI | `.gitlab-ci.cgi.yml` includes an ESA internal GitLab template; p2 publishing targets ESA internal Nexus | No usable CI on GitHub |
| Scripts | `test_scripts/*.sh` reference jars 5.1.0 and 1.1.4 | Stale |

### Code

| Module | Java files | Lines |
|---|---:|---:|
| `esa.sle.java.api.core` (API + implementation) | 409 | 105 879 |
| `esa.sle.java.api.core.test.harness` (interactive test tool) | 40 | 17 360 |
| `esa.sle.java.api.core.test` (unit tests) | 28 | 3 056 |
| SI/OSGi modules (`osgi`, `service.loader`, `si.repository`, `sicf.si.descriptors`, `sicf.si.parser.file`) | 28 | 5 126 |

| Pattern | Count | Note |
|---|---:|---|
| `queryInterface(...)` calls | 413 | COM style port of the C++ API (CCSDS 914.0-M-2) |
| `HRESULT` occurrences | 2 831 | Error codes instead of exceptions |
| `EE_Reference<...>` out parameters | 357 | C++ pointer emulation |
| `synchronized` | 948 | Fine on Java 25 with virtual threads (JEP 491, JDK 24) |
| `Thread` subclasses | 9 | Plus `java.util.Timer` in `EE_ElapsedTimer` |
| Static registries keyed by instance id | 19 static `Map<String, ...>`, 7 `getInstance(String)` singletons | Global state, hard to test, hard to use with DI |
| `java.util.logging` | 195 lines | Library should use `System.Logger` |
| `System.out/err` | 27 in core, 1 282 in harness | |
| Wrapper constructors (`new Integer(...)` etc.) | 87 | Deprecated (no longer "for removal" since JDK 25) |
| `Thread.getId()` | 152 | Deprecated since JDK 19, use `threadId()` |
| `java.util.Random` for ISP1 credentials | 1 (`EE_SLE_SecAttributes`) | Should be `SecureRandom` |
| OSGi DS components | `activate/deactivate(ComponentContext)` in 3 modules | Repo has no component descriptors (no `Service-Component` header, no `OSGI-INF`) |

Not present (good news for Java 25): `finalize()`, `SecurityManager`, `sun.*` imports, `javax.xml.bind`, Java serialization.

### Tests

* **Unit tests:** 28 JUnit 4 classes. They cover config parsing, time, SII and some SE configuration. No test covers bind, start, transfer data, stop, unbind or peer abort.
* **System tests:** 293 control files (`test_procedures/control-v1 … control-v51`) for the interactive harness `THApiexe`. They are run by hand, provider and user in pairs, and judged by reading console output against the test specification `doc/TP/sles-sle-svtd-1001-i2r0.pdf`.
* **Consequence:** there is no automated safety net today. Phase 0 builds one before any production code changes.

### Usage today (minimal RAF user, abbreviated)

```java
// plus two text config files (SE + proxy) and implementations of
// ISLE_Reporter, ISLE_TimeSource (CDS byte[]) and ISLE_ServiceInform (5 callbacks)
ESLE_APIBuilder builder = ESLE_APIBuilder.getESLEAPIBuilder();
HRESULT rc = builder.initialise("se_user.cfg", "proxy_user.cfg", reporter,
        SLE_BindRole.sleBR_initiator, timeSource);
if (rc != HRESULT.S_OK) { /* ... */ }
rc = builder.start();

ISLE_SIAdmin si = builder.getSIFactory().createServiceInstance(ISLE_SIAdmin.class,
        SLE_ApplicationIdentifier.sleAI_rtnAllFrames, 5, SLE_AppRole.sleAR_user, inform);
ISLE_SII sii = builder.getUtilFactory().createSII(ISLE_SII.class);
sii.setAsciiForm("sagr=3.spack=facility-PASS1.rsl-fg=1.raf=onlt1");
si.setServiceInstanceId(sii);
si.setPeerIdentifier("SLENET1-GSX-TLM");
si.setResponderPortIdentifier("GSX_TM1");
si.setReturnTimeout(60);
si.queryInterface(IRAF_SIAdmin.class).setDeliveryMode(RAF_DeliveryMode.rafDM_timelyOnline);
si.configCompleted();

ISLE_ServiceInitiate init = si.queryInterface(ISLE_ServiceInitiate.class);
ISLE_SIOpFactory ops = si.queryInterface(ISLE_SIOpFactory.class);
init.initiateOpInvoke(ops.createOperation(ISLE_Bind.class, SLE_OpType.sleOT_bind), seq++);
// wait for the BIND return in inform.informOpReturn(...), check result and diagnostics
IRAF_Start start = ops.createOperation(IRAF_Start.class, SLE_OpType.sleOT_start);
// start.setStartTime(ISLE_Time), setStopTime(ISLE_Time), setRequestedFrameQuality(...)
init.initiateOpInvoke(start, seq++);
// frames arrive in inform.informOpInvoke(ISLE_Operation op, long seq):
//   check op.getOperationType(), then op.queryInterface(IRAF_TransferData.class).getData()
// teardown: STOP, UNBIND, destroyServiceInstance, builder.terminate(), builder.shutdown()
```

---

## 3. Invariants (never broken without an explicit decision)

1. **Wire compatibility.** For every service (RAF, RCF, ROCF, CLTU, FSP), every version and every operation that 5.1.8 supports, the encoded PDUs stay byte identical. Guarded by the golden PDU tests from `P0.4`.
2. **CCSDS API compatibility.** The packages `ccsds.sle.api.*` keep their signatures. The new API is **added** on top, not swapped in.
3. **Config compatibility.** Existing SE config, proxy config and SI files stay loadable.
4. **One concern per step.** Build changes, Java upgrade, dependency swap, refactoring and new API never share a pull request.
5. **CI decides.** A step is done when CI on GitHub Actions is green, not when it works on one machine.

---

## 4. Definition of Done for every step

- [ ] Branch `pX.Y-short-name` from `main`, one pull request per step
- [ ] Build green on CI (Temurin; Java 11 in Phase 0, JDK 21 toolchain in Phase 1, Java 25 from `P2.1`)
- [ ] Unit tests green
- [ ] Golden PDU tests unchanged (any diff must be explained and approved)
- [ ] In-JVM end-to-end tests green for all services
- [ ] Harness transcripts unchanged after normalisation (from `P0.3` on)
- [ ] Interop test green (from `P0.6` on)
- [ ] `CHANGELOG` entry with contributor notice as the ESCL template in that file requires
- [ ] No new compiler warnings in touched code

---

## 5. Decisions

Taken on 2026-12-01.

| ID | Topic | Decision |
|---|---|---|
| D1 | Build tool after Tycho | **Gradle, with all custom build logic written in Java.** Gradle only accepts Groovy or Kotlin for the build scripts themselves, so the scripts stay thin (plugin ids and dependencies only) and everything with logic (conventions, ASN.1 generation, OSGi settings) lives as Java plugin classes in an included build `build-logic`. Script dialect: Kotlin DSL unless decided otherwise before P1.1. |
| D2 | OSGi | OSGi headers stay in the core jar (generated by bnd). Eclipse feature, p2, product and target modules are dropped. SI file parser and descriptors become a plain module. The three DS service modules (`osgi`, `service.loader`, `si.repository`) move to one optional module. |
| D3 | Naming | **Current naming stays**: group `esa.sle.java`, artifact ids `esa.sle.java.api.*`, packages `esa.sle.*` and `ccsds.sle.*`. New modules follow the same scheme (proposal: `esa.sle.java.api.client`, package `esa.sle.client`). The README states that this is a fork of ESA's SLE API and not endorsed by ESA (ESCL section 2.3). Version line is settled in P7.1 (proposal `6.x`, because Java 25 and packaging are breaking). |
| D4 | Relationship to upstream | **Soft fork** until Phase 3: no mass reformatting, no renames in legacy code, upstream fixes ported by JIRA id (`SLEAPIJ-xxx`). Reassess after Phase 3. |
| D5 | Scope and order of the simplified API | **All five services, user and provider side.** Order: RAF, RCF, CLTU first, then ROCF and FSP, then the provider side for all five. |
| D6 | Branch model | `5.1` stays an untouched mirror of upstream. `main` is the development branch and becomes the default branch. One branch and PR per step. |
| D7 | First release | **6.0.0** (2026-12-02). |
| D8 | Upstream contributions | **None** (2026-12-02): P7.3 is dropped. |
| D9 | SLE version 6 | **In the core, opt in per service instance** (2026-12-03): RAF, RCF, ROCF and CLTU accept version 6 (USLP); the default version stays 5. |
| D10 | CSTS | **Fork of esa/cstsapi-j** (2026-12-03), as with jsle: modern build first, then Tracking Data and Forward Frame on top. |
| D11 | Versions | **6.1.0** for SLE version 6 (additive); CSTS as separate artifacts with their own version (2026-12-03). |

---

## 6. Phases

Size: S = up to one day of work, M = a few days, L = a week or more.

### Phase 0: safety net and CI (no production code changes)

Purpose: be able to prove later that nothing changed.

- [x] **P0.1 Repository setup** (S)
  Branch model per D6, decisions recorded in this roadmap, contributor notice in `CHANGELOG`, remove nothing yet. The fork base is commit `d683093`; a tag `upstream-5.1.8` is optional and has to be pushed by the owner (tag pushes are blocked from the cloud workspace).
  *Accept:* `main` exists and is the default branch (owner sets it in the repository settings); `5.1` equals `upstream/5.1`.
  *Done as:* `main` is the default branch since 2026-12-02; `5.1` is at `d683093`, as `upstream/5.1`. The tag `upstream-5.1.8` is not made: the branch `5.1` marks the base already.

- [x] **P0.2 Baseline CI** (M)
  GitHub Actions workflow that runs the **current** build unchanged (Tycho 2.7.0, Temurin 11, Maven 3.8.8 as documented upstream), runs the 28 unit tests and uploads jars and test reports as artifacts.
  *Accept:* green run on the unmodified 5.1.8 code. Known failures, if any, documented here.
  *Known deviation:* module `esa.sle.java.api.feature.p2` is excluded (`-pl '!esa.sle.java.api.feature.p2'`). It is ESA's release publishing and binds `git clone` of `esa/sleapi-j-p2` and `git commit` to the `verify` phase (push on `deploy`). First run without the exclusion: all other modules built and 95 unit tests in 28 classes passed, then the commit step failed for lack of a git identity.

  > **Where the Phase 0 tests live.** P0.3 to P0.6 go into a separate Gradle build `verification/` that consumes the jars of the baseline build (plus `com.beanit:jasn1:1.11.2` from Maven Central, because the Tycho bundle nests its jars). The production build stays untouched in Phase 0, and in P1.1 the same test code simply switches to project dependencies. (Done in P1.1b: `verification` is a subproject of the main build.)

- [x] **P0.3 Automate the harness** (L)
  Script plus workflow job that runs the paired provider/user control files with `THApiexe -a <file>` (multi instance via `MTHApiexe` where needed, `LOCAL-` communication server addresses so no separate `slecs` process is needed). Capture the transcripts, normalise timestamps, ports and thread ids, store them as golden transcripts.
  Start with `control-v5` and `control-v51`, then the older versions.
  *Accept:* all pairs that pass manually today run unattended in CI; transcripts committed under `src/test/resources/golden/harness/`.
  *Done as:* `verification/…/harness/HarnessProcedureTest`, one CI job per control folder (140 pairs in `control-v1` to `control-v51`, 10 to 40 minutes per job). The stress test `control-v3/raf-st` (a loop played 20 000 times) is skipped. Every provider/user pair (`x-provider*.ctl`/`x-user*.ctl`, `SPR-nnnnp/u.ctl`) runs as two `THApiexe` processes on free ports. The procedures carry provision periods from 2016 to 2021, so a `timeoffset` command is inserted that sets the harness clock to one hour into the provider's provision period. Transcripts hold both processes' output; clock readings, identity hashes, log time stamps, dates within 31 days of the run (provision periods that end a week after the run; masked since 2026-12-02, when the day change broke the goldens of `control-v4/fsp*` and `control-v51`) and the local link's shutdown race messages are masked or left out. A process whose main thread is stuck in the operation sequencer (F8) is ended once its peer has ended; any other process gets six minutes; both are recorded with their main thread stack. Processes kept alive by API threads after the harness returns are recorded with those thread names (F9). A pair that differs from its golden file runs again, up to three times; every extra attempt is listed in the job log, so timing dependent pairs stay visible (seen so far: `control-v1/SPR-1262`, `control-v2/raf4`, `control-v4/SPR-1432`, `control-v51/cltu7`, where an UNBIND, a PEER-ABORT and the end of the peer process race each other). Two pairs have stable output but a racy shutdown (which API threads outlive the harness, what is logged while the processes end): `control-v1/SPR-1262` and `control-v4/SPR-1432` (three different outcomes in three runs). For them only standard output and main thread stacks are compared. Whether a pair "passes" is not judged here: the transcript records what the baseline does, including the negative cases the procedures contain.

- [x] **P0.4 Golden PDU tests** (M)
  For each service, version and operation (BIND, UNBIND, START, STOP, TRANSFER-DATA, SYNC-NOTIFY, ASYNC-NOTIFY, GET-PARAMETER, SCHEDULE-STATUS-REPORT, STATUS-REPORT, THROW-EVENT, PEER-ABORT, CLTU and FSP specifics) build the operation through the public API, encode it with the current translators (`EE_APIPX_Asn1*Translator`), store the bytes as hex fixtures. Decode the fixtures again and compare field by field.
  *Accept:* fixtures committed; the test fails on a single changed byte.
  *Done as:* `verification/…/golden/PduGoldenTest`. A user and a provider `EE_APIPX_PDUTranslator` exchange every operation of all five services for SLE versions 1 to 5, including every rejection diagnostic; 25 transcripts (83 308 lines) with hex PDUs and decoded operations under `verification/src/test/resources/golden/pdu/`. Reproduced byte for byte on a second CI run.

- [x] **P0.5 In-JVM end-to-end tests** (L)
  JUnit tests that start a provider instance and a user instance in the same JVM (two instance keys via `ESLE_APIBuilder.getESLEAPIBuilder(key)`, loopback TCP, free ports). Scenarios per service: bind/unbind, bind rejected (wrong peer, wrong password, wrong version), start/stop, data transfer incl. transfer buffer and latency limit, sync notify, status reports, get parameter, peer abort, heartbeat timeout, CLTU throw event and async notify, FSP.
  *Accept:* scenarios green on the unmodified code; written against the CCSDS API only, so they keep working through all later phases.
  *Done as:* `verification/…/e2e`. Full lifecycle for every version of all five services (RAF, RCF, CLTU 1 to 5; ROCF, FSP 1, 2, 4, 5): bind, start, data transfer, notifications, get-parameter, schedule-status-report, stop, unbind. RAF also covers unknown service instance, wrong password, user peer abort and an unanswered GET-PARAMETER. Transcripts (credentials filtered) in `verification/src/test/resources/golden/e2e/`, reproduced across runs.

- [x] **P0.6 Interop test against an independent implementation** (M)
  Test only, not shipped: use `yamcs/jsle` (implements RAF, RCF, FCLTU as user and provider) as counterpart in both directions. Check its licence before adding it.
  *Accept:* RAF, RCF and CLTU interop green in CI.
  *Done as:* `verification/…/e2e/JsleInteropTest` with `org.yamcs:jsle:1.1.2` (LGPL, declared in its POM; used in tests only, never shipped). jsle ships ASN.1 classes with the same names as this library's, so its side runs in its own JVM (`src/jslePeer`, a scripted jsle provider or user). 21 cases: this library as user against a jsle provider (RAF, RCF, CLTU, versions 2 to 4, the versions jsle accepts) and a jsle user against this library as provider (versions 2 to 5). Each golden transcript under `verification/src/test/resources/golden/interop/` shows both sides. Where jsle itself failed, the test avoided the operation (J1 to J7 below); where this library fails, the transcript records it (F11, F12). Since the jsle defects are fixed in the fork `Xavjer/jsle` (1.2.0-xavjer.2, from its GitHub releases), the test runs every operation: GET-PARAMETER of every parameter of the version in all three services, and immediate as well as periodic status reports.

- [x] **P0.7 Coverage report** (S)
  JaCoCo over unit, end-to-end and harness runs; publish as CI artifact.
  *Accept:* report exists; blind spots listed in this file and either covered or accepted.
  *Done as:* JaCoCo 0.8.15 in the verification build and a CI job `coverage` that merges the execution data of all jobs, prints line coverage per package and keeps the HTML report. Generated ASN.1 classes are left out. The JaCoCo agent slows the harness processes enough to change timing dependent outcomes, so harness coverage is measured only on request (`workflow_dispatch` with `harness_coverage`); pull requests measure the verification job. The 95 Tycho unit tests are not measured yet; they join in P1.1 when they run under Gradle.
  Line coverage of the core (run 46757803882): 62.7 % from the verification tests alone, **69.3 %** (24 781 of 35 759 lines) with the harness.
  Blind spots (below 60 %), accepted for now; a later step that changes one of these packages adds tests for it first:

  | Package | Lines | What is not exercised |
  |---|---|---|
  | `esa.sle.impl.eapi.dfl` | 10 % | Default reporter and logger; replaced in P3.2 (`System.Logger`). |
  | `esa.sle.impl.api.apipx.pxcs` | 51 % | The stand-alone communication server process (`slecs`); every test uses the in-process `LOCAL-` server. |
  | `esa.sle.impl.api.apise.slese` | 53 % | Error paths of the service element (invalid states, configuration errors). |
  | `esa.sle.impl.eapi.dcw` | 54 % | Parts of the down-call wrapper only the harness uses. |
  | `esa.sle.impl.api.apipx.pxtml` | 54 % | Heartbeat timeouts, dead factor and TCP error handling. |
  | `esa.sle.impl.api.apipx.pxdb` | 56 % | Rarely used configuration file keys and their error messages. |
  | `esa.sle.impl.api.apiop.sleop` | 56 % | Printing and copying of operation fields not set in the scenarios. |
  | `esa.sle.impl.api.apipx.pxspl` | 58 % | Proxy error paths (link loss during operations). |
  | `esa.sle.impl.api.apiop.fspop` | 59 % | FSP directives (THROW-EVENT, INVOKE-DIRECTIVE variants). |
  | `esa.sle.impl.eapi.bld` | 60 % | Builder error paths (double start, shutdown while bound, see F9). |

### Phase 1: replace Tycho, same Java level, same dependencies

Purpose: a normal library build, with zero behaviour change.

- [x] **P1.1 Gradle multi-project build** (L)
  Per D1, D2 and D3. Gradle wrapper (current 9.x; Java 25 needs at least 9.1.0), version catalog `gradle/libs.versions.toml`, included build `build-logic` with convention plugins written in Java (`sle.java-library`, `sle.asn1`, `sle.osgi`), Java toolchain. In this step the toolchain is JDK 21 with `release = 8`, so bytecode level stays as today; Java 25 follows in P2.1.
  *Accept:* all Phase 0 checks unchanged; diff of class lists between old and new jars contains no unexplained entry.
  *Done as:* Gradle 9.9.0 wrapper (built from the official distribution in CI, checksum pinned, validated by `setup-gradle`), Kotlin DSL scripts, convention plugins `sle.java-library` and `sle.asn1` in Java. The projects keep the Tycho layout for now (P1.1b moves them); the core's 95 unit tests are its test source set (JUnit 4 through the vintage engine, assertions off as under Tycho: F13). CI job `compare` checks every jar against its Tycho counterpart (`.github/scripts/compare-jars.sh`): the only differences are listed in `jar-differences.txt` with their reasons, plus helper classes only javac emits (enum switch tables, private constructor access tags), recognised with `javap`. Verification, harness and coverage now test the Gradle jars, and all Phase 0 goldens are unchanged.

- [x] **P1.1b Standard layout and module structure** (M)
  `src/main/java`, `src/test/java`; `esa.sle.sicf.si.descriptors` and `esa.sle.sicf.si.parser.file` become `esa.sle.java.api.si.config`; `esa.sle.osgi`, `esa.sle.service.loader` and `esa.sle.si.repository` become `esa.sle.java.api.osgi` (D2); `verification` joins the main build with project dependencies. Eclipse `.project`, `.classpath`, `.launch` and `build.properties` files go.
  *Accept:* all Phase 0 checks unchanged; class lists equal to P1.1's apart from the moved packages' jar names.
  *Done as:* standard layout in every project; the ASN.1 modules are `src/main/resources` of the core (resources of the jar as before, and the generator's input); the core's unit tests are its `src/test`. Four shipped projects instead of seven: core, harness, `esa.sle.java.api.si.config`, `esa.sle.java.api.osgi` (bundle symbolic names follow the project names, so OSGi consumers that required the old bundles by name have to require the new ones). The harness procedures moved to `esa.sle.java.api.core.test.harness/procedures`, the release documents to `docs/`, the dependency licences to `licenses/`. Removed: all Tycho and Eclipse files (POMs, manifests, `.project`, `.classpath`, `.launch`, `build.properties`, feature, p2, product and target modules, `updateVersions.sh`, ESA's GitLab CI file) and the stale harness scripts (they named jars of 5.1.0 and 1.1.4). The Tycho baseline job now builds the pinned upstream commit `d683093` instead of this tree, and `compare` maps the merged jars onto their 5.1.8 counterparts (`merged` lines in `jar-differences.txt`). `verification` is a subproject with project dependencies and a Java 25 toolchain; CI runs it in the build job (`./gradlew build`), all Gradle jobs run offline from the module cache of job `dependencies`, and a composite action sets up JDK 21 and 25 for the toolchains. Developers without these JDKs get them through the Foojay toolchain resolver. README rewritten for the fork (not endorsed by ESA, D3) and the Gradle build.

- [x] **P1.2 ASN.1 generation as a proper build step** (S)
  Cacheable Gradle task implemented in Java (`build-logic`), running the ASN.1 compiler in an isolated worker from its own configuration (no `java` from `PATH`), output in `build/generated/sources/asn1`.
  *Accept:* generated sources identical to the Tycho build; `jasn1-compiler` and `antlr` absent from the runtime jar and from `runtimeClasspath`.
  *Done as:* `sle.asn1` (`GenerateAsn1`, a cacheable task running jASN1 1.11.2 in a worker process from the `asn1Compiler` configuration). CI compares the generated sources with Tycho's (`diff -r`) and fails if `jasn1-compiler` or `antlr` show up in the core's `runtimeClasspath`. The core jar still nests `lib/jasn1.jar` for OSGi, as 5.1.8 does, but no longer the compiler.

- [x] **P1.3 OSGi manifest via bnd** (S)
  bnd Gradle plugin (`biz.aQute.bnd.builder`); export the same packages as today's `MANIFEST.MF`, with versions.
  *Accept:* `Export-Package` set equals the 5.1.8 manifest.
  *Done as:* convention plugin `sle.osgi` (bnd 7.4.0) with an `osgiBundle { }` block per project; the hand written manifests are no longer used by the Gradle build. Exports carry `version="5.1.8"` and bnd's `uses:` constraints; `esa.sle.impl.ifs.asn1`, which only holds the ASN.1 sources as resources, stays unexported as in 5.1.8. Own packages are still wired through `Require-Bundle` and never imported; `java.*` is not imported, so frameworks before R7 resolve the bundles. The three DS bundles no longer require the Equinox bundles `org.eclipse.osgi` and `org.eclipse.osgi.services`: they import `org.osgi.framework` `[1.8,2)` and `org.osgi.service.component` `[1.2,2)`, the API versions of the Equinox release 5.1.8 named, so any framework with a DS implementation works. The core bundle nests only `lib/jasn1.jar` (P1.2). CI: `compare` fails when an `Export-Package` set differs from Tycho's; `OsgiBundlesTest` installs all seven jars into Equinox together with the DS API bundle and Felix SCR, starts them and checks the wiring (nested ASN.1 runtime private to the core, component API from the API bundle, no imports of own packages).

- [x] **P1.4 Build hygiene** (S)
  Wrapper with `distributionSha256Sum`, dependency verification (`gradle/verification-metadata.xml`), reproducible archives, configuration cache, CycloneDX SBOM, Dependabot for Gradle and GitHub Actions. The Tycho baseline job (since P1.1b a build of the pinned upstream commit) stays as long as the jar comparison means something, at the latest until P2.3 replaces the generated classes.
  *Accept:* two clean builds produce identical jars; build passes with `--configuration-cache`.
  *Done as:* configuration cache on in `gradle.properties` (the `resolveDependencies` tasks are marked incompatible, they resolve everything on purpose); CI builds the jars a second time from `clean` and compares their SHA-256. `org.cyclonedx.bom` 3.6.1 in `sle.java-library`: `cyclonedxDirectBom` writes each module's runtime classpath to `build/reports/cyclonedx-direct/`, uploaded by CI as artifact `sbom`. Dependency verification with SHA-256 for every artifact the build resolves (163 components; sources and javadoc jars trusted for IDEs). Job `dependencies` lets Gradle write the checksums while it downloads and fails when they differ from the committed file, printing the new file in the log; the offline jobs verify every artifact against it. Dependabot (`.github/dependabot.yml`) for Gradle and the actions, weekly, minor and patch updates grouped; a Gradle update needs the new checksums committed (see the comment in that file). Kotlin DSL delegates deprecated in Gradle 9 replaced; CI shows all deprecation warnings.

### Phase 2: Java 25

- [x] **P2.1 Switch the toolchain** (S)
  Toolchain `languageVersion = 25`, `options.release = 25`, Gradle daemon on Java 25, CI on Temurin 25.
  *Accept:* all checks green on Java 25.
  *Done as:* `sle.java-library` compiles main and test code with a JDK 25 toolchain for release 25; `gradle/gradle-daemon-jvm.properties` puts the Gradle daemon on Java 25; the bundles drop `Bundle-RequiredExecutionEnvironment` and bnd derives `osgi.ee` JavaSE 25 from the class files. CI installs only Temurin 25 for the Gradle jobs (the Tycho baseline keeps Java 11). All goldens unchanged, harness included; the jar comparison still holds (same entries; class file contents differ by design).

- [x] **P2.2 Automated migration** (M)
  Run OpenRewrite `org.openrewrite.java.migrate.UpgradeToJava25` (Gradle plugin `org.openrewrite.rewrite`, applied only for this step) in its own commit, review every hunk, revert anything that touches encoding logic. Then manual fixes: `Thread.getId()` to `threadId()` (152), wrapper constructors to `valueOf` (87), `-Xlint:all` clean.
  *Accept:* no deprecation warnings left in core; golden tests unchanged.
  *Done as:* without OpenRewrite: its Gradle plugin (7.40 and 7.41) named a `rewrite-bom` that Maven Central did not have, so the recipe never ran. The migration is driven by javac instead: a CI run with `-Xlint:all` listed 573 warnings in the maintained code, and a script changed exactly the reported positions: 151 `Thread.getId()` to `threadId()`, 87 wrapper constructors to `valueOf` (checked: no identity comparison or locking on these values), 149 redundant casts removed, 141 doc comments that document nothing turned into block comments. By hand: four compound assignments with an implicit narrowing cast written out (same semantics), one harmless fall-through closed with a `break`, six fall-throughs that are defects marked and suppressed per method (F14 in the FSP translator, F15 in the harness; behaviour unchanged until P3.0). The generated ASN.1 classes compile as their own source set without lint and stay part of the main classes. All projects compile with `-Xlint:all,-this-escape -Werror`; `this-escape` (31 constructors) follows with P3.2 and P3.4.

- [x] **P2.3 jasn1 to asn1bean** (M)
  Switch to the maintained `com.beanit:asn1bean` (compiler and runtime), regenerate, adapt the translators.
  *Accept:* golden PDU tests byte identical, interop green. This step alone justifies P0.4.
  *Done as:* ASN1bean 1.16.0 (compiler and runtime, Apache 2.0, Java 21) replaces jASN1 1.11.2. The generated classes keep their public API; ASN1bean rewrote the decoders (indefinite lengths) and made the cached `code` field private, which no hand written code used. The translators only needed the package rename `com.beanit.jasn1` to `com.beanit.asn1bean`; the core bundle nests `lib/asn1bean.jar`. Before CI, both compilers were built from their tagged sources and run on the 25 modules, and the golden PDU transcripts were played against both: identical. The verification tests now pin the time zone to UTC (the transcripts print times in the default zone, the goldens were recorded in UTC). The Tycho baseline and the jar comparison are gone from CI: the generated classes no longer come from the same compiler, so comparing jars says nothing any more.

- [x] **P2.4 Test stack** (M)
  JUnit 4 tests to JUnit 6 (Jupiter), AssertJ, Awaitility for asynchronous assertions; JUnit Vintage removed afterwards.
  *Accept:* same test count, all green.
  *Done as:* the core's 28 test classes run on Jupiter (imports and lifecycle annotations; the one `@Test(expected = ...)` became `assertThrows`); JUnit 4, Hamcrest and the Vintage engine are gone from the build and from the checksums. `sle.java-library` adds Jupiter to every project's tests. AssertJ and Awaitility were not added: the converted tests compare plain values, and the asynchronous verification tests already wait on queues with time-outs, so neither library would be used yet. CI prints the test count per project (95 in the core, as before).

- [x] **P2.5 Dependency and plugin refresh** (S)
  Everything on current releases; update automation active.
  *Done as:* Gradle 9.9.2 (patch release with security fixes; wrapper jar unchanged), OSGi compile APIs `osgi.core` 8.0.0 and `org.osgi.service.component` 1.5.1 (the bundles' import ranges are explicit, so the manifests do not change). Checked current: bnd 7.4.0, JUnit 6.1.3, JaCoCo 0.8.15, ASN1bean 1.16.0, CycloneDX plugin 3.6.1, Felix SCR 2.2.18. The Foojay toolchain plugin is gone: with the Gradle daemon pinned to Java 25 it could not provision anything a developer lacks, and resolving it from the plugin portal failed in CI now and then. Job `dependencies` uses the Actions cache of `setup-gradle` for the same reason. Dependabot (P1.4) only runs from the default branch, so it starts once `main` is the default branch (owner action).

### Phase 3: best practices inside the implementation (behaviour preserving, small PRs)

- [x] **P3.0 Fix defects found by the safety net** (S each)
  One PR per defect listed in section 6a: a test that shows the defect, the fix, and the golden diff limited to the affected operations.
  *Accept:* golden diff reviewed and contains nothing else; interop green.
  *Progress:* F10 fixed first, because it made CI fail at random once the verification tests ran in every build.
  *Done as:* one commit per finding (F1 to F18, the last three found on the way), merged together in one pull request so CI ran the harness once for the whole set. Each commit has its test; every golden change was reviewed line by line, with a script that accepts only the lines a finding explains. Interop with jsle stays green; it now gets further than before and shows one more jsle defect (J5).

- [x] **P3.1 Logging** (M)
  `java.util.logging` to `System.Logger` (no dependency, works with SLF4J/Logback through the JDK bridge). Remove `System.out/err` from core. Default `ISLE_Reporter` that writes to `System.Logger`, so applications no longer have to implement one.
  *Done as:* 79 classes of core, si.config and osgi moved by a script (`Level` FINEST and FINER to TRACE, FINE to DEBUG, SEVERE to ERROR; INFO and WARNING unchanged). With the default `java.util.logging` backend the output stays the same: TRACE arrives there as FINER, DEBUG as FINE, and the bridge finds the calling class and method, so the harness transcripts, which contain the INFO and SEVERE lines, are unchanged (checked on `control-v2/raf5`). The two `java.util.logging` formatters stay: they configure the backend (osgi) and the harness console. `ESLE_LoggingReporter` is used when the application passes no reporter (`ESLE_APIBuilder`, `ESLE_Builder`). `System.out/err` remain only in the two command line programs (`Slecsexe`, `Sledflexe`) and their stub reporter and trace, where the console is the interface; no code path of an application writes to it.

- [x] **P3.2 Threads and timers** (L)
  The 9 `Thread` subclasses become `Runnable` tasks on named thread factories (`Thread.ofPlatform().name(...)`), `java.util.Timer` becomes a `ScheduledExecutorService`, clean interrupt and shutdown handling. Option for virtual threads where a thread mostly blocks on sockets.
  *Accept:* end-to-end and harness green; new soak test (one hour RAF at high frame rate, one hour CLTU) without thread or memory leak, run nightly.
  *Progress:* timers done. Every `EE_ElapsedTimer` was a `java.util.Timer`, a thread of its own, and every confirmed operation creates one for its return timeout, so each CLTU or FSP TRANSFER-DATA started and ended a thread. All timers now share one daemon scheduler thread; each expiry runs on a virtual thread, the expiries of one timer still one after the other, and a cancelled timer still cannot be started again. `EE_ElapsedTimerTest` (500 timers: 500 threads before, none now). The run flags of the remaining loop threads are volatile (as F9 found for the TCP sending thread). Local runs: all end-to-end tests and five harness procedures (`control-v1/SPR-1262`, `control-v2/raf5`, `cltu3`, `SPR-1254`, `control-v5/fsp2`) identical. Open: the thread classes as tasks on named factories, and the soak test.
  *Done as:* the 9 `Thread` subclasses are `Runnable` tasks on threads from `EE_Threads`, with the names they had (the TCP connection attempts got one); the timer of `EE_APISE_PRSI` too. `-Desa.sle.virtualThreads=true` makes them virtual threads; the build runs the end-to-end tests a second time that way (`e2eVirtualThreads`, part of `check`). Shutdown is clean: the communication server waits for its accepting thread and the receiving thread of every link it disconnects, and keeps a closed link until its receiving thread has seen the close. `SoakTest` (tag `soak`, task `:verification:soak -Psoak.minutes=60`, nightly workflow `soak`) runs RAF frames as fast as the user takes them (complete online) and CLTUs as fast as they are radiated, side by side, ends and binds both associations again twelve times, and fails when the threads or the heap after a collection grow or a session stops moving. Locally, two minutes: 16.8 million frames and 6600 CLTUs, 20 to 25 threads, heap flat. It found F36 at once; F35 and F37 showed up on the way.

- [x] **P3.3 Resource handling** (S)
  Sockets, streams and selectors in try-with-resources; `AutoCloseable` where an object owns a resource.
  *Done as:* the configuration files. `EE_Database` is `AutoCloseable`; `close()` can be called any number of times and `open()` closes a file still open. Every reader closes the file right after reading the values, on every path: before, the builders left the proxy file open when they started the local communication server or the values were bad, the proxy when its set-up threw, the communication server and the default logger programs on bad values. Two crashes found on the way: a missing service element configuration file ended in a NullPointerException from `close()` instead of `SLE_E_NOFILE`, and a missing service instance file in one from the parser's `finally` (now try-with-resources). Tests: `EE_DatabaseTest`, `ParserTest` (si.config). The sockets already close on their error paths; their lifetime belongs to the channel and thread rework of P3.2.

- [x] **P3.4 Remove global state** (L, highest risk in this phase)
  Replace the 19 static registries and 7 `getInstance(String)` singletons with one context object per API instance, passed down explicitly. `ESLE_APIBuilder` keeps working as a thin adapter.
  *Accept:* two independent API instances in one JVM without shared state; all checks green.
  *Done as:* the registries were already keyed by instance, so two instances shared no object; what was global was their lifetime (F34). Every registry has a `release(key)`, and both builders release their key from all of them at the end of `shutdown()` (`ESLE_InstanceRegistries`) and register themselves again in `initialise()`. Shutdown of the in-process communication server waits for its accepting thread, so nothing looks an instance up after its release. The only other mutable statics are a flag of a main program and constants that are never assigned. `InstanceRegistryTest` runs two providers and two users side by side, closes one pair while the other keeps working, and compares every static map of `esa.sle.impl` before and after; a second test shuts a builder down and initialises it again under its key. Not done: an explicit context object passed down through the legacy classes. With the lifetime fixed it would change about 75 call sites and every constructor between builder and link for no behaviour of its own; it can follow when the legacy code is reworked anyway (D4).

- [x] **P3.5 Security details** (S)
  `SecureRandom` for ISP1 credentials. Hash algorithms stay as they are (SHA-1 up to SLE version 4, SHA-256 for version 5, see `EE_SLE_SecAttributes.buildProtected`), otherwise interop breaks.
  *Done as:* the random number of the credentials comes from one `SecureRandom`, in the same range as before (0 to 2^31 - 2; the old `Math.abs(nextLong()) % max` could even be negative for `Long.MIN_VALUE`). Found on the way: generating and checking credentials logged the password in clear at debug level, three times; the log keeps the user name only. `EE_SLE_SecAttributesTest` checks both (the old code fails the second).

- [x] **P3.6 Static analysis** (M)
  Error Prone with NullAway (or SpotBugs), JSpecify annotations on public API, ArchUnit rules (new API must not expose `esa.sle.impl.*` types). Formatting rules only for new modules while D4 is "soft fork".
  *Done as:* Error Prone 2.52 runs in every library build. The code taken over from 5.1.8 gets the checks of error level only (generated ASN.1 code is left out); they found F30, F31 and F33 in the core, a help screen of the harness that printed array identities and a comma check done by provoking an exception. The convention plugin `sle.strict-checks` turns on every check, at its own severity and with `-Werror`, plus NullAway for the client and the testing module, whose packages are `@NullMarked` (JSpecify, compile only; the client bundle imports it optionally). What may be null in the API is marked `@Nullable`: start and stop times, radiation and production windows, some notification times, the peer and port of an `InstanceConfig`. The ArchUnit rule is `PublicApiTest` (reflection: no `esa.sle.impl` type in the public API, only `unwrap` returns `IUnknown`). No formatter yet: D4 is still "soft fork".

### Phase 4: the simplified API (additive)

Built only on `ccsds.sle.api.*`; no implementation changes needed. Lives in its own module `esa.sle.java.api.client` (D3). Covers all five services on the user side (D5); the provider side follows in Phase 5.

- [x] **P4.1 API design document** (M)
  README driven: write the target examples first, review them with you, then implement. Draft below in section 7.
  *Done as:* section 7 now shows the API as built; the README quick start is compiled by the build (`ReadmeExamples`). Changes against the draft: one `InstanceConfig` for all services instead of `RafInstance` (the peer and responder port default to the only ones configured, so `sle.raf(sii)` suffices); `onData` for frames and control words; `ReturnEvent` shared by RAF, RCF and ROCF; the delivery mode is the provider's and is read with `getParameter`, not set by the user.

- [x] **P4.2 Typed configuration** (M)
  Records with builders for local identity, peers (id, password, authentication mode), responder ports (host, port, heartbeat, dead factor, buffers), service instances. Loaders: from the legacy SE/proxy files, from SI files (`esa.sle.java.api.si.config`), from a flat property map (for Spring Boot or plain properties).
  Implementation step A: render the typed config into the existing text format and feed the existing parser (no risk). Step B, later: in-memory database without files.
  *Progress:* records with builders and step A are in (`SleConfig`, `Peer`, `ResponderPort`, `InstanceConfig`, `Secret`), with the property map loader `SleConfig.fromProperties`. `SleConfig.fromProxyFile` reads the identity, peers and ports of an existing proxy file (the role decides between foreign and local ports); the API's tuning values in it are not taken. A responder port has a list of addresses, as the proxy files allow: the user API connects to all of them at once and keeps the first connection (`ClientProviderReturnTest.redundantAddresses`); a provider listens on the port of the first one, on every interface. The service element file holds nothing the client takes from the application. Step B and the loader from SI files followed.
  *Done as (step B):* the API reads its configuration from an `EE_ConfigSource`: a file as before, or text the application holds. `EE_Database.open`, the `configure` of the service element and of the proxy and both builders take one; the overloads with file names stay and wrap a file. The client passes the rendered text in memory and writes no file any more. `ConfigSourceTest`: the client leaves no file in the temporary directory, and a provider on the CCSDS API starts from text whose files were deleted first and takes a BIND; `EE_DatabaseTest`: text and file give the same tokens. The parser is the same for both, so text and file cannot drift apart.
  *Done as (SICF):* `ServiceInstanceFile.read(path)` (or `parse(name, text)`) reads a service instance configuration file: the header (description, requester, creation date, file version) and one typed record per group: `Raf`, `Rcf`, `Rocf` and `Cltu` with the provider settings and permissions of their group, `Fsp` with the values every group has. `forProvider()` and `forUser()` give the `InstanceConfig` of either side (the peer is the initiator or the responder), and `SleProvider.raf(...)`, `rcf`, `rocf` and `cltu` take a record as it is. The values follow ESA's parser: `plop-in-effect` 0 is PLOP-1 and 1 is PLOP-2, `protocol-abort-clear-enabled = TRUE` is abort, `minimum-cltu-delay` in microseconds, times in CCSDS ASCII form A or B or `VOID`. A bad value, a repeated key, a group left open or text after `END_OBJECT` fail with file and line; an unknown key and an `END_GROUP` that names another group are logged as warnings, the second because ESA's REFASIM file `SICF_PERF_01_KIR1_01.DSN` closes `R-OCF-TS-P$1` with `END_GROUP = R-OCF-TS-P`. That file reads with four instances; it is not in the repository, the tests use a file of the same shape (`ServiceInstanceFileTest`), and `ClientServiceInstanceFileTest` binds a provider and a user set up from one file and reads its values back with GET-PARAMETER. The descriptors and parser of `esa.sle.java.api.si.config` stay for applications of 5.1.x; they read the same files after F39.

- [x] **P4.3 Lifecycle** (S)
  `SleUser` (and later `SleProvider`) is `AutoCloseable` and hides `initialise/start/terminate/shutdown`, instance keys, reporter and time source.
  *Done as:* `SleUser.start(config)` writes the two configuration files to a temporary directory (step A of P4.2), initialises and starts a builder under a unique key with the logging reporter, and `close()` releases the service instances (aborting what is bound), terminates, shuts down and deletes the files. Each service instance is `AutoCloseable` too.

- [x] **P4.4 Return services: RAF, RCF** (L)
  `bind()`, `start(...)`, `stop()`, `unbind()`, `getParameter(...)`, `scheduleStatusReport(...)` return `CompletableFuture` and fail with typed exceptions carrying the SLE diagnostic. Incoming data as records (`Frame` with `Instant earthReceiveTime`, antenna id, data link continuity, quality, data, private annotation) and a sealed `RafEvent` hierarchy for sync notifications, delivered to a listener or as a `Flow.Publisher` with configurable executor.
  *Done as:* `RafUser`, `RcfUser` on `ReturnUser<D>`; listeners only, no `Flow.Publisher` yet (a listener can hand the data to one). The client keeps the sequence counts and restarts them with every association; returns are matched to their invocation, so several operations can be on their way at once. `ClientReturnTest` runs both against a core provider in the same JVM; it found F19.

- [x] **P4.5 Forward service: CLTU** (L)
  `transferData(cltu, options)` returns a future per CLTU; async notifications (radiated, expired, production status, buffer empty) as sealed events; `throwEvent`, `getParameter`.
  *Done as:* `CltuUser` numbers CLTUs and thrown events itself, serialised so the order of the calls is the order on the wire, and continues from the provider's expected identification after a rejection. `Cltu` carries the radiation window, delay and notification flag. `ClientCltuTest`.

- [x] **P4.6 ROCF and FSP** (M each)
  Same pattern as RAF/RCF and CLTU: ROCF with its OCF records and GVCID/TC VCID selection, FSP with packet transfer, directives (`invokeDirective`) and its async notifications.
  *Done as:* `RocfUser` (`ControlWord`, `RocfStart` with control word type, TC virtual channel and update mode); `FspUser` with `FspPacket`, the sealed `FspDirective` set, `FspEvent` for every notification and typed `FspParameter`s. `ClientReturnTest`, `ClientFspTest`; the latter found F20.

- [x] **P4.7 Escape hatch** (S)
  `unwrap(Class<T>)` gives access to the underlying `ISLE_*`/`IRAF_*` interfaces for anything the facade does not cover.

- [x] **P4.8 Threading contract and back pressure** (M)
  Documented: which thread calls callbacks, what happens when a consumer is slow, how the transfer buffer maps to back pressure.
  *Done as:* the README states it for both sides. User side: listeners and future completions run on the API's receiving thread in the order the provider sent; a slow listener is back pressure in complete online delivery and discarded data (`ReturnEvent.DataDiscarded`) in timely online delivery; listener exceptions are logged. Provider side: policies and listeners run on the receiving thread and the return goes out when the policy returns; `transferData` blocks while the user's buffer is full in complete online delivery (`ClientProviderReturnTest.completeOnlineLosesNothing`, 300 frames to a slow user); reporting calls are thread safe.

- [x] **P4.9 Typed diagnostics** (S)
  A user that reacts to a rejection (retry an association that is already bound, give up on one it may not bind) should not compare text.
  *Done as:* `SleException.rejection()` and `rejection(Class)` give the diagnostic of a negative return as a value of the sealed `Rejection`: the enums the provider side already rejects with (`BindRejection`, `StartRejection`, `ThrowEventRejection`, `CltuProvider.StartRejection` and `TransferRejection`, `FspProvider.StartRejection`, `TransferRejection` and `DirectiveRejection`) and three new ones (`CommonRejection`, `ParameterRejection`, `StatusReportRejection`). Empty when the API refused the operation, the association ended first or the diagnostic could not be decoded. The text is unchanged. `DiagnosisTest` maps every diagnostic of every service and checks that each rejection can arrive; the end-to-end tests check the rejection next to the text.

*Phase acceptance:* README quick start under 30 lines for a RAF user and a CLTU user; the end-to-end scenarios from P0.5 also exist in a version written against the new API and pass.

### Phase 5: provider side and test support

- [x] **P5.1 Provider facade for RAF, RCF, CLTU** (L): accept binds, feed frames, receive CLTUs, report status; same style as the user API.
  *Progress:* `SleProvider`, the base `ProviderInstance` (BIND policy, UNBIND, aborts, association events, sequence counts) and `ReturnProvider` for RAF, RCF and ROCF (START policy with `StartRejection`, STOP listener, `transferData` with back pressure in complete online and offline delivery, loss of frame sync, production and lock status, end of data; `ReturnProviderSettings`, RCF's permitted channels, `RocfPermissions`). `ClientProviderReturnTest` runs both sides on the client API: RAF timely online with a rebind, 300 frames complete online with a slow user, rejecting policies, RCF with a channel the API refuses (found F25), ROCF with a refused update mode, OCFs, production change and status report. `CltuProvider` checks the sequence of the CLTU identifications and keeps account of its buffer; the application decides on each CLTU and reports radiation started, radiated or not radiated, production and uplink status and completed events; START and THROW-EVENT have policies. `ClientProviderCltuTest` (found F26): a CLTU that does not fit the buffer and is sent again, radiation, buffer empty, expiry, events, CLCW parameters, status report.
- [x] **P5.2 Provider facade for ROCF and FSP** (M each).
  *Progress:* ROCF is in (see P5.1). `FspProvider` checks that packets come in sequence, are whole TC space packets of a permitted APID and fit the buffer; the application decides on each packet, directive and event and reports processing started, radiated, acknowledged, not started, production status (the packets a change costs are named for it), VC aborted, directive executed or failed (a parameter directive updates what GET-PARAMETER reports) and completed events. `FspProviderSettings` with a builder covers the virtual channel, MAPs, packets, buffer, blocking, multiplexing, CLCW and the initial FOP. THROW-EVENT types are shared with CLTU (`ThrownEvent`, `ThrowEventRejection`, `EventResult`). `ClientProviderFspTest` (found F27, F28, F29): an event before any packet, AD and BD packets on two MAPs, rejections by APID, buffer and MAP, radiation, acknowledgement, buffer empty, expiry, an executed and a failed directive, losing AD with a waiting packet, parameters and status report.
- [x] **P5.3 Test support module** (M): JUnit extension that starts an in-JVM provider on a free port, so downstream applications can test their SLE client without a ground station.
  *Done as:* `esa.sle.java.api.testing`. `SleTestEnvironment` starts a `SleProvider` on a free port with generated identifiers and passwords and gives the matching user configuration (and a user API on demand, closed with it); `SleProviderExtension.perClass()` or `perTest()` manages it for JUnit and resolves `SleProvider`, `SleUser` and `SleTestEnvironment` parameters; `@Nested` classes share the provider of their class. JUnit is compile only: the consumer brings it. On the way the client checks identifiers (3 to 16 characters) and passwords (6 to 16 octets) when the configuration is built, as the API's configuration files require; before, a wrong length surfaced as `SLE_E_CONFIG` at start with the cause only in the log.

### Phase 6: integrations (optional)

- [ ] ~~**P6.1 Spring Boot starter** (M): `@ConfigurationProperties` mapped to the typed config, managed lifecycle, health indicator (association state), Micrometer metrics (frames, CLTUs, buffer fill, bind failures).~~ Dropped: the owner runs several API instances side by side and configures them in code; one SLE configuration in `application.yml` does not fit.
- [ ] **P6.2 JPMS** (M): `module-info.java` for `esa.sle.java.api.client` and, if feasible, the core.
- [ ] **P6.3 JFR events** (S) for PDU send and receive.

### Phase 7: release and documentation

- [x] **P7.1 Publishing** (S): GitHub Packages on tag, signed tags, SBOM attached, release notes generated from `CHANGELOG`.
  *Done as:* version 6.0.0 (D7). Convention plugin `sle.publish` (core, si.config, osgi, client, testing; not the harness): sources and Javadoc jars, a POM with licence and repository, GitHub Packages as the repository. Workflow `release` on a tag `v<version>`: checks tag against `gradle.properties`, builds and tests, publishes, and attaches jars, sources, Javadoc and an SBOM per module to the GitHub release. The release notes are `docs/releases/<version>.md`: `CHANGELOG` is the contributor notice the licence asks for, not a list of changes. CI runs `publishToMavenLocal` and prints the POMs on every pull request. The tag itself is the owner's (tag pushes are blocked from the workspace; a signed tag or the GitHub release page).
- [ ] **P7.2 Documentation** (M): README quick start, migration guide 5.1.x to 6.x, architecture overview (layers: wire, CCSDS API, client API), Javadoc.
  *Progress:* README quick start (user and provider side, testing), [docs/MIGRATION.md](docs/MIGRATION.md) and [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) are in; the guide is for 6.0. Javadoc jars are built and published with P7.1; doclint checks the comments of the new modules (`all,-missing`), the code from 5.1.8 is documented as it is.
- [ ] ~~**P7.3 Upstream contributions** (S): offer small, uncontroversial fixes found on the way back to `esa/sleapi-j` via pull request, as their `CONTRIBUTING.md` asks.~~ Dropped (D8).

### Phase 8: SLE version 6 (USLP) and CSTS

Research: [docs/SLE6-USLP-CSTS.md](docs/SLE6-USLP-CSTS.md) (sources, wire changes, places to change, test plan, open points). Decisions D9 to D11 (section 5).

- [x] **P8.1 SLE version 6** (M): RAF 911.1-B-5, RCF 911.2-B-4, ROCF 911.5-B-4, CLTU 912.1-B-5. BIND version 6, USLP channels (TFVN 12, 16-bit spacecraft ID), RCF requested GVCID as a plain GVCID; opt in per service instance, default stays 5. Golden PDUs, end to end sessions, version mismatch.
  *Done as:* `EE_SLE_ServiceVersions` holds which service has which version (RAF, RCF, ROCF and CLTU up to 6, FSP up to 5, ROCF and FSP without 3) for the operation factory, the service element and the proxy file (`SRV_VERSION` may list 6). The RCF ASN.1 has a version 6 GET-PARAMETER return (`RcfGetParameterReturnPduV6`) whose requested GVCID is a plain `GvcId`; this is the only change on the wire besides the BIND version (`pdu/rcf-v6.txt` differs from `pdu/rcf-v5.txt` in that one PDU). The RCF, ROCF and CLTU structures carry the version 6 ranges as comments, since BER does not encode them. START and GET-PARAMETER of RCF, ROCF and CLTU accept a USLP channel (frame version 12, spacecraft ID up to 65535, VC 0 to 63) in version 6 only; TM and AOS channels keep their ranges. A provider may list USLP channels in its permitted sets in any version: a user of version 6 sees them, a user of version 5 or older sees the other channels only, and a USLP CLCW channel is 'not configured' for a CLTU user of version 5 (rejected as unknown before version 5, which has no 'not configured'). Before START, RAF version 6 reports the first permitted frame quality, not ESA's 'undefined' (911.1-B-5, table 3-11). Client API: `InstanceConfig` takes 1 to 6, `SleUser` and `SleProvider` refuse a version the service does not have (FSP 6, ROCF 3) with the reason, `Gvcid.uslpVirtualChannel(...)`/`uslpMasterChannel(...)`, a USLP START on an instance below version 6 fails with the reason before anything is sent, `ServiceInstanceFile` reads `service-version-number = 6` and USLP channels such as `(40000,12,1)`. Tests: PDU transcripts of all services in version 6 (`pdu/*-v6*.txt`, FSP v6 is a rejection as FSP v3), USLP channels in RCF, ROCF and CLTU versions 5 and 6 with the argument checks the service instance runs (`pdu/*-v5-uslp.txt`, `pdu/*-v6-uslp.txt`, including a master channel with all 64 VCs), version 6 sessions in the four lifecycle tests, `UslpEndToEndTest` (one provider with TM and USLP channels serving users of version 6 and 5; a provider whose proxy file stops at 5 rejects a version 6 BIND with 'version not supported'), `ClientProviderReturnTest.rcfVersionSixUslp`, unit tests in core and client. F40 to F42 were found on the way and fixed.
- [x] **P8.2 jsle version 6** (S): J10 in the fork Xavjer/jsle (BIND 6, RCF GET-PARAMETER encoding); the interop test runs version 6.
  *Done as:* J10 in `Xavjer/jsle` 1.2.0-xavjer.3. `JsleInteropTest` runs RAF, RCF and CLTU in versions 2 to 6 in both directions (30 cases, 21 before): jsle as provider in versions 5 and 6 is new. Version 6 sessions use a USLP channel (frame version 12, spacecraft 40000) for the RCF START, the RCF permitted GVCID set and the CLTU CLCW channel; both sides read the version 6 RCF requested GVCID. The transcripts of versions 2 to 5 did not change.
- [x] **P8.3 CSTS base** (M): fork esa/cstsapi-j (framework 921.1-B-1 and B-2, Monitored Data); Gradle, Java 25, pinned dependencies, CI.
  *Done as:* fork `Xavjer/cstsapi-j`, branch `2.0`, version `2.0.13-xavjer.1` (released as part of `v2.0.13-xavjer.3`). Gradle 9.9.2 with version catalog and dependency verification, Java 25 toolchain, OSGi bundle by bnd (same symbolic name, exports `esa.*`, `b1.*`, `b2.*`). jASN1 1.11.3 at run time; the jASN1 compiler only checks in the build that `src-gen` matches the ASN.1 modules. The binary jar, the bundled compiler and ANTLR, the Maven files and the Eclipse launchers are gone. CI on every push, release workflow as for jsle (GitHub release with jar, sources and POM). ESA's 595 tests run unchanged; the first CI runs failed one to eight of them per run, different ones each time: C1 to C3 (section 6c) were the cause, fixed with `RebindTest` and `BindDiagnosticTest`. The fork's `CHANGELOG.md` lists every change.
- [x] **P8.4 Tracking Data** (M): 922.2-B-2 on the fork. Needs the ASN.1 annexes of the book as a file.
  *Done as:* `2.0.13-xavjer.2` (released as part of `v2.0.13-xavjer.3`). ASN.1 of 922.2-B-2 annexes C to E taken from the book (typing errors corrected and listed in the file), classes generated by jASN1 1.11.3 and checked by the build. Buffered Tracking Data Message Delivery, provider and user, derived from Buffered Data Delivery: the TDM header in the positive START return ('unable to comply' while the provider has none), one TDM atomic segment per TRANSFER-DATA with the time tag of its measurement, the tracking data types readable through Information Query. The open point of the research (the book names version 1 and 2 for the service) is settled by the issues: version 1 on framework issue 1, version 2 on issue 2; `TrackingDataTest` runs both. C4 to C6 (section 6c) were found on the way: issue 2 GET, cyclic reports and notifications by label did not work at all.
- [x] **P8.5 Forward Frame** (L): 922.3-B-1 on the fork. Needs the ASN.1 annexes of the book as a file.
  *Done as:* `2.0.13-xavjer.3` (GitHub release `v2.0.13-xavjer.3`). ASN.1 of 922.3-B-1 annexes B to F, generated classes. Framework issue 2 only (service version 1), as the book defines it. Sequence-Controlled Frame Data Processing (negative returns 'invalid GVCID', 'frame too short', 'frame too long', input-queue-size in the START), Buffered Frame Data Processing (the same checks as events carrying the data-unit-id, three parameters in the START, timely and complete transfer mode), Master Throw Event (refused while disabled and for procedures of the service), the counters of all three. Masks for TC, AOS and USLP frames. `ForwardFrameTest` runs each procedure end to end, `FrameCheckTest` the checks of the three kinds of frame. The framework procedures underneath had not been used on issue 2 before and had not worked in parts on either issue: C7 to C22 (section 6c). The upstream problem left open there, an abort while the peer closes the connection, is C23 of `2.0.13-xavjer.4` (P8.6).
- [x] **P8.6 CSTS client API** (M): the user side of the three services as simple to use as `esa.sle.client`, and what it needs from the framework.
  *Done as:* `2.0.13-xavjer.4` (not released yet). Package `esa.csts.client` in the fork: the configuration in code (`CstsConfig`, `CstsPeer`, `CstsPort`), `CstsUser` for the API, `MonitoredDataUser` (cyclic reports, queries, notifications), `TrackingDataUser` (START with the TDM header, segments, tracking data types) and `ForwardFrameUser` (frames numbered by the client, reset, directives through Master Throw Event). Operations return futures; a rejection fails with `CstsException`, whose `detail()` is the diagnostic the API decoded (frame diagnostic, out of sequence, bind diagnostic and so on). After a rejected frame numbering continues where the provider expects it, as with CLTUs. Values stay the API's own types. `CstsClientTest` runs each service against the providers of the API. Found on the way: C23 to C26 (section 6c), two of them hangs of the framework when an application sends while the provider answers or aborts.

---

## 6a. Defects found by the safety net

Frozen as current behaviour in the golden files. Each fix is its own step (P3.0) with a failing test first and a reviewed golden diff, and is offered upstream (P7.3).

| ID | Found in | Defect | Effect |
|---|---|---|---|
| F1 | P0.4 | `EE_APIPX_Asn1SleTranslator.encodeScheduleSRReturnOp`: the negative branch builds the result but never calls `setResult`. | Every rejected SCHEDULE-STATUS-REPORT return fails with a NullPointerException while encoding, for all services and versions. The user never gets the rejection and runs into the return timeout. **Fixed (P3.0):** the negative result is set; rejected SCHEDULE-STATUS-REPORT returns now reach the user with their diagnostic (golden PDU transcripts of all services and versions updated, nothing else changed). |
| F2 | P0.4 | `EE_APIPX_Asn1SleTranslator.encodeStopReturnOp`: the negative branch encodes `getResult().getCode()` (1) instead of the diagnostic (100 or 127). | A rejected STOP carries an invalid CCSDS diagnostic on the wire; this library's own decoder then fails with a NullPointerException. **Fixed (P3.0):** the diagnostic is encoded (100 duplicate invoke id, 127 other reason) and decodes again. |
| F3 | P0.4, P0.5 | GET-PARAMETER for parameters a version does not have: the user API sends the request, the provider cannot encode the return (`minimum reporting cycle` in RAF, RCF, ROCF, CLTU before v5; `permitted frame quality` in RAF before v5; several FSP parameters). | No return at all; the user runs into the return timeout and aborts the association (`e2e/raf-get-parameter-unknown-in-v4.txt`). **Fixed (P3.0):** two causes. The provider service element answered with a positive result it could not encode; it now answers `unknown parameter` for every parameter the version does not have (`EE_APISE_ParameterVersions`, all five services). And the user aborted the association on every negative GET-PARAMETER return, whatever the diagnostic, because `verifyReturnArguments` compared the returned with the requested parameter also for a rejection; the five GET-PARAMETER operations now check parameters of positive returns only. `ParameterVersionsTest` holds the table against the PDU translator for every service, version and parameter; `e2e/raf-get-parameter-unknown-in-v4.txt` now shows the rejection arriving. |
| F4 | P0.5 | A PEER-ABORT sent by the user does not reach the provider application. | The provider service instance stays `bound` for at least 65 s. Only with both sides in one JVM: with separate processes (`harness/control-v5/raf5.txt`) the provider receives it. To be analysed before P3.0 decides whether there is anything to fix. **Fixed (P3.0):** the TML sends a PEER-ABORT as one urgent byte. Java reads urgent data inline, so a receiving instance of this library read that byte as the first byte of the next 8 byte TML header and waited for the rest, until the sender closed the connection when its CPA timer expired (heartbeat receive period, longer than 65 s here). In separate processes the user process ended and closed the socket sooner. The sender now half-closes the connection after the urgent byte, so the byte is the last one of the stream and the receiver recognises the abort at once; peers that read urgent data out of band see the same byte followed by the close they expect anyway. `e2e/raf-peer-abort-by-user.txt`: the provider gets the PEER-ABORT with its diagnostic within 5 s and is unbound. |
| F5 | P0.5 | RAF, RCF and ROCF status reports always report 0 frames (and 0 OCFs). Nothing calls the setters; `IRAF_SIUpdate`/`IRCF_SIUpdate` offer no way to report them. | Users cannot monitor delivery through STATUS-REPORT. To be confirmed against the service API specifications (CCSDS 915.x) before fixing. **Fixed (P3.0):** the counting exists (`updateStatusInfo` of the return providers counts every TRANSFER-DATA of a transmitted buffer), but never ran: the Java proxy reports a queued or suspended buffer as an exception and returns normally when it sent the buffer at once, so the service element got `S_OK` where the C++ API returned `SLE_S_TRANSMITTED`, and only that code was checked. Both now count as transmitted. The e2e status reports show 5 frames (RAF, all error free), 4 (RCF) and 4 OCFs (ROCF) after 5, 4 and 4 deliveries. The ROCF processed frame count stays the application's (`IROCF_SIUpdate.setNumFramesProcessed`). |
| F6 | P0.4 | FSP GET-PARAMETER `APID list` cannot be encoded in versions 2 and 4, while version 1 works. | Same symptom as F3 for a parameter all versions have. **Fixed (P3.0):** the encoder of versions 2 to 4 built the version 5 types; for the APID list, the one alternative whose type differs, it never created the list (NullPointerException), and with the list created the bytes were the version 5 CHOICE, which the version 2 to 4 decoder rejects. That encoder now uses the version 2 to 4 types. Found on the way and fixed with it: VC multiplexing control with a polling vector failed in versions 1 to 4 (NullPointerException), FIFO in versions 1 to 4 and blocking timeout off in versions 2 to 5 encoded an empty CHOICE. One mux control encoder serves all versions; `pdu/fsp-v*-blocking-off.txt` (renamed from `-blocking-usage`) adds the timeout. |
| F7 | P0.4, P0.5 | FSP ASYNC-NOTIFY uses wrong CHOICE tags (all versions): `packet processing started` is sent as [15] (action list not completed), `no invoke directive capability` and `event condition evaluated to false` as [17] (invoke directive capability). | The user is told the opposite of what happened; e.g. `IFSP_SIUpdate.packetStarted` arrives as "action list not completed" (`e2e/fsp-lifecycle.txt`). **Fixed (P3.0):** `packet processing started` [0] with its packet list, `no invoke directive capability` [7]; `event condition evaluated to false` [16] came with F14. Golden FSP transcripts: only these three notifications changed. |
| F8 | P0.3 | `initiateOpInvoke` can block the calling thread forever in `EE_APIOpSequencer.serialise`, which suspends a caller until its sequence count is next and the previous operation is done; there is no timeout. | `control-v1/SPR-1262`: the user harness hangs on an immediate SCHEDULE-STATUS-REPORT for FSP version 1 (main thread stack in the transcript). Cause still open: a gap in the procedure's sequence counts or an earlier operation that never completes. **Fixed (P3.0):** the cause was F18: the user rejected an ASYNC-NOTIFY of the provider and aborted the association. An abort resets the sequencer to count 1, the harness went on with 5, and the sequencer waited for 1 to 4, which never came. After a reset or a PEER-ABORT the sequencer now rejects any count but the first of a new association at once with `SLE_E_SEQUENCE`: no valid operation can precede the BIND of the next association, so nothing is lost. `EE_APIOpSequencerTest` covers it (the old code hangs there). With F18 fixed the procedure runs to its end: `control-v1/SPR-1262` shows the immediate SCHEDULE-STATUS-REPORT answered, STOP, UNBIND and a clean shutdown. |
| F9 | P0.3 | `ESLE_APIBuilder.shutdown()` returns `S_OK` while a service instance is still bound; the communication threads (`EE_APIPX_TCPCommMng` receiving/sending, a `Timer`) keep running. | The JVM does not exit (`control-v2/SPR-1254`). **Fixed (P3.0):** not `shutdown` itself but three leaks that outlived it. (1) After a local PEER-ABORT or release the TML channel is in its closing state; when the peer then closed the connection, or the CPA timer expired, the state moved to closed without releasing the channel, so its socket and its sending thread stayed for good. Every transition to closed in the closing and peer aborting states now releases the channel. (2) The sending thread checked a non-volatile flag and could miss its stop. (3) Every `EE_ElapsedTimer` ran a non-daemon `java.util.Timer` thread, so a timer that was never cancelled (here the return timer of an UNBIND still pending) kept the JVM alive; they are daemon threads now, as is the latency timer of the return providers. `control-v2/SPR-1254` and `control-v51/rocf3` no longer list a lingering `Timer` or communication thread. That every timer is a thread of its own stays a topic for P3.2. |
| F10 | P0.3, P0.5 | Now and then an expected return never reached the user application: the user service instance registered the pending remote return only after its call into the proxy came back, and a fast peer's return, processed on the proxy's receiving thread in that gap, was discarded as unsolicited (`EE_APISE_ServiceInstance.initiatePxyOpInv`, `doInformOpReturn` = `SLE_E_UNSOLICITED`). Seen as FSP GET-PARAMETER and CLTU SCHEDULE-STATUS-REPORT returns missing in the end-to-end tests, in CI about one run in four, locally in more than half of the FSP runs. | **Fixed (P3.0):** the pending return and its timer are registered before the invocation is passed to the proxy and removed again if the invocation fails. `ImmediateReturnTest` (300 GET-PARAMETER round trips) failed in every run before the fix. |
| F11 | P0.6 | Yes/no parameter values are inverted on the wire: the CLTU translator puts `SLE_YesNo.getCode()` (no = 0, yes = 1) into GET-PARAMETER fields that the ASN.1 defines as `yes (0), no (1)` (`bit-lock-required`, `rf-available-required`) and reads them back the same way. The FSP translator follows the same pattern (`directive-invocation-enabled`/`-online`, `bit-lock-required`, `rf-available-required`). | Two instances of this library agree with each other, other implementations do not: a CLTU provider configured with bit lock required = yes reports "no" to jsle (`interop/cltu-v4-jsle-user.txt`). **Fixed (P3.0):** one mapping (`EE_APIPX_Asn1YesNo`) for every yes/no, enabled/disabled and present/absent parameter of CLTU and FSP (bit lock required, RF available required, directive invocation enabled and online, segment header, throw event operation), used by encoders and decoders. Golden PDUs: 29 values changed, each only in its last byte; the decoded values stay the same because both sides were inverted. |
| F12 | P0.6 | `EE_APIPX_Asn1CommonTranslator.decodeTime` accepts only `ccsdsFormat`; a `Time` in `ccsdsPicoFormat` decodes to null and the PDU is rejected. Earth receive times are decoded elsewhere and accept both. | jsle answers a CLTU START in versions 3 and 4 with a pico-second start time; this library aborts the association with "encoding-decoding error" (`interop/cltu-v3-jsle-provider.txt`). Which versions allow `ccsdsPicoFormat` there is to be checked against CCSDS 912.1. **Fixed (P3.0):** `decodeTime` accepts both alternatives of `Time`, and conditional times go through it too (they failed with a NullPointerException on a pico-second time). Where the service version has no picoseconds (RAF, RCF, CLTU before 3; ROCF, FSP before 2) the time is reduced to microseconds, as for earth receive times. Encoding is unchanged: this library still sends microseconds. Golden `pdu/cltu-v{1..5}-picosecond-times.txt` rewrites a START return to pico-second times. |
| F13 | P1.1 | `EE_CLTU_StatusReport` checks with Java `assert` in its getters that a CLTU was radiated (`getRadiationStopTime`, `getCltuLastOk`); its own unit test `EE_APISE_CLTU_LastOKTest.testSetUpReport` calls them without one. | The 5.1.8 unit tests pass only with assertions off (Tycho's default); the Gradle build keeps them off for parity. P3 decides whether the getters or the test are wrong. **Fixed (P3.0):** the test was wrong: it read values the API defines only after a CLTU was processed or radiated. It now checks the count, and two new tests cover the report after a radiation. The getters keep their assertions; the one of `getRadiationStartTime` had an operator precedence error that made it nearly always true and now checks the same as its siblings. The preconditions are documented in `ICLTU_StatusReport` and `ICLTU_AsyncNotify`. The core unit tests run with assertions on again (Gradle default), which also checks the other 127 assertions of the core. |
| F14 | P2.2 | Two missing `break`s in `EE_APIPX_Asn1FspTranslator`, found by `-Xlint:fallthrough`: GET-PARAMETER `blocking-usage` (V1 and V4 encoders) sends `notPermitted` as `invalid`, and the ASYNC-NOTIFY encoders set the `invokeDirectiveCapabilityOnThisVC` alternative in addition to `eventConditionEvaluatedToFalse`. | Kept (marked in the code) until P3.0 fixes them with a test each. **Fixed (P3.0):** both `break`s added. New transcripts `pdu/fsp-v*-blocking-usage.txt` (now `-blocking-off`) show `not permitted` (1) on the wire in versions 1, 2 and 4, where it was `invalid` (-1). |
| F15 | P2.2 | Two missing `break`s in the harness: in `EE_SYSTST_RAFAssocClient.startUIF` the protocol abort command also sends the pending return; in `EE_SYSTST_RAFSIClient.autoSendTD` a suspended send prints `Error!` after handling the event. | Harness only; the golden transcripts contain the resulting output. Fixed together with the goldens in P3.0. **Fixed (P3.0):** both `break`s added (and a third, harmless one in the same switch that `-Xlint:fallthrough` reported once the suppression was gone); the harness goldens follow. |
| F16 | P3.0 | `FSP_BlockingUsage.toString()` returns `null`: the constructor never stores the message, so every print of a GET-PARAMETER shows `Blocking usage : null`. | Cosmetic, but it is in every FSP transcript; fixed together with a golden update of its own. **Fixed (P3.0):** the message is stored; transcripts show `permitted`, `not permitted` or `invalid`. |
| F17 | P3.0 | RCF TRANSFER-DATA with a private annotation: the encoder passes the annotation bytes to the generated CHOICE as if they were its BER encoding, so the raw bytes go on the wire instead of `notNull [1] OCTET STRING`. RAF does it right. | Every RCF frame with a private annotation is undecodable for the user (`pdu/rcf-v*.txt`, TRANSFER-BUFFER: `SLE_E_INVALIDPDU`); without annotation RCF works. **Fixed (P3.0):** the annotation is set as `notNull`, as in RAF; the PDU goldens of all RCF versions show the transfer buffer decoded (each TRANSFER-BUFFER PDU changed only in the annotation and the lengths around it). |
| F18 | P3.0 | FSP provider: a production status change from operational AD and BD to interrupted without affected packets sends a TRANSMISSION MODE CAPABILITY CHANGE without the FOP alert the application gave (`EE_APISE_FSP_PFSI`); the value goes out as -1. | The user rejects the notification as incomplete and aborts the association (`control-v1/SPR-1262`). **Fixed (P3.0):** the FOP alert is passed on as in the other capability changes; the user now receives `terminate AD`. |
| F19 | P4 | RCF and ROCF GET-PARAMETER `permitted-gvcid-set`: the encoders group virtual channels by spacecraft and version, and the search for a group also matches a master channel entry of the same spacecraft. A virtual channel listed after its master channel is added to the master channel entry, which is encoded as master channel only, so the virtual channel is lost (`EE_APIPX_Asn1RcfTranslator`, `EE_APIPX_Asn1RocfTranslator`, all versions). | Found by the client test of RCF (Phase 4); the PDU and e2e goldens had recorded the short set. **Fixed:** only virtual channel groups are searched; the PDU goldens now carry a second master channel composition with the virtual channels, and the e2e transcripts list them. |
| F20 | P4 | FSP TRANSFER-DATA `blocking`: the encoder writes `BlockingUsage` 0 (permitted) for "no" and 1 (not permitted) for "yes"; the decoder reads it the way the ASN.1 defines it, so a provider of this library sees the opposite of what the user asked (`EE_APIPX_Asn1FspTranslator`, all versions). | Found by the client test of FSP (Phase 4); the PDU and e2e goldens had recorded "no" sent and "yes" received. **Fixed:** "yes" is encoded as permitted (0); the goldens show the value the user set. |
| F21 | P4 | The association proxy and the channel proxy check their link for null and then use the field again; another thread can release the link in between. A PEER-ABORT that arrives while the other side aborts too ends in a NullPointerException on the TCP receiving thread (`EE_APIPX_AssocPxy.rcvPeerAbort`), which then dies without cleaning up and keeps the JVM alive. | Seen in the client tests when both ends abort on close. **Fixed:** the field is volatile and read once where it is checked and used (`EE_APIPX_AssocPxy`, `EE_APIPX_ChannelPxy`). |
| F22 | P4 | A user that binds again as soon as it has the UNBIND return (or a PEER-ABORT) can hang in 'bind pending'. The service instance told the application first and cleaned up afterwards, while the application could already invoke from its callback: the BIND left with the old sequence count, the proxy's sequencer (reset by the UNBIND) answered `SLE_E_SEQUENCE`, which the association does not report (F23), so the BIND was silently dropped; or the BIND went out and the late cleanup removed its pending return, so the provider's positive return was discarded as unsolicited. Present in 5.1.8 (with the old sequencer the BIND blocked instead). | Found by the client test of RAF (rebind after UNBIND), reproduced in 2 to 33 rounds by a probe. **Fixed:** at the end of an association (`EE_APISE_USI` UNBIND return and PEER-ABORT, `EE_APISE_PSI` PEER-ABORT) the service instance cleans up first and then passes the operation on, with the sequence count it would have had. `RebindTest` (30 rounds of BIND and UNBIND; fails within a few rounds without the fix). |
| F23 | P4 | `EE_APIPX_Association.initiateOpInvoke` throws only for `SLE_S_SUSPEND` and `SLE_S_QUEUED`; any other failure of the pre-processing or the state processing (`SLE_E_SEQUENCE`, `SLE_E_PROTOCOL`) is dropped, and the service instance reports success to the application. | **Fixed:** every result but `S_OK` and `SLE_S_TRANSMITTED` reaches the service instance, which drops the pending return of a failed invocation and passes the failure to the application. |
| F24 | P5 | A provider started with `ESLE_APIBuilder` and the in-process communication server starts the default logger without giving it a reporter, so `connect` fails with `SLE_E_CONFIG`: every start reports the alarm "Cannot start the local default logger" (it is in many harness transcripts) and the log records of the communication server go nowhere. | **Fixed:** both builders give the default logger their reporter before it connects. The alarm is gone, and the records of the communication server reach the application. A connected default logger needed three more changes: shutdown releases its link (the registries kept it, and with it a 20 MB pipe buffer per closed instance: JsleInteropTest ran out of heap); the in-process communication server disconnects its links before it closes its server socket (closing a local server socket closes the accepted sockets, which logged "Link disconnection detected" at every shutdown), starts a link before shutdown can see it and waits for its accepting thread, so nothing of it runs after its shutdown returned; and the end of the logging link is not reported as a broken link to the application, since the application closes it itself when it terminates. |
| F25 | P5 | RCF START return: the encoder has no case for the diagnostic `invalid GVCID`, so it goes out as -1. The user API finds the return inconsistent and aborts the association; the provider API itself sends this diagnostic when a user asks for a channel that is not permitted (`EE_APIPX_Asn1RcfTranslator`, all versions). | Found by the RCF provider test of the client API; the PDU golden had recorded the -1. **Fixed:** the diagnostic is encoded as 5. |
| F26 | P5 | `ICLTU_SIUpdate.cltuNotStarted` throws a `SleApiException` at its end in every case, `S_OK` included, so a provider application cannot tell success from failure (`EE_APISE_CLTU_PFSI`). | Found by the CLTU provider of the client API. **Fixed:** thrown only for a failure. The harness takes the result code from the exception, so its transcripts do not change. |
| F27 | P5 | FSP ASYNC-NOTIFY with no packet processed yet: the encoder leaves the CHOICE `packet-last-processed` empty instead of selecting `noPacketProcessed` (`EE_APIPX_Asn1FspTranslator`, versions 1 to 4 and 5). | Encoding fails and the provider aborts the association, for example when an event completes or the production status changes before the first packet. Found by `ClientProviderFspTest`. **Fixed:** `noPacketProcessed` as in the status report. |
| F28 | P5 | FSP ASYNC-NOTIFY `positive confirm response to directive`: the decoder also takes the directive identification as a FOP alert code (`EE_APIPX_Asn1FspTranslator`). | The operation then has a FOP alert it must not have, the user finds it inconsistent and aborts the association: every executed directive cost the association. Found by `ClientProviderFspTest`. **Fixed:** no FOP alert for a positive confirmation. |
| F29 | P5 | FSP provider: whether a production status change is announced as `production operational` depends on the last notification sent in the association, not on the old status (`EE_APISE_FSP_PFSI.productionStatusChange`). | The first change between two operational states of an association (AD and BD to BD: AD lost) goes out as `production operational`, without the TRANSMISSION MODE CAPABILITY CHANGE and without naming the packets it discarded. Found by `ClientProviderFspTest`. **Fixed:** `production operational` only when the old status was not operational. |
| F30 | P3.6 | `EE_SLE_Time.setDateAndTime` and `setTime` with 4 to 8 decimals: the sub-millisecond digits were padded to the wrong width and the result dropped (`String.format(...)` without assignment). | `00.123456` became 456 picoseconds instead of 456 microseconds; the microseconds of the CDS time were 0. Found by Error Prone (ReturnValueIgnored). **Fixed:** padded to nine digits; `EE_SLE_TimeTest.subMillisecondDigits`. |
| F31 | P3.6 | `IEE_SLE_Operation.unlock()` called itself. | A StackOverflowError for every caller. Found by Error Prone (InfiniteRecursion). **Fixed:** releases the operation's lock; `IEE_SLE_OperationTest`. |
| F32 | P5 | `EE_APISE_ServiceInstance`: `initiateOpInvoke`, `initiateOpReturn`, `informOpInvoke` and `informOpReturn` take the service instance lock and release it at the end of the normal path only. An unchecked exception in between, from the application callback or the state processing, leaves the lock held by that thread and the operation sequencer waiting. | Every other thread then blocks on the service instance for good: `ClientProviderReturnTest.rocf` hung in CI in `SleUser.close` (abort waiting for the lock); the thread dump showed no thread inside the API. The exception was an `AssertionError` of the core (the client asked a ROCF TRANSFER-DATA with a global antenna identifier for its local form; CI runs with `-ea`), which also ended the receiving thread. **Fixed:** the lock is released and the sequencer continued on every path; an unchecked exception is logged and reported as `E_FAIL`. The client asks for the local form of an antenna identifier only when it is local, and catches what its own handling throws before it reaches the API. |
| F33 | P3.6 | `EE_IntegralEncoder.encodeUnsignedMSBFirst` checked `argval > Long.MAX_VALUE`, which is never true. | A value too large for its bytes was cut without a word. Found by Error Prone (ComparisonOutOfRange). **Fixed:** refused with `E_INVALIDARG`; negative values keep their two's complement bytes as before. |
| F34 | P3.4 | The static registries of the core (19 maps, one object per API instance key) never forgot an instance. A builder shut down and initialised again under its key got the factories, service element and proxy of its first life, with the reporter and time source given then; every closed instance stayed reachable. | An application that restarts the API, or creates and closes instances (the client API uses a new key each time), grew with every instance. **Fixed:** a builder that shut down releases its key from every registry, and registers itself again when it is initialised. `InstanceRegistryTest` checks every static map of `esa.sle.impl` after two instances ran side by side and closed, and that a key used again gets new objects. |
| F35 | P3.2 | `EE_APIPX_ChannelPxy.takeData` checked the channel inform interface for null and then used the field again, while the application thread cleared it on abort or reset; `sendReset` also printed a stack trace to standard error every time ("FIXME: remove"). | A NullPointerException in the receiving thread when a reset or abort crossed incoming data; a stack trace on standard error for every rejected BIND. **Fixed:** the field is volatile and read once; the stack trace is gone. |
| F36 | P3.2 | The client provider recorded an accepted CLTU, packet or directive only after its policy returned. A policy that handed it to the station at once, which reported radiation (or production, or the directive executed) right away, got `IllegalStateException: ... is not stored` now and then. | Natural use of `onCltu` failed at random; the soak test hit it within a second. **Fixed:** such a report waits until the return to the invocation went out (`DecisionGate`), so the user also sees the acceptance before the notification; a report from inside the policy itself fails with a message saying to report after it returned. Test: `ClientProviderCltuTest.radiationReportedBeforeThePolicyReturned`. |
| F37 | P3.2 | The down call wrapper (`EE_DCW_DownCallWrapper`, used by `ESLE_Builder` and the harness) kept its service instances in a `TreeMap` ordered by a generated `hashCode` that included their flushing state and source, both of which change while the instance is in the map. | An instance whose state changed was no longer found: its events reached the application without their service instance, and a released one could stay in the map. Whether it happened depended on identity hash codes; P3.2 changed the order in which threads start, and `control-v2/SPR-1254` then failed on every attempt. **Fixed:** the wrapper instances have identity (no generated `equals`, `hashCode`, `compareTo`), the map keeps them in creation order. Test: `EE_DCW_DownCallWrapperTest`, which fails on the old map. |
| F38 | P0.6 (jsle fork) | `EE_CLTU_GetParameter.verifyReturnArguments` rejected a minimum delay time of 0 as if no value had been set; 0 is a valid Duration (no guard time). | Found once the jsle fork answered every CLTU GET-PARAMETER: the user aborted the association on the return. A provider of this library could not return 0 either. **Fixed:** the range of the type is checked; that a value was set is already known from the returned parameter. Test: `EE_CLTU_GetParameterTest`. |
| F39 | P4.2 | ESA's service instance file parser (`CommonParser`) lower-cased every key before looking up its processor, but registered `clcw-global-VCID` with capitals; a blank line, or a key without processor (`minimum-reporting-cycle` and the other commented-out ones), inside a group found no processor either. | `Parser.parseFile` ended in a NullPointerException on any CLTU or FSP group naming its CLCW channel and on any group with a blank line or such a key; the descriptors were lost. **Fixed:** keys compared ignoring case; blank lines skipped; an unknown key logged as a warning and skipped. Test: `ParserTest`. |
| F40 | P8.1 | CLTU GET-PARAMETER `clcw-global-VCID` 'not configured' (version 5 on): `EE_CLTU_GetParameter.verifyReturnArguments` asked for a channel also when none was configured, and a provider without CLCW channel set an invalid value. | A user of this library aborted the association when a provider answered 'not configured'; a provider of this library without CLCW channel could not answer at all, so its user ran into the return timeout. **Fixed:** 'not configured' is accepted from version 5 on, the provider reports it when no channel is set; before version 5, which has no 'not configured', the provider rejects the request as unknown instead of leaving it unanswered. Tests: `EE_CLTU_GetParameterTest`, `UslpEndToEndTest`. |
| F41 | P8.1 | ROCF GET-PARAMETER of the requested values before a START: versions 1 to 4 left the CHOICE of the requested GVCID empty and sent control word type and update mode as -1 instead of 'undefined' (3); from version 5, which has no 'undefined', the provider failed to encode the GVCID (NullPointerException) and sent -1 for the others instead of the first element of each permitted set (911.5-B-4, table 3-11). | Versions 1 to 4: the provider aborted the association with an encoding error. Version 5 on: no return, the user ran into its return timeout. **Fixed:** 'undefined' in versions 1 to 4 (`pdu/rocf-v{1,2,4}-undefined.txt`); from version 5 the provider reports the first permitted GVCID (of those the bound version can name), control word type, TC VCID and update mode until a START sets them. Test: `RequestedBeforeStartTest`. |
| F42 | P8.1 | ROCF requested TC VCID 'null' (no TC virtual channel, 'undefined' before version 5, 'noTcVC' from 5): `IROCF_GetParameter` has no setter for it, the provider reported channel 0 instead, and the user's decoder did not set the returned parameter for it. | A START without TC virtual channel (all control words) read back as TC VC 0; a 'null' from another provider made a user of this library abort the association. **Fixed:** `EE_ROCF_GetParameter.setNoRequestedTcVcid()` (implementation class, the CCSDS interface stays as it is); the provider and the decoder use it. Tests: `RequestedBeforeStartTest`; `harness/control-v{1,2,5,51}/rocf4.txt` read the requested TC VCID after a START with CLCWs and no TC virtual channel as empty instead of 0. |
| F43 (open) | P4.9, CI | Seen once: `RebindTest` on virtual threads (`e2eVirtualThreads`, JDK 25) waited in vain for the provider to get the BIND sent right after an UNBIND return; nothing in the log. The re-run passed, platform threads have not shown it, and it does not reproduce locally (JDK 21 only). | Not known yet; the same ground as F22 (a BIND right after the UNBIND return). Open: needs a reproduction with JDK 25; `RebindTest` now reports the state and the events of the user side when it happens again. |

## 6b. Defects of the interop counterpart (jsle)

Found with jsle 1.1.2 (J1 to J7) and with the first fork release (J8, J9); J10 is version 6 (P8.2). They are fixed in the fork `Xavjer/jsle`, one commit and test per defect, released as `1.2.0-xavjer.2` (J1 to J9) and `1.2.0-xavjer.3` (J10); the interop test uses the latest release and no longer avoids any operation. Whether to offer the fixes to `yamcs/jsle` is the owner's decision.

| ID | Defect in jsle 1.1.2 | Fix in the fork |
|---|---|---|
| J1 | RAF and RCF provider: the GET-PARAMETER return has no performer credentials; encoding fails with a NullPointerException and no return is sent. Most parameters had no value either. | Credentials; every parameter has its value (service configuration through `getParameters()`, the provider's settings, the last START). |
| J2 | CLTU GET-PARAMETER results are encoded and decoded with one CHOICE in every version; versions 1 to 3 number the alternatives differently (`bit-lock-required` is [0] there, [1] from version 4), version 4 has other CLCW types. RCF versions 2 to 4 have SEQUENCE OF in the permitted GVCID set. | ASN.1 types of the earlier versions, generated; `GetParameterVersions` converts on the provider and the user side. |
| J3 | Provider: an immediate SCHEDULE-STATUS-REPORT gets no return (the result CHOICE is never set, encoding fails). | Positive return, then the report; cycle limits, 'already stopped', reports end at UNBIND. |
| J4 | RAF user: `getParameter` completes its `CompletableFuture<SleParameter>` with a `RafGetParameter`; callers get a ClassCastException. | Completes with `SleParameter`. |
| J5 | CLTU provider: GET-PARAMETER returned 0 for `maximum SLDU length` (and other parameters outside their ranges), which `EE_CLTU_GetParameter.verifyReturnArguments` rejects; the user aborted the association. | `CltuParameters` with valid defaults and setters; live values from the service. |
| J6 | `Isp1Handler` printed the stack trace of a PDU it could not encode and dropped it, without completing the write: how J1 and J3 stayed unnoticed. | The write fails and the pipeline is told (`exceptionCaught`). |
| J7 | RAF and RCF provider: negative START returns had no invoke id and no result and were dropped. | Complete returns. |
| J8 | RAF and RCF provider: the status reports said 0 frames delivered whatever was sent; the counters were never increased (visible in every interop transcript). | Counted since BIND, error-free frames too (RAF). |
| J9 | RCF provider (1.2.0-xavjer.1): with no permitted GVCID configured, GET-PARAMETER returned an empty permitted set, which is no valid answer; this library's user aborted on it. | 'other reason' while none is configured; the interop peer configures the GVCID it is asked for. |
| J10 | Version 6 (1.2.0-xavjer.2): the provider rejected BIND versions above 4 (5 as well, although it had the version 5 parameters); RCF GET-PARAMETER had no version 6 encoding of the requested GVCID. | BIND 2 to 6; `RcfGetParameterReturnPduV6` with the requested GVCID as a GvcId, converted on both sides; before START the first permitted GVCID in version 6. Tests: `BindVersionTest`, `RcfGetParameterTest.versionSix`. |

## 6c. Defects of the CSTS API (esa/cstsapi-j 2.0.13)

Found while bringing the fork to Gradle and Java 25 (P8.3) and while adding Tracking Data (P8.4) and Forward Frame (P8.5) end to end. Fixed in `Xavjer/cstsapi-j` with tests; whether to offer them to `esa/cstsapi-j` is the owner's decision. The fork's `CHANGELOG.md` has the details.

| ID | Defect | Fix in the fork |
|---|---|---|
| C1 | The communication server freed a service instance only after the TML channel of the ended association was torn down, which waits for the peer to close the connection and for an idle sending thread (up to 100 ms). A user binding again right after the UNBIND return or a PEER-ABORT found the instance still taken: 'already bound', seen as a protocol abort (C2). This made ESA's own tests fail now and then (`GenericTest` binds 200 times in a row). | The instance is free before the final PDU leaves; messages for the API queued before still go out first; claiming an instance is one step. |
| C2 | A BIND the communication server rejects itself (already bound, no such service instance) reset the connection as for a failed authentication: the flag was never set for these, the reason was dropped, and the proxy's translator cannot encode without a service instance. | Negative BIND return with the diagnostic, in the name of the communication server. |
| C3 | The BIND diagnostic extension was neither encoded (no negative BIND return could be encoded, also not by the API) nor decoded (every diagnostic arrived as 'invalid'). | Encoded and decoded; 'service type not supported' was missing in the decoder. |
| C4 | The user side of Buffered Data Delivery, Cyclic Report and Notification decoded a START diagnostic extension also for diagnostics without one: exception in the user's thread, no negative return for the application. | Decoded only when extended. |
| C5 | Issue 2 labels are the Published Identifier only; decoded labels never equalled the API's typed labels, so GET, cyclic reports and notifications by label found nothing on issue 2. | `Label.matches` compares the identifier for issue 2 labels. |
| C6 | Issue 2 parameter values are the parameter's own type embedded under its identifier; the API left them empty and the provider failed to encode GET returns. | Issue 2 form of the framework's and the services' parameters; others reported 'undefined'. |
| C7 | Sequence-Controlled Data Processing: expiry reversed, data units in time were discarded and expired ones processed. | Test turned round; an expired data unit is not handed to production. |
| C8 | A rejected PROCESS-DATA moved the expected data-unit-id on; after one rejection everything was out of sequence. | The expected value follows the last positive return and wraps after 4294967295. |
| C9 | Reset in the locked state waited for a change of production to operational even when production was operational (the association's thread hung); wake-ups could get lost; the first-data-unit-id was dropped when leaving the locked state. | Waits only while production is not operational, under one lock with the wake-ups; takes the data-unit-id over. |
| C10 | PROCESS-DATA returns: data-unit-id -1 before the first accepted invocation, no 'late data', no 'unable to process' while halted, a new START did not restart the sequence; the user decoded diagnostics without extension. | As 921.1-B-2 4.8.4.2 says. |
| C11 | Issue 2 production status: the ENUMERATED value was never set, every Data Processing notification of issue 2 failed. | Value set. |
| C12 | A production status change while Sequence-Controlled Data Processing was inactive aborted the association. | Ignored, as the state table says. |
| C13 | Confirmed PROCESS-DATA was always the issue 1 operation, which the issue 2 codec cannot encode. | Created and decoded for the issue of the service instance. |
| C14 | The issue 2 reset directive carried the issue 1 qualifier and could not be encoded. | Embedded `PSCDPresetDirectiveDirQualType`; `requestReset(long)`; unreadable qualifier refused with 'unknown qualifier'. |
| C15 | Communication server: port registrations never got their link, so closing any link dropped the registrations of all other instances; a second listen closed the listener in use. Seen as 'Failure to connect' when instances were created in quick succession; in CI the 2.0 run of the Tracking Data commit lost the listener in ESA's `ProtocolAbortMultipleProviderAbortTest`, and 21 tests failed from there on. | Registration linked by its id; only the closing link's registrations removed; an existing listener kept. |
| C16 | Buffered Data Processing: every forward buffer was appended to one shared buffer and the earlier invocations queued again; the size limit was the Input Queue size. | A buffer per PDU; limit is the maximum forward buffer size. |
| C17 | Complete transfer mode stopped reading and never resumed (association blocked for good); timely mode discarded as many data units as it received. | Resumes when a maximum forward buffer fits; discards as many as needed. |
| C18 | Latency timers: cancelling a data unit without a timer threw; the map was shared by three threads. | Null-safe, concurrent map. |
| C19 | Events of a derived Buffered Data Processing procedure threw an exception; the configuration change notification lacked its extension. | Forwarded; extension set. |
| C20 | Throw Event user decoded a return diagnostic extension that was not there. | Decoded only when extended. |
| C21 | Issue 2 directives for a functional resource need its type and instance; the API had the instance only and failed to encode. | `DirectiveQualifier(FunctionalResourceName, ...)`. |
| C22 | The issue 2 Throw Event codec used the issue 1 PDU types and encoded nothing. | Issue 2 types. |
| C23 | An application that aborted or released an association while the receiving thread delivered the end of the connection hung for good: the aborting thread held the association's lock and waited for the receiving thread, which waited for that lock. | The receiving thread gives up once the association ends its channel's connection itself; the lock is taken once per call. |
| C24 | An application could not learn which invoke identifier the framework gave its operation, so it could not match the returns when several operations of a procedure were outstanding. | `IServiceInform.informOpInvoked`, called before the operation goes to the proxy. |
| C25 | A PEER-ABORT of the peer arrived as a protocol abort without diagnostic: the TML reader waited for a full header after the single urgent octet (since CSTSAPI-29). | One octet followed by the end of the connection is the PEER-ABORT again, as SLEAPIJ-33 does in the SLE API. |
| C26 | The receiving thread took the monitor of the service instance on its way up, which a sending thread holds while it waits for the association's lock. Returns and invocations waited for the end of the send; a PEER-ABORT or protocol abort, delivered with that lock held, and the sending thread waited for each other for good. | The way up takes no monitor of the service instance (concurrent list, atomic counters). |

## 7. Client API (as built in Phase 4)

```java
var config = SleConfig.builder()
        .local("XSAT-MCS", Secret.hex("ffdf01449809e4e5e677818892"))
        .peer("SLENET1-GSX-TLM", Secret.hex("000102030405060708090a0b0c0d0e0f"), Authentication.BIND)
        .responderPort("GSX_TM1", "gs.example.org", 5008)
        .build();

try (var sle = SleUser.start(config);
     var raf = sle.raf(InstanceConfig.builder("sagr=3.spack=facility-PASS1.rsl-fg=1.raf=onlt1")
             .version(5)
             .build())) {

    raf.onData(frame -> process(frame.data(), frame.earthReceiveTime()));
    raf.onEvent(event -> {
        switch (event) {
            case ReturnEvent.LossOfFrameSync l -> log(l);
            case ReturnEvent.EndOfData e       -> done();
            default                            -> { }
        }
    });

    raf.bind().join();
    raf.start(RafStart.allFrames()).join();
    DeliveryMode mode = raf.getParameter(RafParameter.DELIVERY_MODE).join();
    ...
    raf.stop().join();
    raf.unbind().join();
}

// CLTU
try (var cltu = sle.cltu("sagr=3.spack=facility-PASS1.fsl-fg=1.cltu=cltu1")) {
    cltu.bind().join();
    cltu.start().join();
    CltuReceipt receipt = cltu.transferData(Cltu.of(cltuBytes).radiateBetween(from, until)).join();
}

// from a service instance file
var sicf = ServiceInstanceFile.read(Path.of("SICF_PASS1.DSN"));
try (var raf = sle.raf(sicf.instance("sagr=3.spack=facility-PASS1.rsl-fg=1.raf=onlt1").forUser())) { ... }
station.cltu(sicf.instance("sagr=3.spack=facility-PASS1.fsl-fg=1.cltu=cltu1", ServiceInstanceFile.Cltu.class));

// FSP
fsp.transferData(FspPacket.of(packet).map(1)).join();
fsp.invokeDirective(new FspDirective.SetVs(0)).join();
```

| Service | Class | START | Data or progress | Events | Parameters |
|---|---|---|---|---|---|
| RAF | `RafUser` | `RafStart` | `Frame` | `ReturnEvent` | `RafParameter` |
| RCF | `RcfUser` | `RcfStart` (`Gvcid`) | `Frame` | `ReturnEvent` | `RcfParameter` |
| ROCF | `RocfUser` | `RocfStart` | `ControlWord` | `ReturnEvent` | `RocfParameter` |
| CLTU | `CltuUser` | first CLTU id | `Cltu` in, `CltuReceipt` out | `CltuEvent` | `CltuParameter` |
| FSP | `FspUser` | first packet id | `FspPacket` in, `FspReceipt` out | `FspEvent` | `FspParameter` |

Principles: no files required, no `HRESULT`, no `queryInterface`, `java.time` instead of CDS byte arrays, records and sealed types for data and events, `AutoCloseable` everywhere, thread safe. Failures are `SleException` with the operation and the SLE diagnostic as text and, for a rejection by the provider, as a typed `Rejection` (P4.9).

---

## 8. Risks and mitigations

| Risk | Mitigation |
|---|---|
| Hidden behaviour change in refactoring | Phase 0 safety net is mandatory before Phase 1; one concern per PR |
| asn1bean encodes differently from jasn1 | Byte level golden tests (P0.4) and interop (P0.6) before and after P2.3 |
| Harness transcripts are timing dependent | Normalisation, event based waits, retry once and then fail; flaky cases tracked here |
| Thread model changes cause deadlocks or leaks | P3.2 and P3.4 only after P0.5; nightly soak tests; thread dumps on test timeout |
| Fork drifts away from upstream | D4 soft fork rules; upstream `5.1` mirrored; fixes ported by JIRA id |
| Build cannot be verified in the cloud workspace used for this work (no Maven Central, no Eclipse p2, JDK 21 only) | All verification on GitHub Actions; results read back through the GitHub API |
| The cloud workspace can push branches but not tags, branch deletions or repository settings | Owner does those few actions; each one is listed in the PR that needs it |
| Licence | Whole fork stays under ESCL Weak Copyleft v2.4; contributor notices in `CHANGELOG`; no ESA name or logo implying endorsement (ESCL 2.3) |

---

## 9. Progress log

| Date | Step | Result |
|---|---|---|
| 2026-12-01 | Fork created, roadmap drafted | Decisions D1 to D6 taken |
| 2026-12-01 | P0.1 | `main` created from `5.1` plus roadmap; default branch switch pending (owner) |
| 2026-12-01 | P0.2 | Baseline green (Actions run 46663213986): 12 of 13 modules built (p2 publishing excluded), 95 unit tests in 28 classes passed, jars and reports kept as artifacts |
| 2026-12-01 | P0.4 | Golden PDU transcripts for 5 services x 5 versions recorded and reproduced; defects F1 and F2 found |
| 2026-12-01 | P0.5 | End-to-end lifecycle of all five services in one JVM recorded and reproduced; findings F3 to F7 |
| 2026-12-01 | P0.3 | 139 harness pairs recorded and reproduced in CI (one job per control folder, retries listed); findings F8 and F9, F4 not reproduced across processes |
| 2026-12-01 | P0.6 | Interop with jsle 1.1.2 in both directions (21 cases: RAF, RCF, CLTU) recorded and reproduced; findings F11 and F12, jsle defects J1 to J4 |
| 2026-12-02 | P0.7 | Coverage job in CI; core line coverage 62.7 % (verification), 69.3 % with harness; blind spots listed and accepted |
| 2026-12-02 | P1.1, P1.2 | Gradle build next to Tycho; jars equal apart from listed differences; all Phase 0 checks green on the Gradle jars; finding F13 |
| 2026-12-02 | P1.3 | OSGi manifests from bnd; export sets equal to 5.1.8; bundles start in Equinox with Felix SCR |
| 2026-12-02 | P1.1b | Standard layout, four shipped modules, Tycho files removed (baseline built from upstream `d683093`), verification in the main build |
| 2026-12-02 | P1.4 | Configuration cache, reproducible jars checked in CI, CycloneDX SBOM, dependency verification, Dependabot; Phase 1 complete |
| 2026-12-02 | P2.1 | Java 25 toolchain, bytecode and Gradle daemon; all checks green |
| 2026-12-02 | P2.2 | Deprecated APIs replaced, `-Xlint:all -Werror` (except `this-escape`); findings F14, F15 |
| 2026-12-02 | P2.3 | ASN1bean 1.16.0 instead of jASN1 1.11.2; golden PDUs identical; Tycho baseline and jar comparison retired |
| 2026-12-02 | P2.4 | Core unit tests on JUnit Jupiter; JUnit 4 and Vintage removed |
| 2026-12-02 | P2.5 | Gradle 9.9.2, current OSGi compile APIs, Foojay plugin removed; Phase 2 complete |
| 2026-12-02 | P3.0 (F10) | Lost returns: pending remote return registered before the invocation leaves; regression test `ImmediateReturnTest` |
| 2026-12-02 | P3.0 (F1, F2) | Rejected SCHEDULE-STATUS-REPORT and STOP returns encoded correctly |
| 2026-12-02 | P3.0 (F7, F14) | FSP ASYNC-NOTIFY tags and FSP fall-throughs fixed; finding F16 |
| 2026-12-02 | P3.0 (F11) | Yes/no parameters of CLTU and FSP as the ASN.1 defines them |
| 2026-12-02 | P3.0 (F12) | Times in pico-second resolution are decoded wherever a `Time` occurs |
| 2026-12-02 | P3.0 (F15, F16) | Harness fall-throughs closed, FSP blocking usage printed |
| 2026-12-02 | P3.0 (F13) | CLTU status report test fixed, core unit tests with assertions on |
| 2026-12-02 | P3.0 (F3, F6) | Unknown parameters rejected by the provider, rejections accepted by the user; FSP GET-PARAMETER encoders of versions 1 to 4 fixed; finding F17 |
| 2026-12-02 | P3.0 (F17) | RCF private annotations encoded as the CHOICE alternative |
| 2026-12-02 | P3.0 (F4) | PEER-ABORT reaches a peer of this library at once |
| 2026-12-02 | P3.0 (F9) | Channels released after abort and release, daemon timers: the JVM exits |
| 2026-12-02 | P3.0 (F8, F18) | Left-over sequence counts rejected instead of blocking; FSP capability change carries its FOP alert |
| 2026-12-02 | P3.0 (F5) | Status reports count the frames and OCFs delivered |
| 2026-12-02 | P3.1 | `System.Logger` instead of `java.util.logging`; default reporter `ESLE_LoggingReporter` |
| 2026-12-02 | P3.5 | `SecureRandom` for ISP1 credentials; passwords no longer logged |
| 2026-12-02 | P3.3 | Configuration files closed on every path; two crashes on missing files fixed |
| 2026-12-02 | P3.2 (timers) | All elapsed timers on one scheduler, expiries on virtual threads; no thread per confirmed operation |
| 2026-12-02 | F19 | Permitted GVCID sets of RCF and ROCF keep virtual channels next to their master channel |
| 2026-12-02 | F20 | FSP blocking flag encoded as the ASN.1 defines it |
| 2026-12-02 | P4.1, P4.3 to P4.7 | Client module: user side of RAF, RCF, ROCF, CLTU and FSP; README quick start |
| 2026-12-02 | F21, F22 | Abort race on a released link; rebinding right after UNBIND no longer hangs; F23 recorded |
| 2026-12-02 | P0.6 (J1 to J9, F38) | jsle defects fixed in the fork `Xavjer/jsle` 1.2.0-xavjer.2; the interop test uses it and runs every operation; F38 found and fixed on the way |
| 2026-12-03 | P4.2 (SICF), F39 | Service instance files for the client API (`ServiceInstanceFile`), checked on the REFASIM file; ESA's parser reads the CLCW channel, blank lines and unknown keys |
| 2026-12-03 | P7 | 6.0.0 released; `examples`: one pass on the CCSDS API as with 5.1.x and on the client API, run by `BeforeAfterTest`; `docs/BEFORE-AFTER.md` |
| 2026-12-03 | P8 (research) | SLE version 6 (USLP) and CSTS: books found and read, wire changes, places to change and test plan in `docs/SLE6-USLP-CSTS.md` |
| 2026-12-03 | P8.1, F40 to F42 | SLE version 6 for RAF, RCF, ROCF and CLTU with USLP channels, opt in per service instance; version 6.1.0 prepared; CLTU 'not configured' CLCW channel and ROCF requested values before START fixed |
| 2026-12-03 | P8.2 (J10) | jsle fork 1.2.0-xavjer.3 with SLE version 6; interop test in versions 2 to 6 both ways, USLP channels in version 6 |
| 2026-12-03 | P8.3, C1 to C3 | CSTS API fork Xavjer/cstsapi-j on Gradle and Java 25 with CI; rebind race and rejected BINDs of the communication server fixed |
| 2026-12-04 | P8.4, C4 to C6 | Tracking Data on the fork (2.0.13-xavjer.2), both framework issues; issue 2 labels and parameter values fixed |
| 2026-12-04 | P8.5, C7 to C22 | Forward Frame on the fork (2.0.13-xavjer.3): the three procedures end to end; defects of Sequence-Controlled and Buffered Data Processing, Throw Event and the communication server fixed |
| 2026-12-04 | P4.9 | Typed diagnostics: `SleException.rejection()` gives the reason of a rejection as a value of the sealed `Rejection` |
| 2026-12-04 | P8.6, C23 to C26 | CSTS client API `esa.csts.client` on the fork (2.0.13-xavjer.4); abort during the end of a connection, PEER-ABORT of the peer and two hangs between sending and receiving fixed in the framework |
