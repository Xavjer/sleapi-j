package esa.sle.client;

import java.io.IOException;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

/**
 * The service instances of an SLE service instance configuration file (SICF), the file in which
 * service management describes what a provider offers, one group per service instance:
 *
 * <pre>
 * BEGIN_OBJECT = SLE-SI-CONFIGURATION;
 *      VERSION = 1;
 *      BEGIN_GROUP = R-AF-TS-P$1;
 *           service-instance-id = "sagr=1.spack=PASS1.rsl-fg=1.raf=onlt1";
 *           service-instance-start-time = VOID;
 *           service-instance-stop-time = VOID;
 *           initiator-id = "MCS";
 *           responder-id = "STATION";
 *           responder-port-id = "PORT_TM1";
 *           return-timeout-period = 120;
 *           delivery-mode = TIMELY_ONLINE;
 *           permitted-frame-quality = "allFrames.erredFramesOnly.goodFramesOnly";
 *           latency-limit = 1;
 *           transfer-buffer-size = 240;
 *      END_GROUP = R-AF-TS-P$1;
 * END_OBJECT = SLE-SI-CONFIGURATION;
 * </pre>
 *
 * A provider offers each instance with the values of its group; a user takes the identifier, the
 * provider's peer and responder port and the return timeout from it:
 *
 * <pre>{@code
 * ServiceInstanceFile sicf = ServiceInstanceFile.read(Path.of("SICF.DSN"));
 * RafProvider raf = provider.raf(sicf.instance(sii, ServiceInstanceFile.Raf.class));
 * RafUser user = sle.raf(sicf.instance(sii).forUser());
 * }</pre>
 *
 * Groups are recognised by name: {@code R-AF-TS}, {@code R-CF-TS}, {@code R-OCF-TS},
 * {@code F-CLTU-TS} and {@code F-SP-TS}, with any suffix. Values are read as ESA's SI file parser
 * ({@code esa.sle.java.api.si.config}) reads them, among them {@code plop-in-effect} 0 for PLOP-1
 * and 1 for PLOP-2, and {@code protocol-abort-clear-enabled} TRUE for abort. Every value stays
 * available in {@link Common#values()}, also those the API has no setting for (the maximum CLTU
 * delay, for instance); FSP groups are read that far only, as there is no sample of their values
 * yet. A value that cannot be read is an error with its line; an {@code END_GROUP} whose name
 * differs from its {@code BEGIN_GROUP}, and a key the service does not know, are logged.
 */
public final class ServiceInstanceFile
{
    private static final System.Logger LOG = System.getLogger("esa.sle.client");

    /** The keys every group may have. */
    private static final Set<String> COMMON_KEYS = Set.of("service-instance-id", "service-instance-start-time",
                                                          "service-instance-stop-time", "initiator-id",
                                                          "responder-id", "responder-port-id",
                                                          "return-timeout-period", "service-version-number",
                                                          "initiator", "minimum-reporting-cycle",
                                                          "maximum-reporting-cycle", "reporting-cycle");

    private static final Set<String> RETURN_KEYS = Set.of("delivery-mode", "latency-limit", "transfer-buffer-size",
                                                          "maximum-delivery-rate");

    private static final Set<String> CLTU_KEYS = Set.of("maximum-cltu-length", "minimum-cltu-delay",
                                                        "maximum-cltu-delay", "bit-lock-required",
                                                        "rf-available-required", "protocol-abort-clear-enabled",
                                                        "acquisition-sequence-length", "clcw-physical-channel",
                                                        "clcw-global-vcid", "modulation-frequency", "modulation-index",
                                                        "notification-mode", "plop-1-idle-sequence-length",
                                                        "plop-in-effect", "subcarrier-to-bit-rate-ratio");

    private static final Pattern GVCID = Pattern.compile("\\(\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*(\\d+|\\*)\\s*\\)");

    /** CCSDS ASCII time code A (month and day) or B (day of year), seconds optional. */
    private static final Pattern TIME = Pattern.compile("(\\d{4})-(?:(\\d{2})-(\\d{2})|(\\d{3}))T(\\d{2}):(\\d{2})"
                                                        + "(?::(\\d{2})(?:\\.(\\d{1,9}))?)?Z?");

    /**
     * What every service instance has.
     *
     * @param group the name of its group in the file
     * @param initiatorId the user, who binds
     * @param responderId the provider
     * @param version {@code service-version-number}; 5 if the file has none
     * @param returnTimeout {@code return-timeout-period}; 30 s if the file has none
     * @param provisionStart empty for {@code VOID}
     * @param provisionStop empty for {@code VOID}
     * @param values every key of the group (in lower case) with its value as written, quotes
     *            removed
     */
    public record Common(String group, String sii, String initiatorId, String responderId, String responderPort,
            int version, Duration returnTimeout, Optional<Instant> provisionStart, Optional<Instant> provisionStop,
            Map<String, String> values)
    {
        public Common
        {
            values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
        }

        private InstanceConfig instance(String peer)
        {
            InstanceConfig.Builder b = InstanceConfig.builder(this.sii)
                    .peer(peer)
                    .responderPort(this.responderPort)
                    .version(this.version)
                    .returnTimeout(this.returnTimeout);
            this.provisionStart.ifPresent(b::provisionStart);
            this.provisionStop.ifPresent(b::provisionStop);
            return b.build();
        }
    }

    /** A service instance of the file. */
    public sealed interface ServiceInstance permits Raf, Rcf, Rocf, Cltu, Fsp
    {
        Common common();

        /** The instance as its provider offers it: the peer is the user ({@code initiator-id}). */
        default InstanceConfig forProvider()
        {
            return common().instance(common().initiatorId());
        }

        /** The instance as its user binds it: the peer is the provider ({@code responder-id}). */
        default InstanceConfig forUser()
        {
            return common().instance(common().responderId());
        }
    }

    /** A RAF instance, for {@link SleProvider#raf(Raf)}. */
    public record Raf(Common common, ReturnProviderSettings settings, Set<RafStart.RequestedQuality> permittedQualities)
            implements ServiceInstance
    {
        public Raf
        {
            permittedQualities = Collections.unmodifiableSet(EnumSet.copyOf(permittedQualities));
        }
    }

    /** An RCF instance, for {@link SleProvider#rcf(Rcf)}. */
    public record Rcf(Common common, ReturnProviderSettings settings, Set<Gvcid> permittedChannels)
            implements ServiceInstance
    {
        public Rcf
        {
            permittedChannels = Collections.unmodifiableSet(new LinkedHashSet<>(permittedChannels));
        }
    }

    /** A ROCF instance, for {@link SleProvider#rocf(Rocf)}. */
    public record Rocf(Common common, ReturnProviderSettings settings, RocfPermissions permissions)
            implements ServiceInstance
    {
    }

    /** A CLTU instance, for {@link SleProvider#cltu(Cltu)}. */
    public record Cltu(Common common, CltuProviderSettings settings) implements ServiceInstance
    {
    }

    /** An FSP instance: its common values only (see the class description). */
    public record Fsp(Common common) implements ServiceInstance
    {
    }

    private final String name;

    private final Map<String, String> header;

    private final int fileVersion;

    private final Optional<Instant> creationDate;

    private final List<ServiceInstance> instances;

    private ServiceInstanceFile(String name, Map<String, String> header, int fileVersion, Optional<Instant> creationDate,
                                List<ServiceInstance> instances)
    {
        this.name = name;
        this.header = Collections.unmodifiableMap(header);
        this.fileVersion = fileVersion;
        this.creationDate = creationDate;
        this.instances = List.copyOf(instances);
    }

    /**
     * Reads a file.
     *
     * @throws IllegalArgumentException if the file is malformed or a value cannot be read; the
     *             message names the line
     */
    public static ServiceInstanceFile read(Path file) throws IOException
    {
        return parse(file.toString(), Files.readString(file, StandardCharsets.UTF_8));
    }

    /**
     * Reads the content of a file held in memory.
     *
     * @param name for messages
     * @throws IllegalArgumentException if the text is malformed or a value cannot be read; the
     *             message names the line
     */
    public static ServiceInstanceFile parse(String name, String text)
    {
        return new Reader(name).read(text);
    }

    /** The service instances in the order of the file. */
    public List<ServiceInstance> instances()
    {
        return this.instances;
    }

    /**
     * The service instance with the given identifier.
     *
     * @throws IllegalArgumentException if the file has none
     */
    public ServiceInstance instance(String sii)
    {
        return this.instances.stream()
                .filter(i -> i.common().sii().equals(sii))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(this.name + " has no service instance " + sii));
    }

    /**
     * The service instance with the given identifier, of the given service.
     *
     * @throws IllegalArgumentException if the file has none, or one of another service
     */
    public <T extends ServiceInstance> T instance(String sii, Class<T> service)
    {
        ServiceInstance i = instance(sii);
        if (!service.isInstance(i))
        {
            throw new IllegalArgumentException(sii + " is " + i.getClass().getSimpleName().toUpperCase(Locale.ROOT)
                                               + ", not " + service.getSimpleName().toUpperCase(Locale.ROOT));
        }
        return service.cast(i);
    }

    /** {@code DESCRIPTION}, empty if the file has none. */
    public String description()
    {
        return this.header.getOrDefault("description", "");
    }

    /** {@code REQUESTER_NAME}, empty if the file has none. */
    public String requesterName()
    {
        return this.header.getOrDefault("requester_name", "");
    }

    /** {@code CREATION_DATE}, empty if the file has none. */
    public Optional<Instant> creationDate()
    {
        return this.creationDate;
    }

    /** The {@code VERSION} of the file (not of the services); 0 if the file has none. */
    public int fileVersion()
    {
        return this.fileVersion;
    }

    /** A {@code key = value;} line, with its line number. */
    private record Statement(int line, String key, String value)
    {
    }

    /** Reads the text into groups, then each group into its service instance. */
    private static final class Reader
    {
        private final String name;

        private final Map<String, String> header = new LinkedHashMap<>();

        private final List<ServiceInstance> instances = new ArrayList<>();

        private int version;

        private @Nullable Instant created;

        Reader(String name)
        {
            this.name = name;
        }

        ServiceInstanceFile read(String text)
        {
            boolean inObject = false;
            boolean ended = false;
            @Nullable Statement begin = null;
            Map<String, Statement> group = new LinkedHashMap<>();
            String[] lines = text.split("\\R", -1);
            for (int n = 1; n <= lines.length; n++)
            {
                String line = lines[n - 1].strip();
                if (line.isEmpty())
                {
                    continue;
                }
                Statement s = statement(n, line);
                if (ended)
                {
                    throw error(n, "text after END_OBJECT");
                }
                if (!inObject)
                {
                    if (!s.key().equals("begin_object") || !s.value().equalsIgnoreCase("SLE-SI-CONFIGURATION"))
                    {
                        throw error(n, "expected BEGIN_OBJECT = SLE-SI-CONFIGURATION");
                    }
                    inObject = true;
                    continue;
                }
                if (begin == null)
                {
                    switch (s.key())
                    {
                    case "begin_group" -> begin = s;
                    case "end_object" -> ended = true;
                    case "end_group" -> throw error(n, "END_GROUP without BEGIN_GROUP");
                    default -> header(s);
                    }
                    continue;
                }
                switch (s.key())
                {
                case "end_group" ->
                {
                    if (!s.value().equals(begin.value()))
                    {
                        LOG.log(Level.WARNING, this.name + ":" + n + ": END_GROUP = " + s.value()
                                               + " closes the group " + begin.value() + " of line " + begin.line());
                    }
                    this.instances.add(instance(begin, group));
                    begin = null;
                    group = new LinkedHashMap<>();
                }
                case "begin_group" -> throw error(n, "BEGIN_GROUP inside the group " + begin.value() + " of line "
                                                     + begin.line());
                case "end_object", "begin_object" -> throw error(n, "the group " + begin.value() + " of line "
                                                                    + begin.line() + " is not closed");
                default ->
                {
                    Statement before = group.putIfAbsent(s.key(), s);
                    if (before != null)
                    {
                        throw error(n, s.key() + " again (line " + before.line() + ")");
                    }
                }
                }
            }
            if (begin != null)
            {
                throw error(begin.line(), "the group " + begin.value() + " is not closed");
            }
            if (!inObject || !ended)
            {
                throw new IllegalArgumentException(this.name + ": no BEGIN_OBJECT ... END_OBJECT");
            }
            return new ServiceInstanceFile(this.name, this.header, this.version, Optional.ofNullable(this.created),
                                           this.instances);
        }

        private void header(Statement s)
        {
            try
            {
                if (s.key().equals("version"))
                {
                    this.version = Integer.parseInt(s.value());
                }
                else if (s.key().equals("creation_date"))
                {
                    this.created = time(s.value());
                }
            }
            catch (IllegalArgumentException e)
            {
                throw error(s.line(), s.key().toUpperCase(Locale.ROOT) + " '" + s.value() + "': "
                                      + (e instanceof NumberFormatException ? "not a number" : e.getMessage()));
            }
            // DESCRIPTION, REQUESTER_NAME and whatever else the header has are kept as written
            this.header.put(s.key(), s.value());
        }

        private Statement statement(int n, String line)
        {
            int eq = line.indexOf('=');
            if (eq < 1)
            {
                throw error(n, "expected key = value;");
            }
            String key = line.substring(0, eq).strip().toLowerCase(Locale.ROOT);
            String value = line.substring(eq + 1).strip();
            if (value.endsWith(";"))
            {
                value = value.substring(0, value.length() - 1).strip();
            }
            if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\""))
            {
                value = value.substring(1, value.length() - 1);
            }
            if (key.isEmpty() || key.chars().anyMatch(Character::isWhitespace))
            {
                throw error(n, "expected key = value;");
            }
            return new Statement(n, key, value);
        }

        private ServiceInstance instance(Statement begin, Map<String, Statement> group)
        {
            String type = begin.value().toUpperCase(Locale.ROOT);
            Group g = new Group(begin, group);
            if (type.startsWith("R-AF-TS"))
            {
                g.known(RETURN_KEYS, Set.of("permitted-frame-quality"));
                return new Raf(g.common(6), g.returnSettings(), g.list("permitted-frame-quality", Group::quality)
                        .map(EnumSet::copyOf)
                        .orElse(EnumSet.allOf(RafStart.RequestedQuality.class)));
            }
            if (type.startsWith("R-CF-TS"))
            {
                g.known(RETURN_KEYS, Set.of("permitted-vcids"));
                return new Rcf(g.common(6), g.returnSettings(), g.gvcids("permitted-vcids"));
            }
            if (type.startsWith("R-OCF-TS"))
            {
                g.known(RETURN_KEYS, Set.of("permitted-vcids", "permitted-tcvcids", "permitted-control-word-types",
                                            "permitted-update-modes"));
                Set<Gvcid> gvcids = g.gvcids("permitted-vcids");
                Set<RocfStart.ControlWords> words = g.list("permitted-control-word-types", Group::controlWords)
                        .map(EnumSet::copyOf)
                        .orElse(EnumSet.allOf(RocfStart.ControlWords.class));
                Set<Integer> tcvcids = g.list("permitted-tcvcids", v -> Group.range(v, 0, 63))
                        .<Set<Integer>> map(LinkedHashSet::new)
                        .orElse(Set.of());
                Set<RocfStart.UpdateMode> modes = g.list("permitted-update-modes", Group::updateMode)
                        .map(EnumSet::copyOf)
                        .orElse(EnumSet.allOf(RocfStart.UpdateMode.class));
                return new Rocf(g.common(6), g.returnSettings(), g.build("permitted-vcids",
                                                                         () -> new RocfPermissions(gvcids, words,
                                                                                                   tcvcids, modes)));
            }
            if (type.startsWith("F-CLTU-TS"))
            {
                g.known(CLTU_KEYS, Set.of());
                return new Cltu(g.common(6), g.cltuSettings());
            }
            if (type.startsWith("F-SP-TS"))
            {
                return new Fsp(g.common(5));
            }
            throw error(begin.line(), "no service known by the group name " + begin.value());
        }

        private IllegalArgumentException error(int line, String message)
        {
            return new IllegalArgumentException(this.name + ":" + line + ": " + message);
        }

        /** The statements of one group, read into values. */
        private final class Group
        {
            private final Statement begin;

            private final Map<String, Statement> statements;

            Group(Statement begin, Map<String, Statement> statements)
            {
                this.begin = begin;
                this.statements = statements;
            }

            /** Logs the keys that neither every group nor this service has. */
            void known(Set<String> service, Set<String> more)
            {
                for (Statement s : this.statements.values())
                {
                    if (!COMMON_KEYS.contains(s.key()) && !service.contains(s.key()) && !more.contains(s.key()))
                    {
                        LOG.log(Level.WARNING, Reader.this.name + ":" + s.line() + ": " + s.key()
                                               + " is not a key of " + this.begin.value() + "; kept in the values");
                    }
                }
            }

            /** The values every group has; the highest version is 6 for RAF, RCF, ROCF and CLTU, 5 for FSP. */
            Common common(int highestVersion)
            {
                Map<String, String> values = new LinkedHashMap<>();
                this.statements.values().forEach(s -> values.put(s.key(), s.value()));
                String initiator = optional("initiator").orElse("USER");
                if (!initiator.equalsIgnoreCase("USER"))
                {
                    throw at("initiator", "the provider binding (" + initiator + ") is not supported");
                }
                return new Common(this.begin.value(), required("service-instance-id"), required("initiator-id"),
                                  required("responder-id"), required("responder-port-id"),
                                  number("service-version-number", 1, highestVersion).orElse(5),
                                  Duration.ofSeconds(number("return-timeout-period", 1, 600).orElse(30)),
                                  optionalTime("service-instance-start-time"),
                                  optionalTime("service-instance-stop-time"), values);
            }

            ReturnProviderSettings returnSettings()
            {
                ReturnProviderSettings d = ReturnProviderSettings.timelyOnline();
                DeliveryMode mode = value("delivery-mode", v -> switch (v.toUpperCase(Locale.ROOT))
                {
                case "TIMELY_ONLINE" -> DeliveryMode.TIMELY_ONLINE;
                case "COMPLETE_ONLINE" -> DeliveryMode.COMPLETE_ONLINE;
                case "OFFLINE" -> DeliveryMode.OFFLINE;
                default -> throw new IllegalArgumentException("TIMELY_ONLINE, COMPLETE_ONLINE or OFFLINE");
                }).orElse(d.deliveryMode());
                Duration latency = number("latency-limit", 1, 65535).<Duration> map(Duration::ofSeconds)
                        .orElse(d.latencyLimit());
                int buffer = number("transfer-buffer-size", 1, Integer.MAX_VALUE).orElse(d.transferBufferSize());
                Duration cycle = number("minimum-reporting-cycle", 1, 600).<Duration> map(Duration::ofSeconds)
                        .orElse(d.minimumReportingCycle());
                return build("delivery-mode", () -> new ReturnProviderSettings(mode, latency, buffer, cycle,
                                                                               d.initialProduction(),
                                                                               d.initialLock()));
            }

            CltuProviderSettings cltuSettings()
            {
                CltuProviderSettings d = CltuProviderSettings.defaults();
                long length = longNumber("maximum-cltu-length", 1, Long.MAX_VALUE).orElse(d.maximumCltuLength());
                CltuParameter.Plop plop = value("plop-in-effect", v -> switch (v)
                {
                case "0" -> CltuParameter.Plop.PLOP_1;
                case "1" -> CltuParameter.Plop.PLOP_2;
                default -> throw new IllegalArgumentException("0 (PLOP-1) or 1 (PLOP-2)");
                }).orElse(d.plop());
                CltuParameter.NotificationMode notification = value("notification-mode",
                                                                    v -> switch (v.toLowerCase(Locale.ROOT))
                                                                    {
                                                                    case "immediate" -> CltuParameter.NotificationMode.IMMEDIATE;
                                                                    case "deferred" -> CltuParameter.NotificationMode.DEFERRED;
                                                                    default -> throw new IllegalArgumentException("immediate or deferred");
                                                                    })
                        .orElse(d.notificationMode());
                CltuParameter.ProtocolAbortMode abort = bool("protocol-abort-clear-enabled")
                        .map(b -> b ? CltuParameter.ProtocolAbortMode.ABORT : CltuParameter.ProtocolAbortMode.CONTINUE)
                        .orElse(d.protocolAbortMode());
                Optional<Gvcid> clcw = value("clcw-global-vcid", Group::gvcid);
                Optional<String> clcwPhysical = optional("clcw-physical-channel");
                long frequency = longNumber("modulation-frequency", 1, Long.MAX_VALUE).orElse(d.modulationFrequency());
                int index = number("modulation-index", 1, 65535).orElse(d.modulationIndex());
                int ratio = number("subcarrier-to-bit-rate-ratio", 1, 65535).orElse(d.subcarrierToBitRateRatio());
                boolean bitLock = bool("bit-lock-required").orElse(d.bitLockRequired());
                boolean rfAvailable = bool("rf-available-required").orElse(d.rfAvailableRequired());
                int acquisition = number("acquisition-sequence-length", 0, 65535).orElse(d.acquisitionSequenceLength());
                int idle = number("plop-1-idle-sequence-length", 0, 65535).orElse(d.plop1IdleSequenceLength());
                Duration delay = longNumber("minimum-cltu-delay", 0, 4294967295L)
                        .map(us -> Duration.of(us, ChronoUnit.MICROS))
                        .orElse(d.minimumDelayTime());
                Duration cycle = number("minimum-reporting-cycle", 1, 600).<Duration> map(Duration::ofSeconds)
                        .orElse(d.minimumReportingCycle());
                return build("maximum-cltu-length",
                             () -> new CltuProviderSettings(length, Math.max(d.bufferSize(), length), plop, frequency,
                                                            index, ratio, bitLock, rfAvailable, notification, abort,
                                                            acquisition, idle, delay, cycle, d.initialProduction(),
                                                            d.initialUplink(), clcw, clcwPhysical));
            }

            Set<Gvcid> gvcids(String key)
            {
                String v = required(key);
                Set<Gvcid> result = new LinkedHashSet<>();
                Matcher m = GVCID.matcher(v);
                int end = 0;
                while (m.find())
                {
                    String between = v.substring(end, m.start()).strip();
                    if (!between.equals(end == 0 ? "" : "."))
                    {
                        throw at(key, "expected (spacecraft,version,channel).(...), channel a number or *");
                    }
                    try
                    {
                        result.add(gvcid(m));
                    }
                    catch (IllegalArgumentException e)
                    {
                        throw at(key, m.group() + ": " + e.getMessage());
                    }
                    end = m.end();
                }
                if (result.isEmpty() || !v.substring(end).isBlank())
                {
                    throw at(key, "expected (spacecraft,version,channel).(...), channel a number or *");
                }
                return result;
            }

            private static Gvcid gvcid(String v)
            {
                Matcher m = GVCID.matcher(v.strip());
                if (!m.matches())
                {
                    throw new IllegalArgumentException("expected (spacecraft,version,channel), channel a number or *");
                }
                return gvcid(m);
            }

            private static Gvcid gvcid(Matcher m)
            {
                int scid = Integer.parseInt(m.group(1));
                int version = Integer.parseInt(m.group(2));
                return m.group(3).equals("*") ? Gvcid.masterChannel(scid, version)
                        : Gvcid.virtualChannel(scid, version, Integer.parseInt(m.group(3)));
            }

            private static RafStart.RequestedQuality quality(String v)
            {
                return switch (v.toLowerCase(Locale.ROOT))
                {
                case "allframes" -> RafStart.RequestedQuality.ALL_FRAMES;
                case "erredframesonly" -> RafStart.RequestedQuality.ERRED_FRAMES_ONLY;
                case "goodframesonly" -> RafStart.RequestedQuality.GOOD_FRAMES_ONLY;
                default -> throw new IllegalArgumentException("allFrames, erredFramesOnly or goodFramesOnly: " + v);
                };
            }

            private static RocfStart.ControlWords controlWords(String v)
            {
                return switch (v.toLowerCase(Locale.ROOT))
                {
                case "all" -> RocfStart.ControlWords.ALL;
                case "clcw" -> RocfStart.ControlWords.CLCW;
                case "notclcw" -> RocfStart.ControlWords.NOT_CLCW;
                default -> throw new IllegalArgumentException("all, clcw or notClcw: " + v);
                };
            }

            private static RocfStart.UpdateMode updateMode(String v)
            {
                return switch (v.toLowerCase(Locale.ROOT))
                {
                case "continuous" -> RocfStart.UpdateMode.CONTINUOUS;
                case "changebased" -> RocfStart.UpdateMode.CHANGE_BASED;
                default -> throw new IllegalArgumentException("continuous or changeBased: " + v);
                };
            }

            private static Integer range(String v, int min, int max)
            {
                int n = Integer.parseInt(v.strip());
                if (n < min || n > max)
                {
                    throw new IllegalArgumentException(n + " is not in " + min + " to " + max);
                }
                return n;
            }

            /** A dot separated list, each element read by {@code element}. */
            <T> Optional<List<T>> list(String key, Function<String, T> element)
            {
                return value(key, v -> {
                    List<T> result = new ArrayList<>();
                    for (String e : v.split("\\.", -1))
                    {
                        result.add(element.apply(e.strip()));
                    }
                    return result;
                });
            }

            Optional<Integer> number(String key, int min, int max)
            {
                return value(key, v -> range(v, min, max));
            }

            Optional<Long> longNumber(String key, long min, long max)
            {
                return value(key, v -> {
                    long n = Long.parseLong(v);
                    if (n < min || n > max)
                    {
                        throw new IllegalArgumentException(n + " is not in " + min + " to " + max);
                    }
                    return n;
                });
            }

            Optional<Boolean> bool(String key)
            {
                return value(key, v -> switch (v.toUpperCase(Locale.ROOT))
                {
                case "TRUE" -> Boolean.TRUE;
                case "FALSE" -> Boolean.FALSE;
                default -> throw new IllegalArgumentException("TRUE or FALSE");
                });
            }

            Optional<Instant> optionalTime(String key)
            {
                Optional<String> v = optional(key);
                if (v.isEmpty() || v.get().equalsIgnoreCase("VOID"))
                {
                    return Optional.empty();
                }
                return value(key, ServiceInstanceFile::time);
            }

            String required(String key)
            {
                return optional(key).orElseThrow(() -> new IllegalArgumentException(
                        Reader.this.name + ":" + this.begin.line() + ": the group " + this.begin.value() + " has no "
                        + key));
            }

            Optional<String> optional(String key)
            {
                Statement s = this.statements.get(key);
                return s == null || s.value().isEmpty() ? Optional.empty() : Optional.of(s.value());
            }

            /** The value of the key read by {@code reader}; empty if the group has no such key. */
            <T> Optional<T> value(String key, Function<String, T> reader)
            {
                Statement s = this.statements.get(key);
                if (s == null)
                {
                    return Optional.empty();
                }
                try
                {
                    return Optional.of(reader.apply(s.value()));
                }
                catch (RuntimeException e)
                {
                    throw at(key, "'" + s.value() + "': " + message(e));
                }
            }

            /** Builds what the values make, reporting a rejection at the line of {@code key}. */
            <T> T build(String key, Supplier<T> builder)
            {
                try
                {
                    return builder.get();
                }
                catch (IllegalArgumentException e)
                {
                    throw at(key, message(e));
                }
            }

            IllegalArgumentException at(String key, String message)
            {
                Statement s = this.statements.get(key);
                int line = s != null ? s.line() : this.begin.line();
                return error(line, (s != null ? key + ": " : this.begin.value() + ": ") + message);
            }

            private static String message(RuntimeException e)
            {
                return e instanceof NumberFormatException ? "not a number" : String.valueOf(e.getMessage());
            }
        }
    }

    /** CCSDS ASCII time code A or B, in UTC, seconds and their fraction optional. */
    static Instant time(String v)
    {
        Matcher m = TIME.matcher(v.strip());
        if (!m.matches())
        {
            throw new IllegalArgumentException("expected YYYY-MM-DDThh:mm[:ss[.fff]] or YYYY-DDDThh:mm[:ss[.fff]]");
        }
        try
        {
            int year = Integer.parseInt(m.group(1));
            LocalDate date = m.group(4) != null ? LocalDate.ofYearDay(year, Integer.parseInt(m.group(4)))
                    : LocalDate.of(year, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
            String fraction = m.group(8) == null ? "0" : (m.group(8) + "00000000").substring(0, 9);
            LocalTime time = LocalTime.of(Integer.parseInt(m.group(5)), Integer.parseInt(m.group(6)),
                                          m.group(7) == null ? 0 : Integer.parseInt(m.group(7)),
                                          Integer.parseInt(fraction));
            return date.atTime(time).toInstant(ZoneOffset.UTC);
        }
        catch (java.time.DateTimeException e)
        {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }
}
