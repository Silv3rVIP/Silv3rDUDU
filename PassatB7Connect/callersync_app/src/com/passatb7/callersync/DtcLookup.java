package com.passatb7.callersync;

import com.passatb7.shared.SharedDtcLookup;

public final class DtcLookup {
    private DtcLookup() {}
    public static String describe(String code) { return SharedDtcLookup.describe(code); }
    public static String describeCsv(String csv) { return SharedDtcLookup.describeCsv(csv); }
}
