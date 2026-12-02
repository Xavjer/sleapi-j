package esa.sle.impl.eapi.bld;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import ccsds.sle.api.isle.it.SLE_Alarm;
import ccsds.sle.api.isle.it.SLE_Component;
import ccsds.sle.api.isle.it.SLE_LogMessageType;

/** P3.1: without a reporter of its own, an application finds the API's messages in its logging. */
class ESLE_LoggingReporterTest
{
    /** java.util.logging is the default backend of System.Logger. */
    private final Logger backend = Logger.getLogger(ESLE_LoggingReporter.LOGGER_NAME);

    private final List<LogRecord> records = new ArrayList<>();

    private final Handler handler = new Handler()
    {
        @Override
        public void publish(LogRecord logRecord)
        {
            ESLE_LoggingReporterTest.this.records.add(logRecord);
        }

        @Override
        public void flush()
        {
        }

        @Override
        public void close()
        {
        }
    };

    @BeforeEach
    void capture()
    {
        this.backend.addHandler(this.handler);
    }

    @AfterEach
    void release()
    {
        this.backend.removeHandler(this.handler);
    }

    @Test
    void logRecordsAndNotificationsReachTheLogger()
    {
        ESLE_LoggingReporter reporter = new ESLE_LoggingReporter();
        reporter.logRecord(SLE_Component.sleCP_proxy, null, SLE_LogMessageType.sleLM_alarm, 3022, "Aborting");
        reporter.logRecord(SLE_Component.sleCP_serviceElement, null, SLE_LogMessageType.sleLM_information, 1, "Bound");
        reporter.notify(SLE_Alarm.sleAL_remoteAbort, SLE_Component.sleCP_proxy, null, 7, "Peer abort");

        assertEquals(3, this.records.size());
        assertEquals(Level.WARNING, this.records.get(0).getLevel());
        assertEquals(SLE_Component.sleCP_proxy + ": Aborting (3022)", this.records.get(0).getMessage());
        assertEquals(Level.INFO, this.records.get(1).getLevel());
        assertEquals(Level.WARNING, this.records.get(2).getLevel());
        assertEquals(SLE_Alarm.sleAL_remoteAbort + ": " + SLE_Component.sleCP_proxy + ": Peer abort (7)",
                     this.records.get(2).getMessage());
    }
}
