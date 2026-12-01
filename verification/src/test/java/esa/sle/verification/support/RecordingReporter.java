package esa.sle.verification.support;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import ccsds.sle.api.isle.iapl.ISLE_Reporter;
import ccsds.sle.api.isle.iscm.IUnknown;
import ccsds.sle.api.isle.it.SLE_Alarm;
import ccsds.sle.api.isle.it.SLE_Component;
import ccsds.sle.api.isle.it.SLE_LogMessageType;
import ccsds.sle.api.isle.iutl.ISLE_SII;

/**
 * Collects everything the API reports, so tests can assert on it and print it on failure.
 */
public final class RecordingReporter implements ISLE_Reporter
{
    private final String name;

    private final List<String> records = new CopyOnWriteArrayList<>();

    public RecordingReporter(String name)
    {
        this.name = name;
    }

    @Override
    public void logRecord(SLE_Component component, ISLE_SII sii, SLE_LogMessageType type, long messageId, String message)
    {
        this.records.add(this.name + " LOG " + type + " " + component + " #" + messageId + " " + message);
    }

    @Override
    public void notify(SLE_Alarm alarm, SLE_Component component, ISLE_SII sii, long messageId, String message)
    {
        this.records.add(this.name + " ALARM " + alarm + " " + component + " #" + messageId + " " + message);
    }

    public List<String> records()
    {
        return List.copyOf(this.records);
    }

    @SuppressWarnings("unchecked")
    @Override
    public <T extends IUnknown> T queryInterface(Class<T> iid)
    {
        if (iid == ISLE_Reporter.class || iid == IUnknown.class)
        {
            return (T) this;
        }
        return null;
    }
}
