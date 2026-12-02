package esa.sle.impl.api.apipx.pxdel;

import com.beanit.asn1bean.ber.types.BerInteger;

import ccsds.sle.api.isle.it.SLE_YesNo;

/**
 * Yes/no parameters of CLTU and FSP on the wire (finding F11). Their ASN.1 defines the values as
 * {@code yes (0), no (1)}, and alike {@code enabled (0), disabled (1)} and {@code present (0),
 * absent (1)}, while {@link SLE_YesNo} codes no as 0 and yes as 1.
 */
final class EE_APIPX_Asn1YesNo
{
    static final int YES = 0;

    static final int NO = 1;

    private EE_APIPX_Asn1YesNo()
    {
    }

    static BerInteger encode(SLE_YesNo value)
    {
        if (value == SLE_YesNo.sleYN_Yes)
        {
            return new BerInteger(YES);
        }
        if (value == SLE_YesNo.sleYN_No)
        {
            return new BerInteger(NO);
        }
        return new BerInteger(SLE_YesNo.sleYN_invalid.getCode());
    }

    static SLE_YesNo decode(int code)
    {
        return switch (code)
        {
        case YES -> SLE_YesNo.sleYN_Yes;
        case NO -> SLE_YesNo.sleYN_No;
        default -> SLE_YesNo.getYesNoByCode(code);
        };
    }
}
