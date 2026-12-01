package esa.sle.verification.support;

import ccsds.sle.api.isle.exception.SleApiException;
import ccsds.sle.api.isle.iapl.ISLE_TimeSource;
import ccsds.sle.api.isle.iscm.IUnknown;
import esa.sle.impl.ifs.time.EE_Time;

/**
 * Wall clock time source in CCSDS CDS format, equivalent to the one used by the test harness.
 */
public final class TestTimeSource implements ISLE_TimeSource
{
    private static final int CDS_LEVEL1_LENGTH = 8;

    @Override
    public byte[] getCurrentTime() throws SleApiException
    {
        EE_Time now = new EE_Time();
        now.update();
        byte[] cds = new byte[CDS_LEVEL1_LENGTH + 1];
        now.getCDSlevel1(cds);
        return cds;
    }

    @SuppressWarnings("unchecked")
    @Override
    public <T extends IUnknown> T queryInterface(Class<T> iid)
    {
        if (iid == ISLE_TimeSource.class || iid == IUnknown.class)
        {
            return (T) this;
        }
        return null;
    }
}
