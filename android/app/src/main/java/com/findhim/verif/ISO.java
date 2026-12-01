package com.findhim.verif;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

final class ISO {

    static String date(long millis) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US);
        f.setTimeZone(TimeZone.getDefault());
        return f.format(new Date(millis));
    }

    static String dernier(CharSequence s) {
        if (s == null) return "";
        String v = s.toString().trim();
        return v.length() > 70 ? v.subSequence(0, 70) + "…" : v;
    }
}
