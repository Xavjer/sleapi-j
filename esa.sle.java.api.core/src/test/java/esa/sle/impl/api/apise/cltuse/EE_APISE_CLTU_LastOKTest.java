package esa.sle.impl.api.apise.cltuse;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import ccsds.sle.api.isle.iapl.ISLE_Reporter;
import ccsds.sle.api.isrv.icltu.ICLTU_GetParameter;
import ccsds.sle.api.isrv.icltu.ICLTU_StatusReport;
import esa.sle.impl.api.apiop.cltuop.EE_CLTU_GetParameter;
import esa.sle.impl.api.apiop.cltuop.EE_CLTU_StatusReport;
import esa.sle.impl.api.apiut.EE_SLE_Time;
import esa.sle.impl.api.apiut.EE_SLE_TimeSource;
import esa.sle.impl.ifs.gen.EE_StubReporter;

public class EE_APISE_CLTU_LastOKTest
{

    EE_APISE_CLTU_StatusInformation eecltu;

    int version;

    ISLE_Reporter preporter;

    EE_CLTU_GetParameter poperation;

    ICLTU_GetParameter icltuParm;

    EE_APISE_CLTU_LastOK lastOk = null;


    @BeforeEach
    public void setUp() throws Exception
    {
        this.lastOk = new EE_APISE_CLTU_LastOK();
        this.preporter = new EE_StubReporter();
        this.eecltu = new EE_APISE_CLTU_StatusInformation();
        this.poperation = new EE_CLTU_GetParameter(this.version, this.preporter);

    }

    @Test
    public void testSetUpReport()
    {
        ICLTU_StatusReport sr = new EE_CLTU_StatusReport(this.version, this.preporter);
        this.lastOk.setUpReport(sr);
        // The last OK CLTU and its stop time are defined only once a CLTU was radiated (F13)
        assertEquals(0, sr.getNumberOfCltusRadiated());
    }

    @Test
    public void testSetUpReportAfterRadiation() throws Exception
    {
        EE_SLE_Time stop = new EE_SLE_Time(new EE_SLE_TimeSource(), new byte[] { 0x57, (byte) 0xfb, 0, 0, 0, 1, 0, 2 });
        this.lastOk.setCltuId(7);
        this.lastOk.setRadiationStopTime(stop);
        ICLTU_StatusReport sr = new EE_CLTU_StatusReport(this.version, this.preporter);
        sr.setNumberOfCltusRadiated(1);
        this.lastOk.setUpReport(sr);
        assertEquals(7, sr.getCltuLastOk());
        assertArrayEquals(stop.getCDS(), sr.getRadiationStopTime().getCDS());
    }

    @Test
    public void testSetUpReportAfterRadiationWithoutStopTime()
    {
        this.lastOk.setCltuId(7);
        ICLTU_StatusReport sr = new EE_CLTU_StatusReport(this.version, this.preporter);
        sr.setNumberOfCltusRadiated(1);
        this.lastOk.setUpReport(sr);
        assertEquals(7, sr.getCltuLastOk());
        assertNull(sr.getRadiationStopTime());
    }

}
