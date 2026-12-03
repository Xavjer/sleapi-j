package esa.sle.impl.api.apiop.rcfop;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import ccsds.sle.api.isle.exception.HRESULT;
import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isrv.ircf.types.RCF_ChannelType;
import ccsds.sle.api.isrv.ircf.types.RCF_Gvcid;
import ccsds.sle.api.isrv.ircf.types.RCF_ParameterName;

/** P8.1: USLP channels (frame version 12, 16-bit spacecraft ID) in RCF, from version 6 on. */
class EE_RCF_UslpTest
{
    private static RCF_Gvcid channel(int frameVersion, int scid, int vcid)
    {
        RCF_Gvcid id = new RCF_Gvcid();
        id.setVersion(frameVersion);
        id.setScid(scid);
        id.setType(RCF_ChannelType.rcfCT_VirtualChannel);
        id.setVcid(vcid);
        return id;
    }

    private static EE_RCF_Start start(int version, RCF_Gvcid gvcid)
    {
        EE_RCF_Start op = new EE_RCF_Start(version, null);
        op.setGvcid(gvcid);
        return op;
    }

    @Test
    void aUslpChannelCanBeStartedInVersionSix()
    {
        assertDoesNotThrow(start(6, channel(12, 65535, 63))::verifyInvocationArguments);
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 2, 3, 4, 5 })
    void aUslpChannelCannotBeStartedBeforeVersionSix(int version)
    {
        SleApiException e = assertThrows(SleApiException.class,
                                         start(version, channel(12, 40000, 1))::verifyInvocationArguments);
        assertEquals(HRESULT.SLE_E_INVALIDID, e.getHResult());
    }

    @Test
    void aTmChannelKeepsItsTenBitSpacecraftIdInVersionSix()
    {
        SleApiException e = assertThrows(SleApiException.class,
                                         start(6, channel(0, 1024, 1))::verifyInvocationArguments);
        assertEquals(HRESULT.SLE_E_INVALIDID, e.getHResult());
    }

    private static EE_RCF_GetParameter permittedSetReturn(int version, RCF_Gvcid... set)
    {
        EE_RCF_GetParameter op = new EE_RCF_GetParameter(version, null);
        op.setRequestedParameter(RCF_ParameterName.rcfPN_permittedGvcidSet);
        op.setPermittedGvcidSet(set);
        op.setPositiveResult();
        return op;
    }

    @Test
    void aPermittedSetWithUslpChannelsIsReturnedInVersionSix()
    {
        assertDoesNotThrow(permittedSetReturn(6, channel(0, 100, 1), channel(12, 40000, 1))::verifyReturnArguments);
    }

    @Test
    void aPermittedSetWithUslpChannelsIsNotReturnedInVersionFive()
    {
        SleApiException e = assertThrows(SleApiException.class,
                permittedSetReturn(5, channel(0, 100, 1), channel(12, 40000, 1))::verifyReturnArguments);
        assertEquals(HRESULT.SLE_E_INVALIDID, e.getHResult());
    }

    /** Version 6 dropped the 'undefined' choice: a requested GVCID must be returned. */
    @ParameterizedTest
    @ValueSource(ints = { 1, 6 })
    void theRequestedGvcidIsRequiredInVersionsOneAndSix(int version)
    {
        EE_RCF_GetParameter op = new EE_RCF_GetParameter(version, null);
        op.setRequestedParameter(RCF_ParameterName.rcfPN_requestedGvcid);
        op.setRequestedGvcid(null);
        op.setPositiveResult();
        SleApiException e = assertThrows(SleApiException.class, op::verifyReturnArguments);
        assertEquals(HRESULT.SLE_E_INCONSISTENT, e.getHResult());
    }

    @ParameterizedTest
    @ValueSource(ints = { 2, 5 })
    void theRequestedGvcidMayBeUndefinedInVersionsTwoToFive(int version)
    {
        EE_RCF_GetParameter op = new EE_RCF_GetParameter(version, null);
        op.setRequestedParameter(RCF_ParameterName.rcfPN_requestedGvcid);
        op.setRequestedGvcid(null);
        op.setPositiveResult();
        assertDoesNotThrow(op::verifyReturnArguments);
    }
}
