package esa.sle.verification.golden;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iop.ISLE_ConfirmedOperation;
import ccsds.sle.api.isle.iop.ISLE_Operation;
import ccsds.sle.api.isle.iop.ISLE_OperationFactory;
import ccsds.sle.api.isle.iop.ISLE_PeerAbort;
import ccsds.sle.api.isle.iop.ISLE_TransferBuffer;
import ccsds.sle.api.isle.it.SLE_AbortOriginator;
import ccsds.sle.api.isle.it.SLE_ApplicationIdentifier;
import ccsds.sle.api.isle.it.SLE_OpType;
import ccsds.sle.api.isle.it.SLE_PeerAbortDiagnostic;
import ccsds.sle.api.isle.iutl.ISLE_UtilFactory;
import esa.sle.impl.api.apiop.sleop.EE_SLE_OpFactory;
import esa.sle.impl.api.apipx.pxdel.EE_APIPX_PDUTranslator;
import esa.sle.impl.api.apiut.EE_SLE_UtilityFactory;
import esa.sle.impl.ifs.gen.EE_Reference;
import esa.sle.verification.support.Hex;
import esa.sle.verification.support.RecordingReporter;
import esa.sle.verification.support.TestTimeSource;

/**
 * A user and a provider PDU translator talking to each other without sockets.
 * <p>
 * Every step writes what went over the wire (hex) and what the receiving side decoded
 * ({@link ISLE_Operation#print(int)}) into a transcript. Failures are part of the transcript too,
 * because preserving the behaviour includes preserving the rejections.
 */
final class Conversation
{
    /** Callback that turns a decoded invoke into the return the provider sends. */
    @FunctionalInterface
    interface Outcome
    {
        void apply(ISLE_ConfirmedOperation op) throws SleApiException;
    }

    static final Outcome POSITIVE = ISLE_ConfirmedOperation::setPositiveResult;

    /**
     * Changes a PDU on its way to the other side, for content this library does not send itself
     * but other implementations do.
     */
    @FunctionalInterface
    interface Rewrite
    {
        byte[] apply(byte[] pdu) throws IOException;
    }

    /** Building block of a script; may fail while creating or populating operations. */
    @FunctionalInterface
    interface Step
    {
        void run() throws SleApiException;
    }

    private static final AtomicInteger INSTANCES = new AtomicInteger();

    private static final int DUMP_LENGTH = 256;

    final SLE_ApplicationIdentifier service;

    final int version;

    final ISLE_OperationFactory userOps;

    final ISLE_UtilFactory userUtil;

    final ISLE_OperationFactory providerOps;

    final ISLE_UtilFactory providerUtil;

    private EE_APIPX_PDUTranslator userTx;

    private EE_APIPX_PDUTranslator providerTx;

    private final StringBuilder out = new StringBuilder();

    private int nextInvokeId = 1;

    Conversation(SLE_ApplicationIdentifier service, int version)
    {
        this.service = service;
        this.version = version;
        int n = INSTANCES.incrementAndGet();
        String userKey = "golden-user-" + n;
        String providerKey = "golden-provider-" + n;
        EE_SLE_UtilityFactory.initialiseInstance(userKey, new TestTimeSource());
        EE_SLE_OpFactory.initialiseInstance(userKey, new RecordingReporter("user"));
        EE_SLE_UtilityFactory.initialiseInstance(providerKey, new TestTimeSource());
        EE_SLE_OpFactory.initialiseInstance(providerKey, new RecordingReporter("provider"));
        this.userOps = EE_SLE_OpFactory.getInstance(userKey);
        this.userUtil = EE_SLE_UtilityFactory.getInstance(userKey);
        this.providerOps = EE_SLE_OpFactory.getInstance(providerKey);
        this.providerUtil = EE_SLE_UtilityFactory.getInstance(providerKey);
        resetTranslators();
        line("# " + service + " version " + version);
    }

    /**
     * Fresh translators on both sides. Needed before every BIND after the first one, because a
     * provider translator decodes exactly one BIND in its lifetime.
     */
    void resetTranslators()
    {
        this.userTx = new EE_APIPX_PDUTranslator(this.userOps, this.userUtil);
        this.providerTx = new EE_APIPX_PDUTranslator(this.providerOps, this.providerUtil);
    }

    <T extends ISLE_Operation> T userOp(Class<T> iid, SLE_OpType type) throws SleApiException
    {
        return this.userOps.createOperation(iid, type, this.service, this.version);
    }

    <T extends ISLE_Operation> T providerOp(Class<T> iid, SLE_OpType type) throws SleApiException
    {
        return this.providerOps.createOperation(iid, type, this.service, this.version);
    }

    void section(String title)
    {
        line("");
        line("== " + title);
    }

    void note(String text)
    {
        line("   note: " + text);
    }

    /** Runs a step; a failure while building operations is recorded and the script continues. */
    void attempt(String label, Step step)
    {
        try
        {
            step.run();
        }
        catch (SleApiException | RuntimeException e)
        {
            line("   " + label + ": setup failed: " + describe(e));
        }
    }

    /** User encodes an invoke, provider decodes it. Returns the provider's view, or null. */
    ISLE_Operation userInvokes(String label, ISLE_Operation op)
    {
        line(">> " + label + " (user invoke)");
        ISLE_ConfirmedOperation confirmed = op.queryInterface(ISLE_ConfirmedOperation.class);
        if (confirmed != null)
        {
            confirmed.setInvokeId(this.nextInvokeId++);
        }
        byte[] pdu = encode(this.userTx, op, true);
        if (pdu == null)
        {
            return null;
        }
        SLE_ApplicationIdentifier expected = op.getOperationType() == SLE_OpType.sleOT_bind
                ? SLE_ApplicationIdentifier.sleAI_invalid
                : this.service;
        return decode(this.providerTx, pdu, expected, "provider");
    }

    /** Provider turns the decoded invoke into a return, user decodes it. */
    void providerReturns(String label, ISLE_Operation decodedInvoke, Outcome outcome)
    {
        providerReturns(label, decodedInvoke, outcome, null);
    }

    /**
     * Like {@link #providerReturns(String, ISLE_Operation, Outcome)}, the PDU rewritten before the
     * user decodes it. Returns the user's view of the return, or null.
     */
    ISLE_Operation providerReturns(String label, ISLE_Operation decodedInvoke, Outcome outcome, Rewrite rewrite)
    {
        line("<< " + label + " (provider return)");
        if (decodedInvoke == null)
        {
            line("   skipped: invoke was not decoded");
            return null;
        }
        ISLE_ConfirmedOperation confirmed = decodedInvoke.queryInterface(ISLE_ConfirmedOperation.class);
        if (confirmed == null)
        {
            line("   skipped: not a confirmed operation");
            return null;
        }
        try
        {
            outcome.apply(confirmed);
        }
        catch (SleApiException | RuntimeException e)
        {
            line("   setting the result failed: " + describe(e));
            return null;
        }
        byte[] pdu = encode(this.providerTx, decodedInvoke, false);
        if (pdu != null && rewrite != null)
        {
            try
            {
                pdu = rewrite.apply(pdu);
                line("   rewritten: " + Hex.of(pdu));
            }
            catch (IOException | RuntimeException e)
            {
                line("   rewrite failed: " + describe(e));
                return null;
            }
        }
        return pdu == null ? null : decode(this.userTx, pdu, this.service, "user");
    }

    /**
     * Runs the argument check the service instance runs before it sends an invoke ({@code invoke})
     * or a return. Returns whether the operation passed.
     */
    boolean check(String label, ISLE_Operation op, boolean invoke)
    {
        try
        {
            if (invoke)
            {
                op.verifyInvocationArguments();
            }
            else
            {
                op.queryInterface(ISLE_ConfirmedOperation.class).verifyReturnArguments();
            }
            line("   check " + label + ": accepted");
            return true;
        }
        catch (SleApiException | RuntimeException e)
        {
            line("   check " + label + ": rejected: " + describe(e));
            return false;
        }
    }

    /** Invoke followed by a return, the common case for confirmed operations. */
    void exchange(String label, ISLE_Operation invoke, Outcome outcome)
    {
        ISLE_Operation decoded = userInvokes(label, invoke);
        providerReturns(label, decoded, outcome);
    }

    /** Unconfirmed operation sent by the provider (transfer buffer, status report, notify). */
    void providerInvokes(String label, ISLE_Operation op)
    {
        line(">> " + label + " (provider invoke)");
        byte[] pdu = encode(this.providerTx, op, true);
        if (pdu == null)
        {
            return;
        }
        ISLE_Operation decoded = decode(this.userTx, pdu, this.service, "user");
        ISLE_TransferBuffer buffer = decoded == null ? null : decoded.queryInterface(ISLE_TransferBuffer.class);
        if (buffer != null)
        {
            buffer.reset();
            int i = 0;
            while (buffer.moreData())
            {
                ISLE_Operation element = buffer.next();
                line("   buffer element " + (i++) + ":");
                indent(element.print(DUMP_LENGTH));
            }
        }
    }

    void peerAbort(SLE_PeerAbortDiagnostic diagnostic)
    {
        line(">> PEER-ABORT " + diagnostic + " (user invoke)");
        try
        {
            ISLE_PeerAbort abort = userOp(ISLE_PeerAbort.class, SLE_OpType.sleOT_peerAbort);
            abort.setPeerAbortDiagnostic(diagnostic);
            int code = this.userTx.encode(abort);
            line("   wire code: " + code);
            ISLE_Operation decoded = this.providerTx.decode(code, SLE_AbortOriginator.sleAO_peer, this.service);
            line("   provider decoded:");
            indent(decoded == null ? "<null>" : decoded.print(DUMP_LENGTH));
        }
        catch (SleApiException | RuntimeException e)
        {
            line("   failed: " + describe(e));
        }
    }

    String transcript()
    {
        return this.out.toString();
    }

    private byte[] encode(EE_APIPX_PDUTranslator tx, ISLE_Operation op, boolean invoke)
    {
        try
        {
            byte[] pdu = tx.encode(op, invoke);
            line("   pdu: " + Hex.of(pdu));
            return pdu;
        }
        catch (SleApiException | IOException | RuntimeException e)
        {
            line("   encode failed: " + describe(e));
            return null;
        }
    }

    private ISLE_Operation decode(EE_APIPX_PDUTranslator tx, byte[] pdu, SLE_ApplicationIdentifier type, String side)
    {
        EE_Reference<Boolean> isInvoke = new EE_Reference<>();
        try
        {
            ISLE_Operation op = tx.decode(pdu, type, isInvoke);
            line("   " + side + " decoded (invoke=" + isInvoke.getReference() + "):");
            indent(op == null ? "<null>" : op.print(DUMP_LENGTH));
            return op;
        }
        catch (SleApiException | RuntimeException e)
        {
            line("   " + side + " decode failed: " + describe(e));
            return null;
        }
    }

    /**
     * Exception class and API result code only. Messages of JDK exceptions (for example helpful
     * NullPointerException messages) differ between Java versions and would make the transcript
     * depend on the JVM.
     */
    private static String describe(Exception e)
    {
        if (e instanceof SleApiException sle)
        {
            return "SleApiException " + sle.getHResult() + " (" + sle.getMessage() + ")";
        }
        return e.getClass().getSimpleName();
    }

    private void indent(String text)
    {
        text.lines().forEach(l -> line("      " + l.stripTrailing()));
    }

    private void line(String text)
    {
        this.out.append(text).append('\n');
    }
}
