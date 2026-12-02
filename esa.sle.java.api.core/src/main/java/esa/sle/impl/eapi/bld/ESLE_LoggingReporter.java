package esa.sle.impl.eapi.bld;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;

import ccsds.sle.api.isle.iapl.ISLE_Reporter;
import ccsds.sle.api.isle.iscm.IUnknown;
import ccsds.sle.api.isle.it.SLE_Alarm;
import ccsds.sle.api.isle.it.SLE_Component;
import ccsds.sle.api.isle.it.SLE_LogMessageType;
import ccsds.sle.api.isle.iutl.ISLE_SII;

/**
 * Reporter that writes the log messages and notifications of the API to {@link System.Logger}
 * {@value #LOGGER_NAME}, so they end up wherever the application's logging goes (java.util.logging
 * by default, SLF4J or Log4j through their {@code System.LoggerFinder}).
 * <p>
 * {@link ESLE_APIBuilder#initialise} and {@link ESLE_Builder#initialise} use it when the application
 * passes no reporter. Alarms and notifications are logged as {@code WARNING}, information as
 * {@code INFO}. The class is stateless and thread safe.
 */
public final class ESLE_LoggingReporter implements ISLE_Reporter
{
    /** Name of the logger every message goes to. */
    public static final String LOGGER_NAME = "esa.sle.api";

    private static final Logger LOG = System.getLogger(LOGGER_NAME);

    @Override
    public void logRecord(SLE_Component component, ISLE_SII sii, SLE_LogMessageType type, long messageId, String message)
    {
        Level level = type == SLE_LogMessageType.sleLM_alarm ? Level.WARNING : Level.INFO;
        if (LOG.isLoggable(level))
        {
            LOG.log(level, format(component, sii, messageId, message));
        }
    }

    @Override
    public void notify(SLE_Alarm alarm, SLE_Component component, ISLE_SII sii, long messageId, String message)
    {
        if (LOG.isLoggable(Level.WARNING))
        {
            LOG.log(Level.WARNING, alarm + ": " + format(component, sii, messageId, message));
        }
    }

    static String format(SLE_Component component, ISLE_SII sii, long messageId, String message)
    {
        StringBuilder text = new StringBuilder().append(component);
        if (sii != null && !sii.isNull())
        {
            text.append(' ').append(sii.getAsciiForm());
        }
        return text.append(": ").append(message).append(" (").append(messageId).append(')').toString();
    }

    @SuppressWarnings("unchecked")
    @Override
    public <T extends IUnknown> T queryInterface(Class<T> iid)
    {
        if (iid == IUnknown.class || iid == ISLE_Reporter.class)
        {
            return (T) this;
        }
        return null;
    }
}
