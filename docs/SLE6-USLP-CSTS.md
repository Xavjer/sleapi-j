# SLE version 6 (USLP) and CSTS: what an implementation needs

Research for roadmap phase 8, December 2026. Everything below was read from the CCSDS books
listed in section 1. ASN.1 differences come from the published 2023 issues and from the draft
editions (Pink Books), whose change markup shows the old and the new definition of each changed
type. Points not yet confirmed from the books are marked **open**.

## 1. Sources

### SLE transfer services, version 6

| Book | Issue | Date | Link | Changes |
|---|---|---|---|---|
| RAF | 911.1-B-5 | July 2023, EC 1 October 2024 | https://ccsds.org/Pubs/911x1b5e1.pdf | USLP frames; clarifications and corrections |
| RCF | 911.2-B-4 | July 2023, EC 1 October 2024 | https://ccsds.org/Pubs/911x2b4e1.pdf | same |
| ROCF | 911.5-B-4 | July 2023, EC 1 October 2024 | https://ccsds.org/Pubs/911x5b4e1.pdf | same |
| CLTU | 912.1-B-5 | July 2023, EC 1 October 2024 | https://ccsds.org/Pubs/912x1b5e1.pdf | same |
| RAF draft | 911.1-P-4.1 | November 2022 | https://public.ccsds.org/review/CCSDS%20911.1-P-4.1/911x1p41.pdf | markup against B-4 |
| RCF draft | 911.2-P-3.1 | November 2022 | https://public.ccsds.org/review/CCSDS%20911.2-P-3.1/911x2p31.pdf | markup against B-3 |
| ROCF draft | 911.5-P-3.1 | November 2022 | https://public.ccsds.org/review/CCSDS%20911.5-P-3.1/911x5p31.pdf | markup against B-3 |
| CLTU draft | 912.1-P-4.1 | November 2022 | https://public.ccsds.org/review/CCSDS%20912.1-P-4.1/912x1p41.pdf | markup against B-4 |

Unchanged: FSP stays at 912.3-B-3 (August 2016, service version 5), ISP1 at 913.1-B-2
(September 2015), the API core specification at 914.0-M-2 (September 2015, Cor. 1 August 2016).
No newer issue of any of them was found.

### USLP

| Book | Issue | Date | Link |
|---|---|---|---|
| Unified Space Data Link Protocol | 732.1-B-3 | June 2024, EC 1 October 2024 | https://public.ccsds.org/Pubs/732x1b3e1.pdf |

The 2023 SLE books cite issue 2 (732.1-B-2, October 2021). Issue 3 adds the VC Packet and VC
Access services, allows more than one frame per CLTU and moves the Frame Validation Check
Procedure from 4.3.10.3 to 4.3.11.3. The frame format is the same.

### Cross Support Transfer Services (CSTS)

| Book | Issue | Date | Link |
|---|---|---|---|
| Specification Framework | 921.1-B-2 | February 2021, EC 1 February 2024 | https://ccsds.org/Pubs/921x1b2e1.pdf |
| Monitored Data (MD) | 922.1-B-2 | September 2022 | https://ccsds.org/Pubs/922x1b2.pdf |
| Tracking Data (TD) | 922.2-B-2 | February 2023 | https://ccsds.org/Pubs/922x2b2.pdf |
| Forward Frame (FF) | 922.3-B-1 | April 2021 | https://ccsds.org/Pubs/922x3b1.pdf |
| Framework concept (Green) | 920.0-G-1 | May 2023 | https://ccsds.org/Pubs/920x0g1.pdf |
| Functional Resource Model (Magenta) | 901.3-M-1 | | https://ccsds.org/Pubs/901x3m1e1.pdf |
| SANA Functional Resources registry | online | | https://sanaregistry.org/r/functional_resources/ |

Experimental (Orange Books): Enhanced Forward CLTU 912.11-O-1 (July 2012,
https://public.ccsds.org/Pubs/912x11o1.pdf), Return CFDP PDU 922.27-O-1 (May 2023,
https://ccsds.org/Pubs/922x27o1.pdf).

### Implementations to reuse or compare

- **esa/cstsapi-j** (https://github.com/esa/cstsapi-j): ESA's Java CSTS API, release 2.0.13 of
  6 October 2026. Implements the framework, issues 1 and 2, with every procedure, and Monitored
  Data. No Tracking Data, no Forward Frame. Java 8, Maven, jASN1 1.11, its own copy of the ISP1
  proxy (`esa.egos.proxy`). Licence: ESA-PL Weak Copyleft (Type 2) v2.4, the same as this fork.
  Our fork Xavjer/cstsapi-j builds it with Gradle on Java 25 (P8.3), adds Tracking Data (P8.4)
  and Forward Frame (P8.5) and fixes C1 to C22 (ROADMAP, section 6c).
- **jsle** (our fork Xavjer/jsle, 1.2.0-xavjer.2): version is a number, `version >= 5` selects
  the version 5 encodings; no USLP, no version 6. Version 6 came with 1.2.0-xavjer.3 (J10, P8.2).
- **esa/sleapi-j** upstream (branch 5.1): no version 6.
- **dariol83/ccsds**: implements RAF B-4, RCF B-3, ROCF B-3, CLTU B-4, ISP1 B-2; no version 6.

## 2. SLE version 6 on the wire

### All four services

- The BIND version number for these issues is **6** (3.2.2.8.7 in each book).
- Version negotiation (3.2.2.8.3 to 3.2.2.8.6): the responder accepts the proposed version, or
  proposes a lower one in the return if it supports negotiation, or rejects with 'version not
  supported'; an initiator that cannot use the proposed version unbinds. This API does not
  negotiate: since P8.1 the provider accepts 1 to 6 (FSP 1 to 5, ROCF and FSP without 3) as far
  as its proxy file lists them, and rejects anything else.
- Only the `*-STRUCTURES` module of each service moves to `version-six(6)`. The common modules
  (COMMON-TYPES, BIND-TYPES, COMMON-PDUS, SERVICE-INSTANCE-ID) and the `*-INCOMING-PDUS` and
  `*-OUTGOING-PDUS` modules keep their OIDs. PDU CHOICE tags are unchanged.
- Integer range constraints do not change BER encodings. The only encoding change is the RCF
  requested GVCID (below).

### RAF (911.1-B-5)

- ASN.1: the module OID is the only change in the markup.
- A telemetry frame is a TM, AOS or USLP Transfer Frame. A USLP frame is 'good' when it passes
  the USLP Frame Validation Check Procedure without check c) (header values consistent with the
  spacecraft's features).
- Our ESA module has `undefined (3)` in `parReqFrameQuality`; the standard has only 0 to 2. Keep
  it for versions 1 to 5, do not send it in version 6. Before a successful START the requested
  frame quality is the first element of permitted-frame-quality-set (table 3-11); since P8.1 the
  provider reports that in version 6.

### RCF (911.2-B-4)

| Type | Version 5 (B-3) | Version 6 (B-4) |
|---|---|---|
| `GvcId.spacecraftId` | 0 .. 1023 | 0 .. 65535 (TM 0..1023, AOS 0..255, USLP 0..65535) |
| `GvcId.versionNumber` | 0 .. 3 | 0, 1 or 12 (TM, AOS, USLP '1100'B) |
| `VcId` | 0 .. 63 | 0 .. 63 (TM 0..7, AOS and USLP 0..63) |
| `MasterChannelComposition.vcList` | SET OF VcId | SET SIZE (1 .. 64) OF VcId (TM 1..8) |
| `RequestedGvcId` | CHOICE { gvcid [0] GvcId, undefined [1] NULL } | GvcId |

- **Wire change:** in GET-PARAMETER `parReqGvcId` the value is a plain `GvcId` in version 6, not
  the CHOICE. Before a successful START the provider returns the first element of the permitted
  GVCID set instead of 'undefined'.
- START: the requested GVCID needs a valid TFVN ('00' TM, '01' AOS, '1100' USLP), a valid SCID
  and a valid VCID or 'any' (master channel). 'invalid GVCID' when it is not valid or not
  permitted.
- Data: the frame without the attached sync marker; Reed-Solomon check symbols, LDPC parity and
  trailing fill bits, and the BCH error control octets are removed (3.6.2.7).

### ROCF (911.5-B-4)

- `GvcId` and `MasterChannelComposition` as for RCF. `RequestedGvcId` was already a plain
  `GvcId` in version 5; `TcVcid`, `TcVcidSet`, control word and update mode types and the START
  diagnostics are unchanged; `RocfGetParameter` tags [0] to [13] are unchanged.
- The OCF can come from a USLP frame (OCF flag set). CLCW delivery rules are unchanged.
- Before a successful START the requested GVCID, control word type, TC VCID and update mode are
  the first elements of their permitted sets (table 3-11); the TC VCID is 'null' in the active
  state when no TC virtual channel was selected. ESA's provider did neither, in version 5 already
  (F41, F42 in the roadmap, fixed with P8.1).

### CLTU (912.1-B-5)

- `GvcId` (used by `clcw-global-VCID`) widened as for RCF. `ClcwGvcId`, `ClcwPhysicalChannel`
  and the `CltuGetParameter` tags are unchanged.
- The provider may take the CLCW from the OCF of a USLP frame. No other requirement changes.

## 3. USLP facts for code and tests (732.1-B-3)

Primary header, not truncated:

| Field | Bits | Rule |
|---|---|---|
| Transfer Frame Version Number | 4 | '1100' (12) |
| Spacecraft Identifier | 16 | SANA assigned |
| Source-or-Destination Identifier | 1 | 0: SCID is the source, 1: the destination |
| Virtual Channel Identifier | 6 | 0 to 62; 63 reserved for OID frames |
| MAP Identifier | 4 | |
| End of Frame Primary Header Flag | 1 | 1: truncated header |
| Frame Length | 16 | octets of the whole frame minus one |
| Bypass/Sequence Control Flag | 1 | |
| Protocol Control Command Flag | 1 | |
| Reserve Spares | 2 | 00 |
| OCF Flag | 1 | 1: OCF present |
| VC Frame Count Length | 3 | 0 to 7 octets |
| VC Frame Count | 0 to 56 | |

- The truncated primary header has the first six fields only (4 octets); truncated frames are 6
  to 32 octets long.
- Frames are at most 65,536 octets. The insert zone follows the primary header.
- The OCF is 4 octets after the data field; bit 0 is the type (0: Type-1 report, CLCW or PLCW).
- The FECF is the last 2 octets (CRC-16, annex B), present on every frame of a physical channel
  or on none. **Open:** issue 3 shows only the 16-bit FECF; confirm there is no 32-bit option.
- Frame Validation Check Procedure (4.3.11.3.4): a) TFVN, b) master channel (TFVN and SCID),
  c) header values consistent with the spacecraft's features, d) octet count against Frame
  Length, e) FECF. The SLE books exclude c) from the frame quality.

## 4. What to change in this repository

Done in P8.1 and P8.2 (the roadmap says how), except item 8: there are no `control-v6` harness
procedures.

1. **Version cap 5 to 6.** `EE_APISE_ServiceInstance` (BIND check, 'version not supported'),
   `EE_APISE_ServiceElement` (user service instances), `EE_APIPX_SrvType` (`SRV_VERSION` in the
   proxy file: RAF, RCF, ROCF and CLTU may list 6, FSP may not), `EE_APISE_ParameterVersions`
   (version 6 has the parameters of version 5), `InstanceConfig` (1 to 5). The places that
   compare the version with 5 (about twenty) take the version 5 path; each needs a look.
2. **ASN.1.** Version 6 variants of the RCF, ROCF and CLTU structures: wider `GvcId`, sized
   `vcList`, and for RCF a GET-PARAMETER type whose `parReqGvcId` carries a plain `GvcId`.
   Regenerate (`compileAsn1Java`); the CI check that generated code matches the modules covers it.
3. **Range checks by version.** `EE_RCF_Start`, `EE_RCF_GetParameter`, `EE_ROCF_Start`,
   `EE_ROCF_GetParameter`, `EE_CLTU_GetParameter`: SCID up to 65535 and TFVN 12 only in version
   6; versions 1 to 5 keep today's limits. FSP stays as it is.
4. **Translators.** `EE_APIPX_Asn1RcfTranslator` encodes and decodes the requested GVCID of
   GET-PARAMETER by version; the RCF and ROCF permitted GVCID sets take up to 64 VCs per master
   channel.
5. **Client API.** `Gvcid` accepts frame version 12 and spacecraft IDs up to 65535 (with
   `Gvcid.uslp(...)`); `InstanceConfig.version(6)` opt in, default stays 5;
   `ServiceInstanceFile` reads USLP channels in `permitted-vcids`; the provider side checks the
   channel against the bound version.
6. **Tests.** Golden PDUs of BIND version 6 for each of the four services; RCF START with a
   USLP channel (TFVN 12, SCID 40000); GET-PARAMETER requested GVCID in version 5 and version 6;
   a permitted set with 64 VCs; end to end sessions in version 6 (RAF, RCF, ROCF, CLTU); a
   version 6 user against a provider configured for 5 ('version not supported'); a TM channel
   with SCID 1024 rejected in version 5 and accepted only as USLP in version 6.
7. **Interop.** jsle needs version 6 too (finding J10 in our fork): BIND 6 and the version 6
   RCF GET-PARAMETER encoding; then the interop test runs version 6 as well.
8. **Harness.** ESA's procedures cover versions 1 to 5 only. Version 6 is covered by goldens,
   end to end tests and jsle, unless we write `control-v6` procedures.
9. **Docs.** Migration guide (version 6 is opt in), release notes, README.

## 5. CSTS

### Framework (921.1-B-2)

- Procedures: Association Control, Unbuffered Data Delivery, Buffered Data Delivery, Data
  Processing, Buffered Data Processing, Sequence-Controlled Data Processing, Information Query,
  Cyclic Report, Notification, Throw Event.
- Operations: BIND, UNBIND, PEER-ABORT, START, STOP, TRANSFER-DATA, PROCESS-DATA, NOTIFY, GET,
  EXECUTE-DIRECTIVE.
- Transport: ISP1 (913.1-B-2), the same protocol as SLE, over a reliable connection.
- Identifiers (service types, procedures, parameters, events, directives) are OIDs from SANA;
  functional resource types sit under {iso(3) 112 ccsds(4) css(4) crossSupportResources(2)}.

### Services

- **Monitored Data (922.1-B-2):** cyclic reports, queries and notifications on the functional
  resource parameters and events of the SANA registry. Implemented in esa/cstsapi-j.
- **Tracking Data (922.2-B-2):** Association Control, Buffered Tracking Data Message Delivery
  (prime, derived from Buffered Data Delivery) and Information Query. Each TRANSFER-DATA carries
  one TDM atomic segment (503.0-B-2); the START return carries the TDM header; real time
  (latency limit, stale data may be dropped) and complete (from the recording buffer) delivery.
  The book gives both 1 and 2 as the version of its prime procedure (3.2.8 against table 3-1);
  the fork uses version 1 on framework issue 1 (922.2-B-1) and 2 on issue 2.
- **Forward Frame (922.3-B-1):** prime procedure either Sequence-Controlled Frame Data
  Processing or Buffered Frame Data Processing; optional Master Throw Event; plus Association
  Control, Cyclic Report, Notification and Information Query. Data units: TC frames and
  variable-length USLP frames, fixed-length AOS and USLP frames, CADUs. A data unit ID one
  higher than the last, earliest and latest data processing start times, reports on expiry and,
  if asked, on radiation. This is the forward service for AOS and USLP frames, which CLTU does
  not carry.

### Options

- **A. Fork esa/cstsapi-j** (as with jsle): Gradle, Java 25, pinned dependencies, then Tracking
  Data and Forward Frame on top, and a simplified API in the style of `esa.sle.client`.
  Recommended.
- **B. Bring it into this repository** as modules sharing the core's ISP1 proxy. Removes the
  duplicated proxy; larger change, after A.
- **C. Write it from scratch.** Not worth it with A available.

### Still missing

Nothing for P8.4 and P8.5: the books came as files (2026-12-04); the ASN.1 modules of Tracking
Data and Forward Frame are in the fork, taken from the books with the corrections listed at the
top of each file.

## 6. Experimental services

Not recommended now. Enhanced Forward CLTU (912.11-O-1, 2012) points to the CSTS frame services
as its successors; Forward Frame covers its use. Return CFDP PDU (922.27-O-1) is experimental.

## 7. Decisions (agreed 2026-12-03)

- **D9** SLE version 6 in the core, opt in per service instance; default version stays 5.
- **D10** CSTS through a fork of esa/cstsapi-j (option A).
- **D11** Version 6 ships as 6.1.0 (additive); CSTS as separate artifacts with their own
  version.
