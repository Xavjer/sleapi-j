# Before and after: one pass on 5.1.x and on 6.0.0

The same pass, written twice: receive telemetry frames over RAF, then uplink three CLTUs and wait
until the station reports them radiated.

- **Before**: [`PassBefore`](../examples/src/main/java/esa/sle/examples/before/PassBefore.java), on
  the CCSDS API the way an application of 5.1.8 had to write it, with its two configuration files
  [`user-se.cfg`](../examples/src/main/resources/esa/sle/examples/before/user-se.cfg) and
  [`user-proxy.cfg`](../examples/src/main/resources/esa/sle/examples/before/user-proxy.cfg).
- **After**: [`PassAfter`](../examples/src/main/java/esa/sle/examples/after/PassAfter.java), on the
  client API of 6.0.0.

[`BeforeAfterTest`](../examples/src/test/java/esa/sle/examples/BeforeAfterTest.java) runs both
against a ground station in the test JVM and checks that they get the same frames, with the same
earth receive times, and the same radiation reports. It runs in every build.

The CCSDS API is unchanged in 6.0.0, so `PassBefore` still compiles and runs. Nothing forces an
application to move; the client API is an addition.

| | Before (5.1.x) | After (6.0.0) |
|---|---|---|
| Lines of code, without imports and comments | 311, plus 43 in two configuration files | 81 |
| Imports | 51 | 15 |
| Classes the application writes | service inform, reporter, time source, a helper around each service instance | none |

## Configuration

**Before**: two text files on disk, read by the API at `initialise`. The proxy file says who the
application is, who the station is and where it listens:

```
PROXY_ROLE                = INITIATOR
CS_ADDRESS                = LOCAL-12980
DEFAULT_REPORTING_ADDRESS = LOCAL-12981
LOCAL_ID       = SLE-USER
LOCAL_PASSWORD = 000102030405060708090a0b0c0d0e0f
...
SERVER_TYPES = { SRV_ID = RAF  SRV_VERSION = { 5 }  SRV_ID = CLTU  SRV_VERSION = { 5 } }
FOREIGN_LOGICAL_PORTS = {
  PORT_NAME = TM_TC_PORT
  ...
  IP_ADDRESS = { 127.0.0.1:5100 }
}
REMOTE_PEERS = {
  ID = SLE-PROVIDER
  AUTHENTICATION_MODE = ALL
  PASSWORD = f0e0d0c0b0a090807060504030201000
}
```

The peer and the port name appear a second time in the code, on every service instance, and have
to match the file.

**After**: the same in code, handed to the API in memory. `SleConfig.fromProperties` (environment,
configuration service) and `SleConfig.fromProxyFile` (an existing 5.1.x file) give the same object.

```java
SleConfig config = SleConfig.builder()
        .local("SLE-USER", Secret.hex("000102030405060708090a0b0c0d0e0f"))
        .peer("SLE-PROVIDER", Secret.hex("f0e0d0c0b0a090807060504030201000"), Authentication.ALL)
        .responderPort("TM_TC_PORT", host, port)
        .build();
```

## Starting the API

**Before**: a builder, a reporter for the API's messages and a time source that returns the current
time as CCSDS CDS bytes; each call answers with an `HRESULT` to check.

```java
ESLE_APIBuilder builder = ESLE_APIBuilder.getESLEAPIBuilder();
check(builder.initialise(seConfig.toString(), proxyConfig.toString(), new Reporter(),
                         SLE_BindRole.sleBR_initiator, new CdsTimeSource()), "initialise");
try
{
    check(builder.start(), "start");
    ...
}
finally
{
    builder.terminate();
    builder.shutdown();
}
```

`Reporter` implements `ISLE_Reporter` (two methods plus `queryInterface`), `CdsTimeSource`
implements `ISLE_TimeSource` and encodes days since 1958, milliseconds of the day and microseconds
by hand.

**After**:

```java
try (SleUser sle = SleUser.start(config))
{
    ...
}
```

Any number of `SleUser` and `SleProvider` instances can run side by side in one JVM, each with its
own threads and state.

## A service instance

**Before**: create it with an inform object, set every attribute, then fetch the interfaces to use
it. The provision period is two `ISLE_Time`s made from CDS bytes.

```java
Inform inform = new Inform();
ISLE_SIAdmin admin = builder.getSIFactory().createServiceInstance(ISLE_SIAdmin.class,
        SLE_ApplicationIdentifier.sleAI_rtnAllFrames, VERSION, SLE_AppRole.sleAR_user, inform);
ISLE_UtilFactory util = builder.getUtilFactory();
ISLE_SII id = util.createSII(ISLE_SII.class);
id.setAsciiForm(Pass.RAF_SII);
admin.setServiceInstanceId(id);
admin.setPeerIdentifier(PROVIDER_ID);
admin.setResponderPortIdentifier(PORT);
admin.setReturnTimeout(RETURN_TIMEOUT_SECONDS);
admin.setProvisionPeriod(util.createTime(ISLE_Time.class, cds(now.minus(Duration.ofHours(1)))),
                         util.createTime(ISLE_Time.class, cds(now.plus(Duration.ofDays(1)))));
admin.configCompleted();
ISLE_ServiceInitiate initiate = admin.queryInterface(ISLE_ServiceInitiate.class);
ISLE_SIOpFactory ops = admin.queryInterface(ISLE_SIOpFactory.class);
```

`Inform` implements `ISLE_ServiceInform`: five callbacks the API calls on its own threads. The
example only queues what arrives, so that the application's thread can wait for it.

**After**: one line. Version 5, the only peer and port of the configuration, a return timeout of
30 s and a provision period from a minute ago to a year from now are the defaults; `InstanceConfig.builder(sii)` changes them, and
`ServiceInstanceFile` takes them from a service instance file.

```java
try (RafUser raf = sle.raf(Pass.RAF_SII)) { ... }
```

## BIND and START

**Before**: each operation is created from the factory, filled in, sent with a sequence count the
application keeps, and its return comes back through the inform, where the application checks the
result and reads the diagnostic itself.

```java
raf.invoke(raf.create(ISLE_Bind.class, SLE_OpType.sleOT_bind));
raf.awaitReturn(SLE_OpType.sleOT_bind);

IRAF_Start start = raf.create(IRAF_Start.class, SLE_OpType.sleOT_start);
start.setRequestedFrameQuality(RAF_RequestedFrameQuality.rafRQ_allFrames);
raf.invoke(start);
raf.awaitReturn(SLE_OpType.sleOT_start);
```

`create`, `invoke` and `awaitReturn` are the example's own helper around `createOperation`,
`initiateOpInvoke(op, seq++)` and a queue fed by `informOpReturn`; every 5.1.x application wrote
something like it.

**After**: every operation returns a `CompletableFuture`. A rejection fails it with a
`SleException` that names the operation and the SLE diagnostic.

```java
raf.bind().join();
raf.start(RafStart.allFrames()).join();
```

## Receiving frames

**Before**: frames arrive as `TRANSFER-DATA` invocations in `informOpInvoke`. The application
checks the operation type, reaches the data through `queryInterface` and converts the earth receive
time from CDS bytes.

```java
ISLE_Operation op = raf.awaitInvoke();
if (op.getOperationType() == SLE_OpType.sleOT_transferData)
{
    IRAF_TransferData frame = op.queryInterface(IRAF_TransferData.class);
    received.add(new Pass.Frame(instant(frame.getEarthReceiveTime()), frame.getData()));
}
```

**After**: a listener gets `Frame` records; the earth receive time is an `Instant`.

```java
raf.onData(frame -> received.add(new Pass.Frame(frame.earthReceiveTime(), frame.data())));
```

Notifications (loss of lock, production status, end of data, status reports) come the same way
through `onEvent`, as a sealed `ReturnEvent`.

## Uplinking CLTUs

**Before**: the application numbers the CLTUs, sets every field and asks for the radiation
notification; the notification is an `ASYNC-NOTIFY` to recognise among the invocations.

```java
ICLTU_TransferData transfer = cltu.create(ICLTU_TransferData.class, SLE_OpType.sleOT_transferData);
transfer.setCltuId(id++);
transfer.setData(data);
transfer.setDelayTime(0);
transfer.setRadiationNotification(SLE_SlduStatusNotification.sleSN_produceNotification);
cltu.invoke(transfer);
cltu.awaitReturn(SLE_OpType.sleOT_transferData);
...
ICLTU_AsyncNotify notify = op.queryInterface(ICLTU_AsyncNotify.class);
if (notify.getNotificationType() == CLTU_NotificationType.cltuNT_cltuRadiated)
{
    radiated.add(notify.getCltuLastProcessed());
}
```

**After**: the client numbers the CLTUs; the future completes with a `CltuReceipt` (identifier and
buffer space left), and radiation arrives as a `CltuEvent.Radiated`.

```java
cltu.onEvent(event -> {
    if (event instanceof CltuEvent.Radiated r)
    {
        radiated.add(r.cltuId());
    }
});
cltu.transferData(data).join();
```

`Cltu.of(data).radiateBetween(from, until)` sets the radiation window when one is needed.

## Ending the pass and errors

**Before**: STOP, then UNBIND with a reason, each with its return to check; if anything went wrong
on the way, a PEER-ABORT so the association does not stay open; then the service instance goes back
to the factory, and the builder is terminated and shut down. Errors come in four forms: an
`HRESULT`, a `SleApiException`, a negative result with a diagnostic in the return, and a protocol
abort through the inform.

**After**:

```java
raf.stop().join();
raf.unbind().join();
```

`close()` of a service instance aborts the association if there is one and releases the service
instance; `close()` of the `SleUser` does that for every service instance it created and stops the
API. Errors are a `SleException` with the operation and the
diagnostic as text, or a failed future.

## What did not change

- The CCSDS interfaces (`ccsds.sle.api.*`) and the methods of `ESLE_APIBuilder`: 5.1.x code keeps
  working.
- What goes over the wire: both versions bind the same service instances with the same version and
  credentials. The test above checks they see the same pass.
- The client API is built on the CCSDS API. `unwrap(Class)` on a service instance gives the
  `ISLE_*` interfaces for anything it does not cover.

[MIGRATION.md](MIGRATION.md) lists every change from 5.1.x in detail.
