package uk.co.refereesync;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** Bounded, non-executable wire format. Fields are length-independent base64url strings. */
public final class Wire {
    private Wire() {}
    public static String pack(String... fields) {
        StringBuilder b = new StringBuilder();
        boolean first=true;
        for (String f : fields) {
            if (!first) b.append('.');
            first=false;
            b.append(Base64.getUrlEncoder().withoutPadding().encodeToString(
                (f == null ? "" : f).getBytes(StandardCharsets.UTF_8)));
            // Prefix every field, including empty fields, to preserve separators.
        }
        return b.toString();
    }
    public static String[] unpack(String s) {
        if (s == null || s.length() > 60000) throw new IllegalArgumentException("Oversized frame");
        String[] a = s.split("\\.", -1);
        if (a.length > 4096) throw new IllegalArgumentException("Too many fields");
        for (int i=0;i<a.length;i++) a[i] = new String(Base64.getUrlDecoder().decode(a[i]), StandardCharsets.UTF_8);
        return a;
    }
}
