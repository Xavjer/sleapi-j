package esa.sle.impl.api.apiut;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;

import ccsds.sle.api.isle.iutl.ISLE_Credentials;

/** P3.5: unpredictable ISP1 random numbers in their range, and no password in the log. */
class EE_SLE_SecAttributesTest
{
    private static final byte[] PASSWORD = "0123456789abcdef".getBytes(StandardCharsets.US_ASCII);

    private static EE_SLE_SecAttributes attributes()
    {
        EE_SLE_UtilityFactory.initialiseInstance("sec-attributes-test", new EE_SLE_TimeSource());
        EE_SLE_SecAttributes attributes = new EE_SLE_SecAttributes(EE_SLE_UtilityFactory.getInstance("sec-attributes-test"));
        attributes.setUserName("SLE-USER");
        attributes.setPassword(PASSWORD.clone());
        return attributes;
    }

    @Test
    void randomNumbersStayInTheIsp1RangeAndDiffer()
    {
        EE_SLE_SecAttributes attributes = attributes();
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < 200; i++)
        {
            long random = attributes.generateCredentials(5).getRandomNumber();
            assertTrue(random >= 0 && random < 2147483647L, "random " + random);
            seen.add(random);
        }
        assertTrue(seen.size() > 190, "only " + seen.size() + " different numbers");
    }

    @Test
    void thePasswordIsNotLogged()
    {
        Logger backend = Logger.getLogger(EE_SLE_SecAttributes.class.getName());
        List<String> messages = new ArrayList<>();
        Handler handler = new Handler()
        {
            @Override
            public void publish(LogRecord logRecord)
            {
                messages.add(logRecord.getMessage());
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
        Level before = backend.getLevel();
        backend.setLevel(Level.ALL);
        backend.addHandler(handler);
        try
        {
            EE_SLE_SecAttributes attributes = attributes();
            ISLE_Credentials credentials = attributes.generateCredentials(5);
            assertTrue(attributes.authenticate(credentials, 60, 5));
        }
        finally
        {
            backend.removeHandler(handler);
            backend.setLevel(before);
        }
        assertFalse(messages.isEmpty(), "debug messages expected");
        String password = Arrays.toString(PASSWORD);
        for (String message : messages)
        {
            assertFalse(message.contains(password), message);
        }
    }
}
